package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.users.dto.UserListItemResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;

/** Account to directory row, shared by the legacy list and the paged one. */
final class UserListRows {

    private UserListRows() { }

    /**
     * @param user the account
     * @param publicRefs opaque account reference
     * @param images presigns the avatar URL
     * @return the row, with an avatar URL when the account has a photo
     */
    static UserListItemResponse of(User user, PublicRefCodec publicRefs, ProfileImageStorage images) {
        return new UserListItemResponse(user.getId().toString(), publicRefs.encode(user.getId()),
                user.getFirstNames(), user.getLastNames(), user.getLegajo(), user.getEmail(), user.getRole(),
                user.getAccountStatus(), user.getCreatedAt(), images.readUrl(user.getAvatarRef()));
    }
}
