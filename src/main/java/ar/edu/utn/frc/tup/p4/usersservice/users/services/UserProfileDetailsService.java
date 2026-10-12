package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.UpdateUserProfileDetailsRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.UserProfileDetailsResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.UserProfileDetails;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserProfileDetailsRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * HU #4075 - the caller's own extended profile: country, city, time zone,
 * e-mail visibility to the course, and first/last successful login. Lives in
 * its own table so {@code UserMeResponse} and {@code ProfileResponse} never
 * change.
 */
@Service
public class UserProfileDetailsService {

    /** Default response for a user who never touched their extended profile. */
    private static final UserProfileDetailsResponse EMPTY =
            new UserProfileDetailsResponse(null, null, null, null, false, null, null, null, List.of());

    /** A "&lt;" that opens a tag or comment; "&lt;3" and "1 &lt; 2" do not match. */
    private static final Pattern HTML_TAG = Pattern.compile("<(?:/?[A-Za-z]|[!?])");

    /** Stores the extended profile rows. */
    private final UserProfileDetailsRepository details;

    /** Confirms the caller is a real, active account. */
    private final UserRepository users;

    /**
     * @param detailsRepository extended-profile repository
     * @param userRepository user repository, used to confirm the account is active
     */
    public UserProfileDetailsService(UserProfileDetailsRepository detailsRepository,
                                     UserRepository userRepository) {
        this.details = detailsRepository;
        this.users = userRepository;
    }

    /**
     * Reads the caller's extended profile, defaulting every field when the
     * row does not exist yet (CA1 - never a 404).
     *
     * @param userId the caller's id
     * @return the extended profile, defaulted when never set
     */
    @Transactional(readOnly = true)
    public UserProfileDetailsResponse get(UUID userId) {
        requireActiveUser(userId);
        return details.findByUserIdAndDeletedAtIsNull(userId)
                .map(UserProfileDetailsService::toResponse)
                .orElse(EMPTY);
    }

    /**
     * Applies a partial update, creating the row on first use (CA2). Rejects
     * an invalid country or time zone before touching the row (CA3).
     *
     * @param userId the caller's id
     * @param request the fields to change; a {@code null} field is left as-is
     * @return the extended profile after the update
     */
    @Transactional
    public UserProfileDetailsResponse update(UUID userId, UpdateUserProfileDetailsRequest request) {
        requireActiveUser(userId);
        validate(request);
        String city = normalizeText(request.city(), "city", UserProfileDetails.CITY_MAX_LENGTH);
        String description = normalizeText(request.description(), "description",
                UserProfileDetails.DESCRIPTION_MAX_LENGTH);
        String workplace = normalizeText(request.workplace(), "workplace",
                UserProfileDetails.WORKPLACE_MAX_LENGTH);
        List<String> socialLinks = SocialLinks.normalize(request.socialLinks());

        UserProfileDetails row = details.findByUserIdAndDeletedAtIsNull(userId)
                .orElseGet(() -> UserProfileDetails.create(userId));
        row.updateDetails(request.country(), city, request.timeZone(),
                description, request.emailVisibleToCourse(), workplace, socialLinks);
        details.save(row);
        return toResponse(row);
    }

    /**
     * Records a successful login (DEC per HU #4075: decoupled from #4068).
     * Creates the row on the user's first login, sets {@code firstAccessAt}
     * only then, and always moves {@code lastAccessAt} forward. Own transaction:
     * a racing first-login insert must not mark the caller's one rollback-only.
     *
     * @param userId the user who just completed a login
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordAccess(UUID userId) {
        UserProfileDetails row = details.findByUserIdAndDeletedAtIsNull(userId)
                .orElseGet(() -> UserProfileDetails.create(userId));
        row.recordAccess();
        details.save(row);
    }

    private void validate(UpdateUserProfileDetailsRequest request) {
        if (request.country() != null && !UserProfileDetails.isValidCountry(request.country())) {
            throw ApiException.validation("Invalid ISO-3166-1 alpha-2 country code.");
        }
        if (request.timeZone() != null && !UserProfileDetails.isValidTimeZone(request.timeZone())) {
            throw ApiException.validation("Invalid IANA time zone id.");
        }
    }

    /**
     * Trims, collapses whitespace, then checks length and HTML. Blank stays "".
     *
     * @param text the raw value, or {@code null} when not sent
     * @param field the field name, used in the error message
     * @param maxLength the longest normalized value that fits the column
     * @return the normalized value, or {@code null} when not sent
     */
    private static String normalizeText(String text, String field, int maxLength) {
        if (text == null) {
            return null;
        }
        String normalized = text.trim().replaceAll("\\s+", " ");
        if (normalized.length() > maxLength) {
            throw ApiException.validation("The " + field + " cannot exceed " + maxLength + " characters.");
        }
        if (HTML_TAG.matcher(normalized).find()) {
            throw ApiException.validation("The " + field + " cannot contain HTML.");
        }
        return normalized;
    }

    private void requireActiveUser(UUID userId) {
        User user = users.findByIdAndDeletedAtIsNull(userId)
                .orElseThrow(ApiException::accessDenied);
        if (user.getAccountStatus() != AccountStatus.ACTIVE) {
            throw ApiException.accessDenied();
        }
    }

    private static UserProfileDetailsResponse toResponse(UserProfileDetails row) {
        return new UserProfileDetailsResponse(row.getCountry(), row.getCity(), row.getTimeZone(),
                row.getDescription(), row.isEmailVisibleToCourse(), row.getFirstAccessAt(),
                row.getLastAccessAt(), row.getWorkplace(), row.getSocialLinks());
    }
}
