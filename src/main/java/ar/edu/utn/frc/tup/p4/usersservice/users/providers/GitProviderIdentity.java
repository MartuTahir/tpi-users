package ar.edu.utn.frc.tup.p4.usersservice.users.providers;

import java.util.Objects;
import java.util.regex.Pattern;

/**
 * The only thing this service needs to know about an external identity. DEC-GL-21.
 *
 * @param externalUserId the provider's stable id for the account
 * @param username the account's display name on the provider
 */
public record GitProviderIdentity(String externalUserId, String username) {

    /** GitHub login rules: 1-39 alphanumeric or single-hyphen characters. */
    private static final Pattern GITHUB_USERNAME = Pattern.compile(
            "[A-Za-z0-9](?:[A-Za-z0-9]|-(?=[A-Za-z0-9])){0,38}");

    /** Maximum provider identifier length accepted by the persistence model. */
    private static final int MAX_EXTERNAL_ID_LENGTH = 100;

    /**
     * Enforces provider identity invariants before they reach the database.
     *
     * @param externalUserId stable provider identifier
     * @param username verified GitHub username
     */
    public GitProviderIdentity {
        Objects.requireNonNull(externalUserId, "externalUserId is required");
        Objects.requireNonNull(username, "username is required");
        if (externalUserId.isBlank() || externalUserId.length() > MAX_EXTERNAL_ID_LENGTH) {
            throw new IllegalArgumentException("externalUserId has an invalid length");
        }
        if (!GITHUB_USERNAME.matcher(username).matches()) {
            throw new IllegalArgumentException("username is not a valid GitHub login");
        }
    }
}
