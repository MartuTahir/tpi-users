package ar.edu.utn.frc.tup.p4.usersservice.shared.security;

import java.util.UUID;

/**
 * Port through which the account and organization lifecycle revokes agent tokens (PATs).
 * It lives in {@code shared} because {@code users/} may not depend on {@code auth/}: the
 * implementation belongs to the agent-token service.
 */
@SuppressWarnings("PMD.CommentSize")
public interface AgentTokenRevoker {

    /** Why a token was revoked by the system. Stored as the {@code revoke_reason} column. */
    enum Reason {
        /** The owner revoked it. */
        USER,
        /** The owner changed or reset the password. */
        PASSWORD_CHANGED,
        /** The account was deactivated. */
        ACCOUNT_DEACTIVATED,
        /** The account role changed. */
        ROLE_CHANGED,
        /** The organization was suspended. */
        ORGANIZATION_SUSPENDED
    }

    /**
     * Revokes every live token of one professor. The database change joins the caller's
     * transaction; the Redis liveness markers are removed once it commits.
     *
     * @param userId owner of the tokens
     * @param reason why they are revoked
     */
    void revokeAllForUser(UUID userId, Reason reason);

    /**
     * Revokes every live token of an organization, with the same guarantees as
     * {@link #revokeAllForUser}.
     *
     * @param organizationId organization whose tokens are revoked
     * @param reason why they are revoked
     */
    void revokeAllForOrganization(UUID organizationId, Reason reason);
}
