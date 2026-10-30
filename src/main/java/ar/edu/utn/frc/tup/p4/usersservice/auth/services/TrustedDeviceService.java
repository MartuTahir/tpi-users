package ar.edu.utn.frc.tup.p4.usersservice.auth.services;

import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.TrustedDeviceListResponse;
import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.TrustedDeviceResponse;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.TrustedDeviceAudit.RemovalReason;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.TrustedDeviceData;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.TrustedDeviceStore;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.TrustedDeviceStore.Rotation;
import ar.edu.utn.frc.tup.p4.usersservice.shared.parameters.TrustedDeviceLimitProvider;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.SessionAuthority;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.CredentialService;
import org.springframework.beans.factory.annotation.Autowired;
import ar.edu.utn.frc.tup.p4.usersservice.shared.tx.OnRollback;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ClientContext;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.UserAgentLabels;
import ar.edu.utn.frc.tup.p4.usersservice.users.geo.GeoLocation;
import ar.edu.utn.frc.tup.p4.usersservice.users.geo.GeoLocator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * DEC-56: the trusted devices that skip the second factor of {@code /login}. All the logic
 * lives here; {@link AuthService} only delegates.
 *
 * <p>The cookie never replaces the password and never authorises anything else: it is read
 * after the password is verified, and only to decide whether a code is asked. The token
 * rotates on every use and a token that comes back after being rotated is a theft signal.
 * Redis failures are fail-closed on the way in (the second factor is asked) and best-effort
 * on the way out (a login is never broken because a device could not be remembered). The audit
 * of the login path is written apart from the login transaction, so a failing write cannot
 * leave that transaction rollback-only.
 */
@SuppressWarnings({"PMD.CommentSize", "PMD.GodClass"})
@Service
public class TrustedDeviceService {

    /** Logs outcomes, never a cookie value or its hash. */
    private static final Logger LOG = LoggerFactory.getLogger(TrustedDeviceService.class);

    /** A device id is a UUID; anything else cannot name a device. */
    private static final Pattern DEVICE_ID = Pattern.compile(
            "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$");

    /** Longest label an owner may give a device, in characters. */
    private static final int MAX_NAME_LENGTH = 40;

    /** What happened to a cookie presented for rotation. */
    private enum Outcome { ROTATED, GRACE, REJECTED }

    /** Redis state. */
    private final TrustedDeviceStore store;

    /** Tokens, hashes and cookie shape. */
    private final TrustedDeviceCookieService cookies;

    /** The limit per user, owned by Backoffice. */
    private final TrustedDeviceLimitProvider limit;

    /** Audit evidence. */
    private final TrustedDeviceAudit audit;

    /** Approximate place of an address. */
    private final GeoLocator geo;

    /** Source of "now". */
    private final Clock clock;

    /** Writes the audit of the login path in a transaction of its own. */
    private final TransactionTemplate auditTransaction;

    /** Reads committed fences without upgrading old credential snapshots. */
    private SessionAuthority authority;
    /** Supplies the same authority snapshot as the verified credentials. */
    private CredentialService credentials;

    /**
     * @param ledger current committed authority
     * @param credentialService snapshot-bound claims
     */
    @Autowired
    public void setAuthority(SessionAuthority ledger, CredentialService credentialService) {
        this.authority = ledger;
        this.credentials = credentialService;
    }

    /**
     * @param deviceStore Redis state
     * @param cookieService tokens, hashes and cookie shape
     * @param limitProvider the limit per user
     * @param deviceAudit audit evidence
     * @param geoLocator approximate place of an address
     * @param timeSource source of "now"
     * @param transactionManager SQL transactions, for the audit of the login path
     */
    public TrustedDeviceService(TrustedDeviceStore deviceStore, TrustedDeviceCookieService cookieService,
                                TrustedDeviceLimitProvider limitProvider, TrustedDeviceAudit deviceAudit,
                                GeoLocator geoLocator, Clock timeSource,
                                PlatformTransactionManager transactionManager) {
        this.store = deviceStore;
        this.cookies = cookieService;
        this.limit = limitProvider;
        this.audit = deviceAudit;
        this.geo = geoLocator;
        this.clock = timeSource;
        this.auditTransaction = new TransactionTemplate(transactionManager);
        this.auditTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /**
     * @return whether the screen may offer to remember a device (the limit is above 0)
     */
    public boolean allowed() {
        return limit.allowed();
    }

    /**
     * Decides, after the password was verified, whether this browser skips the second factor.
     * On success the cookie has been rotated and written. A cookie that was rotated moments ago
     * (the grace window) does not skip it: the parallel request that lost the race is asked for
     * the code, and it is neither revoked nor given a new cookie.
     *
     * @param userId the user who passed the password check
     * @param transport this user's cookie, in and out
     * @param client where the request came from
     * @return whether the second factor is skipped
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean tryConsume(UUID userId, TrustedDeviceTransport transport, ClientContext client) {
        String presented = transport.read(userId);
        if (presented == null) {
            return false;
        }
        if (!TrustedDeviceCookieService.wellFormed(presented)) {
            transport.clear(userId);
            return false;
        }
        try {
            int max = limit.maxDevices();
            if (max <= 0) {
                purge(userId);
                transport.clear(userId);
                return false;
            }
            Outcome outcome = rotate(userId, presented, transport, client, max);
            if (outcome == Outcome.REJECTED) {
                transport.clear(userId);
            }
            return outcome == Outcome.ROTATED;
        } catch (StoreFailure failure) {
            LOG.warn("TRUSTED_DEVICE_LOOKUP_FAILED cause={}", failure.cause());
            return false;
        }
    }

    /**
     * After a verified second factor, remembers this browser: rotates the user's own valid
     * cookie in place, or registers a new device. A Redis or audit failure never breaks the login.
     *
     * @param userId the user who passed the second factor
     * @param transport this user's cookie, in and out
     * @param client where the request came from
     * @return whether the browser is now a trusted device
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean remember(UUID userId, TrustedDeviceTransport transport, ClientContext client) {
        int max = limit.maxDevices();
        if (max <= 0) {
            return false;
        }
        try {
            String presented = transport.read(userId);
            if (TrustedDeviceCookieService.wellFormed(presented)) {
                Outcome outcome = rotate(userId, presented, transport, client, max);
                if (outcome != Outcome.REJECTED) {
                    // ROTATED: renewed in place. GRACE: a sibling request just did it; do not duplicate.
                    return outcome == Outcome.ROTATED;
                }
            }
            register(userId, transport, client, max);
            return true;
        } catch (StoreFailure failure) {
            LOG.warn("TRUSTED_DEVICE_REGISTER_FAILED cause={}", failure.cause());
            return false;
        }
    }

    /**
     * Lists the caller's devices after discarding what the current limit no longer allows. It
     * holds no transaction of its own: the discard happens in Redis and nothing could undo it, so
     * its audit is written apart and best-effort instead of tying a read to a SQL commit.
     *
     * @param userId the caller
     * @param transport the caller's cookie, to mark the current device
     * @return the devices, the limit and how many this call discarded
     */
    public TrustedDeviceListResponse list(UUID userId, TrustedDeviceTransport transport) {
        int max = limit.maxDevices();
        List<String> trimmed = store.trim(userId, max);
        trimmed.forEach(id -> record(() -> audit.removed(userId, id, RemovalReason.LIMIT_REDUCED)));
        String current = currentHash(userId, transport);
        List<TrustedDeviceResponse> items = store.list(userId).stream()
                .map(device -> toResponse(device, current))
                .toList();
        return new TrustedDeviceListResponse(max, trimmed.size(), items);
    }

    /**
     * Gives a device a label of the owner's choosing, or removes it. Trimmed; null, empty or blank
     * removes it; at most 40 characters and no control characters. Lifetime, ranking and token
     * are untouched, and nothing is audited (a rename is neither an addition nor a removal).
     *
     * @param userId the caller
     * @param deviceId the device to rename
     * @param name the new label
     * @param transport the caller's cookie, to mark the current device
     * @return the updated device
     */
    public TrustedDeviceResponse rename(UUID userId, String deviceId, String name,
                                        TrustedDeviceTransport transport) {
        if (deviceId == null || !DEVICE_ID.matcher(deviceId).matches()) {
            throw ApiException.trustedDeviceNotFound();
        }
        String label = normalizeName(name);
        TrustedDeviceData device = store.rename(userId, deviceId, label)
                .orElseThrow(ApiException::trustedDeviceNotFound);
        return toResponse(device, currentHash(userId, transport));
    }

    /**
     * Revokes one device. Unknown, foreign, expired or malformed ids answer the same.
     *
     * @param userId the caller
     * @param deviceId the device to revoke
     * @param transport the caller's cookie, cleared when it is this device
     */
    @Transactional
    public void revoke(UUID userId, String deviceId, TrustedDeviceTransport transport) {
        if (deviceId == null || !DEVICE_ID.matcher(deviceId).matches()) {
            throw ApiException.trustedDeviceNotFound();
        }
        TrustedDeviceData device = store.find(userId, deviceId).orElseThrow(ApiException::trustedDeviceNotFound);
        if (!store.delete(userId, deviceId)) {
            throw ApiException.trustedDeviceNotFound();
        }
        if (device.tokenHash().equals(currentHash(userId, transport))) {
            transport.clear(userId);
        }
        audit.removed(userId, deviceId, RemovalReason.USER);
    }

    /**
     * Revokes every device of the caller, the current one included. Idempotent.
     *
     * @param userId the caller
     * @param transport the caller's cookie, always cleared
     */
    @Transactional
    public void revokeAll(UUID userId, TrustedDeviceTransport transport) {
        store.revokeAll(userId).forEach(id -> audit.removed(userId, id, RemovalReason.USER));
        transport.clear(userId);
    }

    private Outcome rotate(UUID userId, String presented, TrustedDeviceTransport transport,
                           ClientContext client, int max) {
        String token = cookies.newToken();
        Rotation result = guarded(() -> store.rotate(userId, cookies.hash(presented), cookies.hash(token),
                UserAgentLabels.parse(client.userAgent()).osFamily(), max));
        return switch (result) {
            case Rotation.Rotated rotated -> {
                long current = guarded(() -> authority.current(userId));
                if (current < 0 || rotated.previous().epoch() != current) {
                    guarded(() -> store.delete(userId, rotated.previous().id()));
                    yield Outcome.REJECTED;
                }
                OnRollback.run(() -> store.undoRotate(userId, rotated));
                transport.write(userId, token);
                guarded(() -> store.trim(userId, max))
                        .forEach(id -> record(() -> audit.removed(userId, id, RemovalReason.LIMIT_REDUCED)));
                yield Outcome.ROTATED;
            }
            case Rotation.Reused reused -> {
                List<String> revoked = guarded(() -> store.revokeAll(userId));
                record(() -> audit.theftDetected(userId, reused.deviceId(), revoked.size()));
                revoked.forEach(id -> record(() -> audit.removed(userId, id, RemovalReason.SECURITY)));
                yield Outcome.REJECTED;
            }
            case Rotation.Dropped dropped -> {
                record(() -> audit.removed(userId, dropped.deviceId(), RemovalReason.LIMIT_REDUCED));
                yield Outcome.REJECTED;
            }
            case Rotation.GraceReplay replay -> Outcome.GRACE;
            case Rotation.Unknown unknown -> Outcome.REJECTED;
        };
    }

    private void register(UUID userId, TrustedDeviceTransport transport, ClientContext client, int max) {
        String token = cookies.newToken();
        long now = clock.millis();
        UserAgentLabels labels = UserAgentLabels.parse(client.userAgent());
        GeoLocation place = client.ipAddress() == null ? new GeoLocation(null, null) : geo.locate(client.ipAddress());
        TrustedDeviceData device = new TrustedDeviceData(UUID.randomUUID().toString(), cookies.hash(token), now,
                labels.device(), labels.browser(), labels.osFamily(), client.ipAddress(), place.country(),
                place.city(), now, now, null, credentials.tokenData(userId).epoch());
        List<String> evicted = guarded(() -> store.register(userId, device, max));
        OnRollback.run(() -> store.delete(userId, device.id()));
        transport.write(userId, token);
        record(() -> audit.added(userId, device));
        evicted.forEach(id -> record(() -> audit.removed(userId, id, RemovalReason.EVICTED)));
    }

    private static String normalizeName(String name) {
        String label = name == null ? "" : name.strip();
        if (label.isEmpty()) {
            return null;
        }
        if (label.codePointCount(0, label.length()) > MAX_NAME_LENGTH) {
            throw ApiException.invalidFormat("name must have at most 40 characters", "name");
        }
        if (label.codePoints().anyMatch(Character::isISOControl)) {
            throw ApiException.invalidFormat("name must not contain control characters", "name");
        }
        return label;
    }

    private static TrustedDeviceResponse toResponse(TrustedDeviceData device, String current) {
        return new TrustedDeviceResponse(device.id(), device.name(), device.device(), device.browser(),
                device.ipAddress(), device.country(), device.city(), Instant.ofEpochMilli(device.createdAt()),
                Instant.ofEpochMilli(device.lastUsedAt()), device.tokenHash().equals(current));
    }

    private void purge(UUID userId) {
        guarded(() -> store.trim(userId, 0))
                .forEach(id -> record(() -> audit.removed(userId, id, RemovalReason.LIMIT_REDUCED)));
    }

    /**
     * Runs one Redis operation of the login path. Only a failure of the store is turned into
     * {@link StoreFailure}, which the callers treat as fail-closed; anything else is not hidden.
     *
     * @param operation the call to the store
     * @param <T> what the call returns
     * @return what the call returned
     */
    private static <T> T guarded(Supplier<T> operation) {
        try {
            return operation.get();
        } catch (RuntimeException failure) {
            throw new StoreFailure(failure);
        }
    }

    /**
     * Writes audit evidence of the login path in a transaction of its own, so that a failing
     * write cannot mark the login transaction rollback-only. A failure is logged and swallowed.
     *
     * @param evidence the audit write
     */
    private void record(Runnable evidence) {
        try {
            auditTransaction.executeWithoutResult(status -> evidence.run());
        } catch (RuntimeException failure) {
            LOG.warn("TRUSTED_DEVICE_AUDIT_FAILED cause={}", failure.getClass().getSimpleName());
        }
    }

    /** A failure of the Redis store, carried to the login decision that stays fail-closed. */
    private static final class StoreFailure extends RuntimeException {

        private static final long serialVersionUID = 1L;

        /** Class name of the original failure, safe to log. */
        private final String causeName;

        StoreFailure(RuntimeException failure) {
            super(failure);
            this.causeName = failure.getClass().getSimpleName();
        }

        String cause() {
            return causeName;
        }
    }

    private String currentHash(UUID userId, TrustedDeviceTransport transport) {
        String presented = transport.read(userId);
        return TrustedDeviceCookieService.wellFormed(presented) ? cookies.hash(presented) : "";
    }
}
