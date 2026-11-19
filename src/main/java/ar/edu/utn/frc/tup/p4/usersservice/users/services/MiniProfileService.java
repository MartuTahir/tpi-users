package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.MiniProfileByIdResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.MiniProfileResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.UserProfileDetails;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserProfileDetailsRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * The profile card any signed-in person may open for another account. It is
 * not {@link UserService#profile}: that endpoint is closed to a STUDENT on
 * purpose (CA2 of US #224), and what is open here is a separate, smaller
 * contract with no field a role could unlock.
 */
@Service
@SuppressWarnings("PMD.CommentSize")
public class MiniProfileService {

    /** User persistence. */
    private final UserRepository users;
    /** Extended profile data; the e-mail flag and access dates are never read here. */
    private final UserProfileDetailsRepository details;
    /** Presigns the avatar and banner read URLs. */
    private final ProfileImageStorage images;
    /** Opaque reference of an account, for public URLs. */
    private final PublicRefCodec publicRefs;

    /**
     * @param userRepository user persistence
     * @param profileDetailsRepository extended profile data
     * @param imageStorage profile image storage
     * @param publicRefCodec opaque reference of an account
     */
    public MiniProfileService(UserRepository userRepository,
                              UserProfileDetailsRepository profileDetailsRepository,
                              ProfileImageStorage imageStorage,
                              PublicRefCodec publicRefCodec) {
        this.users = userRepository;
        this.details = profileDetailsRepository;
        this.images = imageStorage;
        this.publicRefs = publicRefCodec;
    }

    /**
     * Returns the card of an active account. A missing, deactivated or not yet
     * active account all answer the same 404, so the response never reveals
     * which of them it was.
     *
     * @param id the account whose card is requested
     * @return the card; absent optional fields are null, no links is empty
     */
    @Transactional(readOnly = true)
    public MiniProfileResponse find(UUID id) {
        User u = users.findByIdAndDeletedAtIsNull(id)
                .filter(user -> user.getAccountStatus() == AccountStatus.ACTIVE)
                .orElseThrow(ApiException::routeNotFound);
        return find(id, u.getOrganizationId());
    }

    /** Reads a profile card only from the supplied organization namespace.
     * @param id account whose card is requested
     * @param organizationId trusted organization scope
     * @return the scoped card
     */
    @Transactional(readOnly = true)
    public MiniProfileResponse find(UUID id, UUID organizationId) {
        User u = users.findByOrganizationIdAndIdAndDeletedAtIsNull(organizationId, id)
                .filter(user -> user.getAccountStatus() == AccountStatus.ACTIVE)
                .orElseThrow(ApiException::routeNotFound);
        // No extended profile row: an empty, unsaved one gives the defaults.
        UserProfileDetails extra = details.findByUserIdAndDeletedAtIsNull(id)
                .orElseGet(() -> UserProfileDetails.create(id));
        return new MiniProfileResponse(u.getId().toString(), publicRefs.encode(u.getId()),
                u.getFirstNames(), u.getLastNames(),
                u.getGithubUsername(), images.readUrl(u.getAvatarRef()),
                images.readUrl(u.getBannerRef()), extra.getDescription(), extra.getCountry(),
                extra.getCity(), extra.getTimeZone(), extra.getWorkplace(), extra.getSocialLinks());
    }

    /**
     * Resolves the account id of an identifier that came from a URL: a UUID or
     * the opaque public reference of the account.
     *
     * @param idOrRef id or public reference of the account
     * @return the account id
     */
    public UUID resolveId(String idOrRef) {
        return publicRefs.resolve(idOrRef);
    }

    /**
     * Same as {@link #find(UUID)}, for an id that came from a URL: a UUID or
     * the opaque public reference of the account.
     *
     * @param idOrRef id or public reference of the account
     * @return name, GitHub username, avatar, banner and description
     */
    @Transactional(readOnly = true)
    public MiniProfileResponse find(String idOrRef) {
        return find(publicRefs.resolve(idOrRef));
    }

    /**
     * Returns mini profiles for distinct active accounts of one organization in
     * request order. Missing, deleted, non-active accounts and accounts of another
     * organization all receive the same minimal row.
     *
     * @param ids 1 to 200 requested account ids
     * @param organizationId trusted organization scope, or null for the platform namespace
     * @return one row per distinct id, preserving the first occurrence order
     */
    @Transactional(readOnly = true)
    public List<MiniProfileByIdResponse> findAll(List<UUID> ids, UUID organizationId) {
        Set<UUID> distinct = new LinkedHashSet<>(ids);
        Map<UUID, User> activeUsers = new HashMap<>();
        for (User user : users.findByOrganizationIdAndIdInAndDeletedAtIsNull(organizationId, distinct)) {
            if (user.getAccountStatus() == AccountStatus.ACTIVE) {
                activeUsers.put(user.getId(), user);
            }
        }
        return distinct.stream().<MiniProfileByIdResponse>map(id -> {
            User user = activeUsers.get(id);
            if (user == null) {
                return MiniProfileByIdResponse.notFound(id.toString());
            }
            return MiniProfileByIdResponse.found(id.toString(), user.getFirstNames(), user.getLastNames(),
                    user.getGithubUsername(), images.readUrl(user.getAvatarRef()));
        }).toList();
    }
}
