package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.users.dto.LastLoginProjection;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.RosterByIdResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.UserBatchResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.BatchEmailStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.EmailWhitelistRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserProfileDetailsRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import jakarta.validation.Validator;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Batch lookup of user roster entries by email (D8, D9, D10, D11) and by id.
 */
@Service
@SuppressWarnings("PMD.CommentSize")
public class UserBatchService {

    /** Maximum character length of a valid email address per RFC 5321 / D3. */
    public static final int MAX_EMAIL_LENGTH = 254;

    /** Repository for active user accounts. */
    private final UserRepository users;

    /** Repository for active whitelist entries. */
    private final EmailWhitelistRepository whitelist;

    /** Source of each user's last login; login_history will be purged (#131). */
    private final UserProfileDetailsRepository profileDetails;

    /** Bean Validator used for programmatic per-element email validation. */
    private final Validator validator;

    /**
     * Creates the batch roster lookup service.
     *
     * @param userRepo repository for user accounts
     * @param whitelistRepo repository for email whitelist rows
     * @param profileDetailsRepo source of each user's last login
     * @param beanValidator Jakarta Bean Validator instance
     */
    public UserBatchService(
            UserRepository userRepo,
            EmailWhitelistRepository whitelistRepo,
            UserProfileDetailsRepository profileDetailsRepo,
            Validator beanValidator) {
        this.users = userRepo;
        this.whitelist = whitelistRepo;
        this.profileDetails = profileDetailsRepo;
        this.validator = beanValidator;
    }

    /**
     * Checks whether a single email element passes programmatic Bean Validation
     * ({@code @NotBlank @Email @Size(max = 254)}) without trimming.
     *
     * @param validator the Jakarta Bean Validator instance
     * @param candidate the raw email string to validate
     * @return {@code true} when the candidate is a valid email element
     */
    public static boolean isValidEmailElement(Validator validator, String candidate) {
        return candidate != null
                && validator.validate(new EmailCandidate(candidate)).isEmpty();
    }

    /**
     * Classifies each unique email in first-occurrence order inside one trusted
     * organization namespace, using at most three SQL statements regardless of batch size.
     * @param rawEmails raw email candidates
     * @param organizationId organization scope from gateway context
     * @return one classified row per unique email in first-occurrence order
     */
    @Transactional(readOnly = true)
    public List<UserBatchResponse> byEmails(List<String> rawEmails, UUID organizationId) {
        if (rawEmails == null || rawEmails.isEmpty()) {
            return List.of();
        }

        Map<String, String> firstRawByNormalized = new LinkedHashMap<>();
        Set<String> validNormalized = new LinkedHashSet<>();

        for (String raw : rawEmails) {
            String key = raw.toLowerCase(Locale.ROOT);
            if (firstRawByNormalized.putIfAbsent(key, raw) == null
                    && isValidEmailElement(validator, raw)) {
                validNormalized.add(key);
            }
        }

        if (validNormalized.isEmpty()) {
            return firstRawByNormalized.values().stream()
                    .map(raw -> UserBatchResponse.nonRegistered(raw, BatchEmailStatus.INVALID))
                    .toList();
        }

        Map<String, User> usersByEmail = loadUsersByEmail(validNormalized, organizationId);
        Map<UUID, Instant> lastLogins = loadLastLogins(usersByEmail);
        Set<String> invitedEmails = loadInvitedEmails(validNormalized, usersByEmail.keySet(), organizationId);

        List<UserBatchResponse> result = new ArrayList<>(firstRawByNormalized.size());
        for (Map.Entry<String, String> entry : firstRawByNormalized.entrySet()) {
            result.add(toResponse(
                    entry.getKey(),
                    entry.getValue(),
                    validNormalized.contains(entry.getKey()),
                    usersByEmail,
                    lastLogins,
                    invitedEmails));
        }
        return result;
    }

    /**
     * Resolves each distinct id inside one trusted organization namespace with a single
     * SQL statement. Ids of other organizations, deleted accounts and unknown ids come
     * back as {@code found: false}, so no email leaks across organizations.
     *
     * @param ids account identifiers to resolve
     * @param organizationId organization scope from gateway context
     * @return one row per distinct id in first-occurrence order
     */
    @Transactional(readOnly = true)
    public List<RosterByIdResponse> byIds(List<UUID> ids, UUID organizationId) {
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        Set<UUID> distinct = new LinkedHashSet<>(ids);
        Map<UUID, User> found = new HashMap<>(distinct.size());
        for (User user : users.findByOrganizationIdAndIdInAndDeletedAtIsNull(organizationId, distinct)) {
            found.put(user.getId(), user);
        }
        List<RosterByIdResponse> result = new ArrayList<>(distinct.size());
        for (UUID id : distinct) {
            User user = found.get(id);
            result.add(user == null
                    ? RosterByIdResponse.notFound(id.toString())
                    : new RosterByIdResponse(id.toString(), true, user.getFirstNames(), user.getLastNames(),
                            user.getEmail(), user.getRole(), user.getAccountStatus(), user.getLegajo()));
        }
        return result;
    }

    private Map<String, User> loadUsersByEmail(Set<String> validNormalized, UUID organizationId) {
        List<User> matchedUsers = users.findByActiveEmailIn(organizationId, validNormalized);
        Map<String, User> byEmail = new HashMap<>(matchedUsers.size());
        for (User user : matchedUsers) {
            byEmail.put(user.getEmail().toLowerCase(Locale.ROOT), user);
        }
        return byEmail;
    }

    private Map<UUID, Instant> loadLastLogins(Map<String, User> usersByEmail) {
        if (usersByEmail.isEmpty()) {
            return Map.of();
        }
        Set<UUID> userIds = new LinkedHashSet<>(usersByEmail.size());
        for (User user : usersByEmail.values()) {
            userIds.add(user.getId());
        }
        List<LastLoginProjection> rows = profileDetails.findLastLoginByUserIds(userIds);
        Map<UUID, Instant> lastLogins = new HashMap<>(rows.size());
        for (LastLoginProjection row : rows) {
            lastLogins.put(row.getUserId(), row.getLastLoginAt());
        }
        return lastLogins;
    }

    private Set<String> loadInvitedEmails(Set<String> validNormalized, Set<String> registeredEmails,
                                          UUID organizationId) {
        Set<String> unmatched = new LinkedHashSet<>(validNormalized);
        unmatched.removeAll(registeredEmails);
        if (unmatched.isEmpty()) {
            return Set.of();
        }
        List<String> found = whitelist.findActiveEmailsIn(organizationId.toString(), unmatched);
        Set<String> invited = new HashSet<>(found.size());
        for (String email : found) {
            if (email != null) {
                invited.add(email.toLowerCase(Locale.ROOT));
            }
        }
        return invited;
    }

    private static UserBatchResponse toResponse(
            String normalized,
            String raw,
            boolean valid,
            Map<String, User> usersByEmail,
            Map<UUID, Instant> lastLogins,
            Set<String> invitedEmails) {
        if (!valid) {
            return UserBatchResponse.nonRegistered(raw, BatchEmailStatus.INVALID);
        }
        User user = usersByEmail.get(normalized);
        if (user != null) {
            return new UserBatchResponse(
                    user.getId().toString(),
                    normalized,
                    user.getFirstNames(),
                    user.getLastNames(),
                    composeFullName(user.getFirstNames(), user.getLastNames()),
                    user.getRole(),
                    user.getAccountStatus(),
                    lastLogins.get(user.getId()),
                    BatchEmailStatus.REGISTERED);
        }
        if (invitedEmails.contains(normalized)) {
            return UserBatchResponse.nonRegistered(normalized, BatchEmailStatus.INVITED);
        }
        return UserBatchResponse.nonRegistered(normalized, BatchEmailStatus.NOT_FOUND);
    }

    static String composeFullName(String firstNames, String lastNames) {
        String first = firstNames == null ? "" : firstNames.trim();
        String last = lastNames == null ? "" : lastNames.trim();
        if (first.isEmpty()) {
            return last;
        }
        if (last.isEmpty()) {
            return first;
        }
        return first + " " + last;
    }

    private record EmailCandidate(
            @NotBlank @Email @Size(max = MAX_EMAIL_LENGTH) String email) { }
}
