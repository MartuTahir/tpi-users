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

    /** Claim {@code type} value for assessment tokens. */
    private static final String TYPE_ASSESSMENT = "assessment";

    /** Claim name of the roles. */
    private static final String CLAIM_ROLES = "roles";

    /** Claim name of the organization. */
    private static final String CLAIM_ORG_ID = "org_id";

    /** Claim {@code type} value for agent tokens. */
    private static final String TYPE_AGENT = "agent";

    /** Claim {@code type} value for refresh tokens. */
    private static final String TYPE_REFRESH = "refresh";

    /** Token type: {@code user} or {@code service}. */
    private final String type;

    /** JWT subject (user id or client id). */
    private final String subject;

    /** Role names carried in the {@code roles} claim. */
    private final List<String> roles;

    /** Session id for person tokens ({@code sid}). */
    private final String sessionId;

    /** Organization of a person or service token, absent for platform or orgless identities. */
    private final String organizationId;

    /** Account status for person tokens ({@code est}). */
    private final String accountStatus;

    /** Whether a password change is required ({@code pwd}). */
    private final Boolean passwordChangeRequired;

    /** Whether onboarding is still pending ({@code onb}). */
    private final Boolean onboardingPending;

    /** Whether this person token represents temporary support access. */
    private final boolean support;

    /** Destination audience for service tokens. */
    private final String audience;

    /** Space-separated scopes for service tokens. */
    private final String scope;

    /** Optional acting user id for service tokens ({@code on_behalf_of}). */
    private final String onBehalfOf;

    /** Attempt identifier for assessment tokens. */
    private final String attemptId;

    /** Explicit expiry for assessment tokens. */
    private final Instant expiresAt;

    /** Explicit issue time for assessment tokens. */
    private final Instant issuedAt;

    /** Agent token id for agent tokens ({@code pat_id}). */
    private final String patId;

    /** Agent client for agent tokens ({@code client_id}). */
    private final String clientId;

    /** JWT id ({@code jti}). */
    private final String jwtId;

    private TokenClaims(Builder builder) {
        this.type = builder.type;
        this.subject = builder.subject;
        this.roles = builder.roles;
        this.sessionId = builder.sessionId;
        this.organizationId = builder.organizationId;
        this.accountStatus = builder.accountStatus;
        this.passwordChangeRequired = builder.passwordChangeRequired;
        this.onboardingPending = builder.onboardingPending;
        this.support = builder.support;
        this.audience = builder.audience;
        this.scope = builder.scope;
        this.onBehalfOf = builder.onBehalfOf;
        this.attemptId = builder.attemptId;
        this.expiresAt = builder.expiresAt;
        this.issuedAt = builder.issuedAt;
        this.patId = builder.patId;
        this.clientId = builder.clientId;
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
        return forPerson(subject, roles, sessionId, accountStatus, passwordChangeRequired,
                onboardingPending, null);
    }

    /** Starts a person token builder scoped to one organization, or platform when null.
     *
     * @param subject user subject
     * @param roles user roles
     * @param sessionId active session identifier
     * @param accountStatus current account status
     * @param passwordChangeRequired whether a password change is required
     * @param onboardingPending whether onboarding remains pending
     * @param organizationId organization scope, or null for platform accounts
     * @return a builder prefilled with the person token claims
     */
    public static Builder forPerson(UUID subject, List<Role> roles, String sessionId,
                                    AccountStatus accountStatus, boolean passwordChangeRequired,
                                    boolean onboardingPending, UUID organizationId) {
        Builder builder = new Builder(TYPE_USER, Objects.requireNonNull(subject, "subject").toString());
        builder.roles = Objects.requireNonNull(roles, "roles").stream().map(Enum::name).toList();
        builder.sessionId = Objects.requireNonNull(sessionId, "sessionId");
        builder.accountStatus = Objects.requireNonNull(accountStatus, "accountStatus").name();
        builder.passwordChangeRequired = passwordChangeRequired;
        builder.onboardingPending = onboardingPending;
        if (organizationId != null) {
            builder.organizationId = organizationId.toString();
        }
        return builder;
    }

    /** Starts a signed refresh-token claim set.
     *
     * @param subject user subject
     * @param sessionId active session identifier
     * @param organizationId organization scope, or null for platform accounts
     * @param jti unique refresh-token identifier
     * @return a builder prefilled with the refresh token claims
     */
    public static Builder forRefresh(UUID subject, String sessionId, UUID organizationId, String jti) {
        Builder builder = new Builder(TYPE_REFRESH, Objects.requireNonNull(subject, "subject").toString());
        builder.sessionId = Objects.requireNonNull(sessionId, "sessionId");
        if (organizationId != null) {
            builder.organizationId = organizationId.toString();
        }
        builder.jwtId = Objects.requireNonNull(jti, "jti");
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
     * Starts a builder for an assessment token with an explicit expiry.
     *
     * @param studentId the student subject
     * @param attemptId the active attempt identifier
     * @param audience the destination service
     * @param scopes the requested assessment scopes
     * @param issuedAt the issue time
     * @param expiresAt the exact token expiration
     * @return the pre-filled assessment token builder
     */
    public static Builder forAssessment(UUID studentId, UUID attemptId, String audience,
                                        Set<String> scopes, Instant issuedAt, Instant expiresAt) {
        Builder builder = new Builder(TYPE_ASSESSMENT,
                Objects.requireNonNull(studentId, "studentId").toString());
        builder.attemptId = Objects.requireNonNull(attemptId, "attemptId").toString();
        builder.audience = Objects.requireNonNull(audience, "audience");
        builder.scope = String.join(" ", new TreeSet<>(Objects.requireNonNull(scopes, "scopes")));
        if (builder.scope.isBlank()) {
            throw new IllegalArgumentException("An assessment token requires at least one scope");
        }
        builder.issuedAt = Objects.requireNonNull(issuedAt, "issuedAt");
        builder.expiresAt = Objects.requireNonNull(expiresAt, "expiresAt");
        return builder;
    }

    /**
     * Starts a builder for an agent token. The roles are fixed to {@code PROFESSOR} and the
     * audience to the gateway: neither is a parameter, so no caller can widen them.
     *
     * @param professorId the professor who owns the personal access token
     * @param organizationId the organization of the token, never null
     * @param patId the personal access token id
     * @param clientId the agent client recorded on the token
     * @param scopes the token scopes
     * @param accountStatus the owner's current account status
     * @param issuedAt the issue time
     * @param expiresAt the exact token expiration
     * @return the pre-filled agent token builder
     */
    public static Builder forAgent(UUID professorId, UUID organizationId, UUID patId, String clientId,
                                   Set<String> scopes, AccountStatus accountStatus,
                                   Instant issuedAt, Instant expiresAt) {
        Builder builder = new Builder(TYPE_AGENT, Objects.requireNonNull(professorId, "professorId").toString());
        builder.organizationId = Objects.requireNonNull(organizationId, "organizationId").toString();
        builder.patId = Objects.requireNonNull(patId, "patId").toString();
        builder.clientId = Objects.requireNonNull(clientId, "clientId");
        builder.roles = List.of(Role.PROFESSOR.name());
        builder.audience = AgentScopes.AUDIENCE;
        builder.scope = AgentScopes.join(Objects.requireNonNull(scopes, "scopes"));
        if (builder.scope.isBlank()) {
            throw new IllegalArgumentException("An agent token requires at least one scope");
        }
        builder.accountStatus = Objects.requireNonNull(accountStatus, "accountStatus").name();
        builder.passwordChangeRequired = false;
        builder.onboardingPending = false;
        builder.issuedAt = Objects.requireNonNull(issuedAt, "issuedAt");
        builder.expiresAt = Objects.requireNonNull(expiresAt, "expiresAt");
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
        Instant now = hasExplicitTimes() ? issuedAt : Instant.now();
        JWTClaimsSet.Builder claims = new JWTClaimsSet.Builder()
                .issuer(Objects.requireNonNull(issuer, "issuer"))
                .subject(subject)
                .claim("type", type)
                .jwtID(jwtId)
                .issueTime(Date.from(now))
                .expirationTime(Date.from(expiryFor(now, lifetime)));

        if (TYPE_USER.equals(type)) {
            addUserClaims(claims);
        } else if (TYPE_REFRESH.equals(type)) {
            claims.claim("sid", sessionId);
            if (organizationId != null) {
                claims.claim(CLAIM_ORG_ID, organizationId);
            }
        } else if (TYPE_SERVICE.equals(type)) {
            claims.claim(CLAIM_ROLES, roles).audience(audience).claim("scope", scope);
            if (organizationId != null) {
                claims.claim(CLAIM_ORG_ID, organizationId);
            }
            if (onBehalfOf != null) {
                claims.claim("on_behalf_of", onBehalfOf);
            }
        } else if (TYPE_AGENT.equals(type)) {
            addAgentClaims(claims);
        } else {
            claims.claim("aud", audience).claim("scope", scope).claim("aid", attemptId);
        }

        return claims.build();
    }

    private Instant expiryFor(Instant now, Duration lifetime) {
        return hasExplicitTimes() ? expiresAt : now.plus(Objects.requireNonNull(lifetime, "lifetime"));
    }

    // Assessment and agent tokens are signed with the exact times their issuer chose.
    private boolean hasExplicitTimes() {
        return TYPE_ASSESSMENT.equals(type) || TYPE_AGENT.equals(type);
    }

    private void addAgentClaims(JWTClaimsSet.Builder claims) {
        claims.claim("aud", audience).claim(CLAIM_ORG_ID, organizationId).claim("pat_id", patId)
                .claim("client_id", clientId).claim("scope", scope).claim(CLAIM_ROLES, roles)
                .claim("est", accountStatus).claim("pwd", passwordChangeRequired)
                .claim("onb", onboardingPending);
    }

    private void addUserClaims(JWTClaimsSet.Builder claims) {
        claims.claim(CLAIM_ROLES, roles)
                .claim("sid", sessionId)
                .claim("est", accountStatus)
                .claim("pwd", passwordChangeRequired)
                .claim("onb", onboardingPending);
        if (organizationId != null) {
            claims.claim(CLAIM_ORG_ID, organizationId);
        }
        if (support) {
            claims.claim("support", true);
        }
    }

    /**
     * Returns the JWT id embedded in these claims.
     *
     * @return the {@code jti} value
     */
    public String jti() {
        return jwtId;
    }

    /**
     * Returns the token type.
     *
     * @return the type claim
     */
    public String tokenType() {
        return type;
    }

    /**
     * Returns the subject.
     *
     * @return the subject claim
     */
    public String tokenSubject() {
        return subject;
    }

    /**
     * Returns the attempt identifier, if this is an assessment token.
     *
     * @return the attempt identifier or {@code null}
     */
    public String tokenAttemptId() {
        return attemptId;
    }

    /**
     * Returns the audience.
     *
     * @return the destination audience
     */
    public String tokenAudience() {
        return audience;
    }

    /**
     * Returns the serialized scope.
     *
     * @return the space-separated scopes
     */
    public String serializedScope() {
        return scope;
    }

    /**
     * Returns the exact assessment expiry.
     *
     * @return the requested expiration or {@code null}
     */
    public Instant assessmentExpiry() {
        return expiresAt;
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

        /** Organization id for person, refresh and service tokens. */
        private String organizationId;

        /** Account status for person tokens ({@code est}). */
        private String accountStatus;

        /** Whether a password change is required ({@code pwd}). */
        private Boolean passwordChangeRequired;

        /** Whether onboarding is still pending ({@code onb}). */
        private Boolean onboardingPending;

        /** Whether the person token represents temporary support access. */
        private boolean support;

        /** Destination audience for service tokens. */
        private String audience;

        /** Space-separated scopes for service tokens. */
        private String scope;

        /** Optional acting user id for service tokens ({@code on_behalf_of}). */
        private String onBehalfOf;

        /** Attempt identifier for assessment tokens. */
        private String attemptId;

        /** Explicit expiry for assessment tokens. */
        private Instant expiresAt;

        /** Explicit issue time for assessment tokens. */
        private Instant issuedAt;

        /** Agent token id ({@code pat_id}). */
        private String patId;

        /** Agent client ({@code client_id}). */
        private String clientId;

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

        /** Sets the organization context for a service token.
         * @param organization organization being asserted, or null for orgless token
         * @return this builder
         */
        @SuppressWarnings("PMD.NullAssignment") // Intentional: a null organization clears the claim.
        public Builder withOrganizationId(UUID organization) {
            if (!TYPE_SERVICE.equals(type)) {
                throw new IllegalStateException("org_id on service tokens only applies to service tokens");
            }
            this.organizationId = organization == null ? null : organization.toString();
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

        /** Marks a person token as temporary support access.
         *
         * @return this builder
         */
        public Builder withSupport() {
            if (!TYPE_USER.equals(type)) {
                throw new IllegalStateException("support only applies to person tokens");
            }
            this.support = true;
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
