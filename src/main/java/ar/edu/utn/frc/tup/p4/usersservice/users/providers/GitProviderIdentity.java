package ar.edu.utn.frc.tup.p4.usersservice.users.providers;

/**
 * External identity. Email is the Bitbucket author; GitHub leaves it null.
 *
 * @param externalUserId stable id of the account at the provider
 * @param username display name of the account at the provider
 * @param authorEmail confirmed email, or null for GitHub
 */
public record GitProviderIdentity(String externalUserId, String username, String authorEmail) {

    /**
     * Identity without an author email. Used by GitHub.
     *
     * @param providerUserId stable id of the account at the provider
     * @param displayName display name of the account at the provider
     */
    public GitProviderIdentity(String providerUserId, String displayName) {
        this(providerUserId, displayName, null);
    }
}
