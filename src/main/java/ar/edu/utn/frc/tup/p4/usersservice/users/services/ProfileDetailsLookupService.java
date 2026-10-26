package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.OtherProfileDetailsResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.UserProfileDetails;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserProfileDetailsRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

/**
 * Reads the extended profile of another account for staff. One place decides
 * what each role sees, so no client has to: ADMIN gets everything, GESTOR the
 * e-mail only when the person made it visible, PROFESSOR never the e-mail,
 * and the access dates are ADMIN only. A STUDENT never reaches it.
 */
@Service
public class ProfileDetailsLookupService {

    /** Extended-profile rows. */
    private final UserProfileDetailsRepository details;
    /** Accounts, for the caller's role and the target's e-mail. */
    private final UserRepository users;
    /** Resolves the id or the opaque reference of a URL. */
    private final PublicRefCodec publicRefs;

    /**
     * @param detailsRepository extended-profile repository
     * @param userRepository account repository
     * @param publicRefCodec opaque reference of an account
     */
    public ProfileDetailsLookupService(UserProfileDetailsRepository detailsRepository,
                                       UserRepository userRepository, PublicRefCodec publicRefCodec) {
        this.details = detailsRepository;
        this.users = userRepository;
        this.publicRefs = publicRefCodec;
    }

    /**
     * @param actorId the person asking
     * @param idOrRef id or public reference of the account
     * @return what the caller's role may see, defaulted when never set
     */
    @Transactional(readOnly = true)
    public OtherProfileDetailsResponse find(UUID actorId, String idOrRef) {
        Role actorRole = users.findByIdAndDeletedAtIsNull(actorId)
                .orElseThrow(ApiException::accessDenied).getRole();
        if (actorRole == Role.STUDENT) {
            throw ApiException.accessDenied();
        }
        UUID id = publicRefs.resolve(idOrRef);
        User target = users.findByIdAndDeletedAtIsNull(id).orElseThrow(ApiException::accessDenied);
        UserProfileDetails row = details.findByUserIdAndDeletedAtIsNull(id).orElse(null);
        boolean visible = row != null && row.isEmailVisibleToCourse();
        boolean admin = actorRole == Role.ADMIN;
        String email = admin || actorRole == Role.GESTOR && visible ? target.getEmail() : null;
        if (row == null) {
            return new OtherProfileDetailsResponse(null, null, null, null, null, List.of(), false,
                    email, null, null);
        }
        return new OtherProfileDetailsResponse(row.getCountry(), row.getCity(), row.getTimeZone(),
                row.getDescription(), row.getWorkplace(), row.getSocialLinks(), visible, email,
                admin ? row.getFirstAccessAt() : null, admin ? row.getLastAccessAt() : null);
    }
}
