package ar.edu.utn.frc.tup.p4.usersservice.auth.tokens;

import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import com.nimbusds.jwt.JWTClaimsSet;

import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

/** Builds the closed claim sets for person and service tokens. */
// forPerson needs 6 @param tags; that exceeds PMD's 6-line CommentSize cap.
@SuppressWarnings("PMD.CommentSize")
public final class TokenClaims {

    /** Claim {@code type} value for person tokens. */
    private static final String TYPE_USER = "user";

    /** Claim {@code type} value for service tokens. */
    private static final String TYPE_SERVICE = "service";

    /** Token type: {@code user} or {@code service}. */
    private final String type;

    /** JWT subject (user id or client id). */
    private final String subject;

    /** Role names carried in the {@code roles} claim. */
    private final List<String> roles;

    /** Session id for person tokens ({@code sid}). */
    private final String sessionId;

    /** Account status for person tokens ({@code est}). */
    private final String accountStatus;

    /** Whether a password change is required ({@code pwd}). */
    private final Boolean passwordChangeRequired;

    /** Whether onboarding is still pending ({@code onb}). */
    private final Boolean onboardingPending;

    /** Destination audience for service tokens. */
    private final String audience;

    /** Space-separated scopes for service tokens. */
    private final String scope;

    /** Optional acting user id for service tokens ({@code on_behalf_of}). */
    private final String onBehalfOf;

    /** JWT id ({@code jti}). */
    private final String jwtId;

    private TokenClaims(Builder builder) {
        this.type = builder.type;
        this.subject = builder.subject;
        this.roles = builder.roles;
        this.sessionId = builder.sessionId;
        this.accountStatus = builder.accountStatus;
        this.passwordChangeRequired = builder.passwordChangeRequired;
        this.onboardingPending = builder.onboardingPending;
        this.audience = builder.audience;
        this.scope = builder.scope;
        this.onBehalfOf = builder.onBehalfOf;
        this.jwtId = builder.jwtId;
    }

    /**
     * Starts a builder for a person (user) token.
     * @param subject the account id
     * @param roles the account roles
     * @param sessionId the active session id
     * @param accountStatus the current account status
     * @param passwordChangeRequired whether a password change is required
     * @param onboardingPending whether onboarding is still pending
     * @return a builder pre-filled for a person token
     */
    public static Builder forPerson(
            UUID subject,
            List<Role> roles,
            String sessionId,
            AccountStatus accountStatus,
            boolean passwordChangeRequired,
            boolean onboardingPending) {
        Builder builder = new Builder(TYPE_USER, Objects.requireNonNull(subject, "subject").toString());
        builder.roles = Objects.requireNonNull(roles, "roles").stream().map(Enum::name).toList();
        builder.sessionId = Objects.requireNonNull(sessionId, "sessionId");
        builder.accountStatus = Objects.requireNonNull(accountStatus, "accountStatus").name();
        builder.passwordChangeRequired = passwordChangeRequired;
        builder.onboardingPending = onboardingPending;
        return builder;
    }

    /**
     * Starts a builder for a service (client-credentials) token.
     *
     * @param clientId the service client id
     * @param audience the destination service
     * @param scopes the scopes to embed
     * @return a builder pre-filled for a service token
     */
    public static Builder forService(String clientId, String audience, Set<String> scopes) {
        Builder builder = new Builder(TYPE_SERVICE, Objects.requireNonNull(clientId, "clientId"));
        builder.roles = List.of("MS");
        builder.audience = Objects.requireNonNull(audience, "audience");
        builder.scope = String.join(" ", new TreeSet<>(Objects.requireNonNull(scopes, "scopes")));
        if (builder.scope.isBlank()) {
            throw new IllegalArgumentException("A service token requires at least one scope");
        }
        return builder;
    }

    /**
     * Materializes the claim set ready for signing.
     *
     * @param issuer the token issuer
     * @param lifetime how long the token remains valid
     * @return the JWT claims set
     */
    public JWTClaimsSet toClaimsSet(String issuer, Duration lifetime) {
        Instant issuedAt = Instant.now();
        JWTClaimsSet.Builder claims = new JWTClaimsSet.Builder()
                .issuer(Objects.requireNonNull(issuer, "issuer"))
                .subject(subject)
                .claim("roles", roles)
                .claim("type", type)
                .jwtID(jwtId)
                .issueTime(Date.from(issuedAt))
                .expirationTime(Date.from(issuedAt.plus(Objects.requireNonNull(lifetime, "lifetime"))));

        if (TYPE_USER.equals(type)) {
            claims.claim("sid", sessionId)
                    .claim("est", accountStatus)
                    .claim("pwd", passwordChangeRequired)
                    .claim("onb", onboardingPending);
        } else {
            claims.audience(audience).claim("scope", scope);
            if (onBehalfOf != null) {
                claims.claim("on_behalf_of", onBehalfOf);
            }
        }

        return claims.build();
    }

    /**
     * Returns the JWT id embedded in these claims.
     *
     * @return the {@code jti} value
     */
    public String jti() {
        return jwtId;
    }

    /** Fluent builder for {@link TokenClaims}. */
    public static final class Builder {

        /** Token type: {@code user} or {@code service}. */
        private final String type;

        /** JWT subject (user id or client id). */
        private final String subject;

        /** Role names carried in the {@code roles} claim. */
        private List<String> roles;

        /** Session id for person tokens ({@code sid}). */
        private String sessionId;

        /** Account status for person tokens ({@code est}). */
        private String accountStatus;

        /** Whether a password change is required ({@code pwd}). */
        private Boolean passwordChangeRequired;

        /** Whether onboarding is still pending ({@code onb}). */
        private Boolean onboardingPending;

        /** Destination audience for service tokens. */
        private String audience;

        /** Space-separated scopes for service tokens. */
        private String scope;

        /** Optional acting user id for service tokens ({@code on_behalf_of}). */
        private String onBehalfOf;

        /** JWT id ({@code jti}). */
        private String jwtId = UUID.randomUUID().toString();

        private Builder(String tokenType, String tokenSubject) {
            this.type = tokenType;
            this.subject = tokenSubject;
        }

        /**
         * Sets the acting user for a service token.
         * @param actor acting user id, or {@code null} to clear
         * @return this builder
         */
        @SuppressWarnings("PMD.NullAssignment")
        public Builder withOnBehalfOf(UUID actor) {
            if (!TYPE_SERVICE.equals(type)) {
                throw new IllegalStateException("on_behalf_of only applies to service tokens");
            }
            // PMD NullAssignment: intentional - null actor clears on_behalf_of.
            this.onBehalfOf = actor == null ? null : actor.toString();
            return this;
        }

        /**
         * Overrides the randomly generated JWT id.
         *
         * @param jti the JWT id to embed
         * @return this builder
         */
        public Builder withJti(String jti) {
            this.jwtId = Objects.requireNonNull(jti, "jwtId");
            return this;
        }

        /**
         * Builds an immutable {@link TokenClaims} from the current state.
         *
         * @return the claim set holder
         */
        public TokenClaims build() {
            return new TokenClaims(this);
        }
    }
}
