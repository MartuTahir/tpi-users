package ar.edu.utn.frc.tup.p4.usersservice.privacy.security;

import ar.edu.utn.frc.tup.p4.usersservice.privacy.requests.DataRequestRepository;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.UsersErrorCode;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/** Five requests per person per 24 hours (one open per type: the table). */
@SuppressWarnings({"PMD.CommentSize", "PMD.FieldDeclarationsShouldBeAtStartOfClass"})
@Component
public class PrivacyRateLimiter {

    /** Requests allowed in the window. */
    public static final int MAX_PER_DAY = 5;

    /** Counting window. */
    private static final Duration WINDOW = Duration.ofHours(24);

    /** Stored requests. */
    private final DataRequestRepository requests;

    /** Clock. */
    private final Clock clock;

    /**
     * @param repository stored requests
     * @param timeSource clock
     */
    public PrivacyRateLimiter(DataRequestRepository repository, Clock timeSource) {
        this.requests = repository;
        this.clock = timeSource;
    }

    /**
     * @param userId the person filing
     */
    public void check(UUID userId) {
        Instant since = clock.instant().minus(WINDOW);
        if (requests.countFiledSince(userId, since) >= MAX_PER_DAY) {
            long retry = requests.oldestFiledSince(userId, since)
                    .map(oldest -> Duration.between(clock.instant(), oldest.plus(WINDOW)).toSeconds())
                    .orElse(WINDOW.toSeconds());
            throw ApiException.privacy(UsersErrorCode.USERS_DATA_REQUEST_RATE_LIMITED,
                    "Too many requests", "Five requests in 24 hours is the limit.",
                    Map.of("retry_after_seconds", Math.max(retry, 1)));
        }
    }
}
