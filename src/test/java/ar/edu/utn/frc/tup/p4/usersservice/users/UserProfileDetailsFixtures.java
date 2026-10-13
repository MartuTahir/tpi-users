package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.UserProfileDetails;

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
     * @param userId the owning platform user id
     * @param description the public description, every other field left at its default
     * @return a profile row holding only that description
     */
    public static UserProfileDetails withDescription(UUID userId, String description) {
        UserProfileDetails details = UserProfileDetails.create(userId);
        details.updateDetails(null, null, null, description, null, null, null);
        return details;
    }
}
