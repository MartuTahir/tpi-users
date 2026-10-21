package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.UserProfileDetails;

import java.util.List;
import java.util.UUID;

/**
 * Builds profile rows for tests without {@code updateDetails}' seven positional
 * arguments, where a reordered or new parameter would compile and silently put
 * a value in the wrong field.
 */
public final class UserProfileDetailsFixtures {

    private UserProfileDetailsFixtures() {
    }

    /**
     * A row with every public field filled and the e-mail flag switched on, so a test can
     * prove the flag is the one thing a profile card never repeats.
     *
     * @param userId the owning platform user id
     * @return a fully filled profile row
     */
    public static UserProfileDetails complete(UUID userId) {
        UserProfileDetails details = UserProfileDetails.create(userId);
        details.updateDetails("AR", "Cordoba", "America/Argentina/Cordoba", "Backend and coffee", true,
                "Techforb", List.of("https://www.linkedin.com/in/anaperez", "https://github.com/anaperez"));
        return details;
    }
}
