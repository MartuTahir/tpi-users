package ar.edu.utn.frc.tup.p4.usersservice.users.providers;

/**
 * External identity with a provider-verified author email.
 *
 * @param externalUserId provider account id
 * @param username provider username
 * @param authorEmail verified email, or null
 */
public record GitProviderIdentity(String externalUserId, String username, String authorEmail) {

    /**
     * Identity without an author email. Retained for old GitHub links and tests.
     *
     * @param providerUserId stable id of the account at the provider
     * @param displayName display name of the account at the provider
     */
    public GitProviderIdentity(String providerUserId, String displayName) {
        this(providerUserId, displayName, null);
    }
}
