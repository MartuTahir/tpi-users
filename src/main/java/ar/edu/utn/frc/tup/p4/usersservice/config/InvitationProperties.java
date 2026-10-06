package ar.edu.utn.frc.tup.p4.usersservice.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.boot.context.properties.bind.Name;

import java.time.Duration;

/**
 * Bulk course-invitation settings bound from {@code users.invitations}.
 * @param maxCodeAttempts wrong course codes per (cohort, e-mail) before the token is burned
 * @param batchSize e-mails resolved per {@code IN} query and chunked per roster
 * @param maxLinkTtl ceiling for the TTL Cursos asks for (30 days)
 * @param attemptsTtl how long the wrong-code counter and the revocation set survive
 */
@SuppressWarnings("PMD.CommentSize") // One @param line per component exceeds the cap.
@ConfigurationProperties(prefix = "users.invitations")
public record InvitationProperties(
        @Name("max-code-attempts") @DefaultValue("5") int maxCodeAttempts,
        @Name("batch-size") @DefaultValue("500") int batchSize,
        @Name("max-link-ttl") @DefaultValue("P30D") Duration maxLinkTtl,
        @Name("attempts-ttl") @DefaultValue("P30D") Duration attemptsTtl) {

    /** Smallest link TTL Usuarios accepts, whatever Cursos asks for. */
    private static final Duration MIN_LINK_TTL = Duration.ofHours(1);

    /** Smallest value accepted for the counts below. */
    private static final int MIN_POSITIVE = 1;

    /**
     * Fails the startup, naming the property, on a value that would either
     * disable the feature or hand out links the contract does not allow.
     */
    public InvitationProperties {
        if (maxCodeAttempts < MIN_POSITIVE) {
            throw new IllegalArgumentException("users.invitations.max-code-attempts must be positive");
        }
        if (batchSize < MIN_POSITIVE) {
            throw new IllegalArgumentException("users.invitations.batch-size must be positive");
        }
        if (maxLinkTtl == null || maxLinkTtl.compareTo(MIN_LINK_TTL) < 0) {
            throw new IllegalArgumentException("users.invitations.max-link-ttl must be at least 1 hour");
        }
        if (attemptsTtl == null || attemptsTtl.isZero() || attemptsTtl.isNegative()) {
            throw new IllegalArgumentException("users.invitations.attempts-ttl must be a positive duration");
        }
    }
}
