package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.config.LoginHistoryExecutorConfig;
import ar.edu.utn.frc.tup.p4.usersservice.config.LoginHistoryProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ClientContext;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.AccessHistoryEntryResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.AccessHistoryPageResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.OwnAccessHistoryEntryResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.OwnAccessHistoryPageResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.LoginHistory;
import ar.edu.utn.frc.tup.p4.usersservice.users.geo.GeoLocation;
import ar.edu.utn.frc.tup.p4.usersservice.users.geo.GeoLocator;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.LoginHistoryRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

/**
 * HU #4068 - the access history of a user: every successful login, written
 * off the login thread. IP and location are sensitive, so nothing here logs
 * them.
 */
// recordAsync() explains the after-commit hand-off; that exceeds PMD's CommentSize cap.
@SuppressWarnings("PMD.CommentSize")
@Service
public class LoginHistoryService {

    /** Logger; never receives an IP or user agent. */
    private static final Logger LOG = LoggerFactory.getLogger(LoginHistoryService.class);

    /** Largest page the caller may request. */
    private static final int MAX_PAGE_SIZE = 100;

    /** Stores the history rows. */
    private final LoginHistoryRepository history;

    /** Derives an approximate place from the IP. */
    private final GeoLocator geo;

    /** Runs the writes away from the login thread. */
    private final Executor executor;

    /** Resolves a user, so an unknown id is rejected instead of read as "no logins". */
    private final UserRepository users;

    /** Retention exposed to the caller as retention_days (#131). */
    private final LoginHistoryProperties properties;

    /**
     * @param historyRepository login history repository
     * @param geoLocator IP-to-place lookup
     * @param historyExecutor pool the history writes run on
     * @param userRepository user lookup, used to resolve the ADMIN query target
     * @param historyProperties retention policy
     */
    public LoginHistoryService(LoginHistoryRepository historyRepository, GeoLocator geoLocator,
                               @Qualifier(LoginHistoryExecutorConfig.LOGIN_HISTORY_EXECUTOR) Executor historyExecutor,
                               UserRepository userRepository, LoginHistoryProperties historyProperties) {
        this.history = historyRepository;
        this.geo = geoLocator;
        this.executor = historyExecutor;
        this.users = userRepository;
        this.properties = historyProperties;
    }

    /**
     * Records a successful login without making the caller wait: the write is
     * queued, and only starts once the surrounding transaction (if any)
     * commits, so a login that rolls back leaves no trace. Never throws.
     * A login with no known IP is skipped: a row without an address is noise.
     *
     * @param userId the user who logged in
     * @param client where the request came from
     */
    public void recordAsync(UUID userId, ClientContext client) {
        if (client == null || client.ipAddress() == null) {
            return;
        }
        Instant at = Instant.now();
        Runnable write = () -> write(userId, at, client);
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    submit(userId, write);
                }
            });
        } else {
            submit(userId, write);
        }
    }

    private void submit(UUID userId, Runnable write) {
        try {
            executor.execute(write);
        } catch (RejectedExecutionException saturated) {
            // The queue is full: dropping a history row is better than slowing a login.
            LOG.warn("LOGIN_HISTORY_DROPPED userId={} cause=queue-full", userId);
        }
    }

    private void write(UUID userId, Instant at, ClientContext client) {
        try {
            GeoLocation place = geo.locate(client.ipAddress());
            history.save(LoginHistory.create(userId, at, client.ipAddress(), client.userAgent(),
                    place.country(), place.city()));
        } catch (RuntimeException failure) {
            // The IP is sensitive: only the exception type is logged.
            LOG.warn("LOGIN_HISTORY_NOT_RECORDED userId={} cause={}", userId, failure.getClass().getSimpleName());
        }
    }

    /**
     * A user's login history, newest first, with the IP address. For an
     * administrator reading someone else's history; the caller's own page is
     * {@link #getOwnHistory}, which never carries the IP.
     *
     * @param userId the user whose history is read
     * @param page zero-based page index
     * @param size page size between 1 and {@link #MAX_PAGE_SIZE}
     * @return the requested page and the total number of active rows
     */
    @Transactional(readOnly = true)
    public AccessHistoryPageResponse getHistory(UUID userId, int page, int size) {
        Page<LoginHistory> result = readPage(userId, page, size);
        List<AccessHistoryEntryResponse> content = result.getContent().stream()
                .map(row -> new AccessHistoryEntryResponse(
                        row.getLoggedInAt(), row.getIpAddress(), row.getUserAgent(),
                        row.getCountry(), row.getCity()))
                .toList();
        return new AccessHistoryPageResponse(content, result.getNumber(), result.getSize(),
                result.getTotalElements(), result.getTotalPages(), properties.retentionDays());
    }

    /**
     * The caller's own login history, newest first. The IP address is not part
     * of the returned type: it is sensitive and the user does not need it.
     *
     * @param userId the caller
     * @param page zero-based page index
     * @param size page size between 1 and {@link #MAX_PAGE_SIZE}
     * @return the requested page and the total number of active rows
     */
    @Transactional(readOnly = true)
    public OwnAccessHistoryPageResponse getOwnHistory(UUID userId, int page, int size) {
        Page<LoginHistory> result = readPage(userId, page, size);
        List<OwnAccessHistoryEntryResponse> content = result.getContent().stream()
                .map(row -> new OwnAccessHistoryEntryResponse(
                        row.getLoggedInAt(), row.getUserAgent(), row.getCountry(), row.getCity()))
                .toList();
        return new OwnAccessHistoryPageResponse(content, result.getNumber(), result.getSize(),
                result.getTotalElements(), result.getTotalPages(), properties.retentionDays());
    }

    private Page<LoginHistory> readPage(UUID userId, int page, int size) {
        if (page < 0) {
            throw ApiException.validation("Page must be zero or greater.");
        }
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw ApiException.validation("Page size must be between 1 and " + MAX_PAGE_SIZE + ".");
        }
        if ((long) page * size > Integer.MAX_VALUE) {
            throw ApiException.validation("Requested page is out of range.");
        }
        Page<LoginHistory> result = history.findByUserIdAndDeletedAtIsNull(
                userId, PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "loggedInAt", "id")));
        if (page > 0 && page >= result.getTotalPages()) {
            throw ApiException.validation("Requested page is out of range.");
        }
        return result;
    }

    /**
     * A user's login history, newest first, after resolving that the user
     * exists. An unknown or deleted id is rejected instead of reading as "no
     * logins", matching how every other {@code /{id}} endpoint resolves its
     * target.
     *
     * @param id the user whose history is read
     * @param page zero-based page index
     * @param size page size between 1 and {@link #MAX_PAGE_SIZE}
     * @return the requested page and the total number of active rows
     */
    @Transactional(readOnly = true)
    public AccessHistoryPageResponse getHistoryOf(UUID id, int page, int size) {
        users.findByIdAndDeletedAtIsNull(id).orElseThrow(ApiException::accessDenied);
        return getHistory(id, page, size);
    }
}
