package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.ActiveUserIdsPageResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.UserByIdResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.UserDirectoryEntry;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.UserDirectoryPageResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.UserIdentityResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.ActiveAccountRow;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Read-only user directory for other services (#141). */
// Each contextual overload documents every parameter for Checkstyle.
@SuppressWarnings("PMD.CommentSize")
@Service
public class UserDirectoryService {

    /** Legacy service calls without explicit context remain limited to TUP. */
    private static final UUID TUP_ID = UUID.fromString("00000000-0000-4000-8000-000000000001");

    /** Logger recording only which directory read fell back to the legacy scope. */
    private static final Logger LOG = LoggerFactory.getLogger(UserDirectoryService.class);

    /** Shortest accepted search term. */
    public static final int MIN_QUERY = 2;

    /** Longest accepted search term. */
    public static final int MAX_QUERY = 100;

    /** Most words a search term may have; each one costs a predicate. */
    public static final int MAX_WORDS = 4;

    /** Page size used when the caller sends none. */
    public static final int DEFAULT_SIZE = 20;

    /** Largest page size a caller may ask for. */
    public static final int MAX_SIZE = 50;

    /** Page size used when the caller sends none, for {@link #activeIds}. */
    public static final int ACTIVE_IDS_DEFAULT_SIZE = 100;

    /** Largest page size for {@link #activeIds} - bigger than search's. */
    public static final int ACTIVE_IDS_MAX_SIZE = 500;

    /** Wire name of the search term in an error item. */
    private static final String FIELD_QUERY = "q";

    /** Account lookup. */
    private final UserRepository users;

    /**
     * @param userRepo repository for user accounts
     */
    public UserDirectoryService(UserRepository userRepo) {
        this.users = userRepo;
    }

    /**
     * Searches ACTIVE accounts; the word-prefix rules are in the SPEC.
     *
     * @param query the search term, 2..100 characters, at most 4 words
     * @param page zero-based page index
     * @param size page size, 1 to 50
     * @return the requested page, possibly empty
     */
    @Transactional(readOnly = true)
    public UserDirectoryPageResponse search(String query, int page, int size) {
        return search(query, page, size, TUP_ID);
    }

    /** Searches active accounts inside the gateway-validated organization context.
     *
     * @param query search term
     * @param page zero-based page index
    * @param size page size
    * @param organizationId validated context, or null for the legacy TUP scope
    * @return the requested page, possibly empty
    */
    @Transactional(readOnly = true)
    public UserDirectoryPageResponse search(String query, int page, int size, UUID organizationId) {
        String term = query == null ? "" : query.trim();
        if (term.isEmpty()) {
            throw ApiException.required("q is required.", FIELD_QUERY);
        }
        String lengthDetail = "q must be 2..100 characters";
        if (term.length() < MIN_QUERY) {
            throw ApiException.tooShort(lengthDetail, FIELD_QUERY, MIN_QUERY, ApiException.UNIT_CHARACTERS);
        }
        if (term.length() > MAX_QUERY) {
            throw ApiException.tooLong(lengthDetail, FIELD_QUERY, MAX_QUERY, ApiException.UNIT_CHARACTERS);
        }
        if (page < 0) {
            throw ApiException.belowMinimum("page must be >= 0", "page", 0);
        }
        if (size < 1 || size > MAX_SIZE) {
            throw ApiException.outOfRange("size must be 1.." + MAX_SIZE, "size", 1, MAX_SIZE);
        }
        List<String> words = words(term);
        if (words.size() > MAX_WORDS) {
            throw ApiException.tooLong("q must have at most " + MAX_WORDS + " words", FIELD_QUERY, MAX_WORDS,
                    ApiException.UNIT_WORDS);
        }
        UUID scope = scope(organizationId, "search");
        Page<User> result = users.searchActive(scope.toString(), escapeLike(term),
                word(words, 0), word(words, 1), word(words, 2), word(words, MAX_WORDS - 1),
                PageRequest.of(page, size));
        List<UserDirectoryEntry> content = result.getContent().stream()
                .map(UserDirectoryService::toEntry)
                .toList();
        return new UserDirectoryPageResponse(content, page, size,
                result.getTotalElements(), result.getTotalPages());
    }

    /**
     * Ids of every ACTIVE, non-deleted account, any role - the base list a
     * mass-notification fan-out (DEC-T15) needs.
     *
     * @param page zero-based page index
     * @param size page size, 1 to {@value #ACTIVE_IDS_MAX_SIZE}
     * @return the requested page, possibly empty
     */
    @Transactional(readOnly = true)
    public ActiveUserIdsPageResponse activeIds(int page, int size) {
        return activeIds(page, size, null);
    }

    /**
     * Ids of the ACTIVE, non-deleted accounts with their organization. Unlike the
     * other directory reads, no organization means every organization: the
     * platform-wide fan-out (DEC-T15) has always read this list globally, and each
     * row names its organization so a consumer can resolve names per organization.
     *
     * @param page zero-based page index
     * @param size page size, 1 to {@value #ACTIVE_IDS_MAX_SIZE}
     * @param organizationId organization the service asserted (P9), or null for all
     * @return the requested page, possibly empty
     */
    @Transactional(readOnly = true)
    public ActiveUserIdsPageResponse activeIds(int page, int size, UUID organizationId) {
        if (page < 0) {
            throw ApiException.belowMinimum("page must be >= 0", "page", 0);
        }
        if (size < 1 || size > ACTIVE_IDS_MAX_SIZE) {
            throw ApiException.outOfRange("size must be 1.." + ACTIVE_IDS_MAX_SIZE, "size", 1, ACTIVE_IDS_MAX_SIZE);
        }
        PageRequest request = PageRequest.of(page, size);
        Page<ActiveAccountRow> result = organizationId == null
                ? users.findActiveAccounts(request)
                : users.findActiveAccountsByOrganizationId(organizationId, request);
        List<String> content = result.getContent().stream().map(row -> row.getId().toString()).toList();
        List<ActiveUserIdsPageResponse.Item> items = result.getContent().stream()
                .map(row -> new ActiveUserIdsPageResponse.Item(row.getId().toString(),
                        row.getOrganizationId() == null ? null : row.getOrganizationId().toString()))
                .toList();
        return new ActiveUserIdsPageResponse(content, items, page, size,
                result.getTotalElements(), result.getTotalPages());
    }

    /**
     * Identity of one account in any status; a deleted one does not exist.
     *
     * @param userId the account id
     * @return the account's identity
     */
    @Transactional(readOnly = true)
    public UserIdentityResponse lookup(UUID userId) {
        return lookup(userId, TUP_ID);
    }

    /** Resolves identity only inside the gateway-validated organization context.
     *
     * @param userId account to resolve
     * @param organizationId validated context, or null for the legacy TUP scope
     * @return the account identity
     */
    @Transactional(readOnly = true)
    public UserIdentityResponse lookup(UUID userId, UUID organizationId) {
        UUID scope = scope(organizationId, "lookup");
        User user = users.findByOrganizationIdAndIdAndDeletedAtIsNull(scope, userId)
                .orElseThrow(ApiException::userNotFound);
        return new UserIdentityResponse(user.getId().toString(), user.getRole(), user.getAccountStatus(),
                user.getFirstNames(), user.getLastNames(),
                UserBatchService.composeFullName(user.getFirstNames(), user.getLastNames()));
    }

    /**
     * Resolves names for a batch of ids, one row per distinct id in request order.
     *
     * @param ids 1 to 200 ids
     * @return one row per distinct id, with {@code found} set
     */
    @Transactional(readOnly = true)
    public List<UserByIdResponse> byIds(List<UUID> ids) {
        return byIds(ids, TUP_ID);
    }

    /** Resolves names only inside the gateway-validated organization context.
     *
     * @param ids account identifiers to resolve
     * @param organizationId validated context, or null for the legacy TUP scope
     * @return one row per distinct id in request order
     */
    @Transactional(readOnly = true)
    public List<UserByIdResponse> byIds(List<UUID> ids, UUID organizationId) {
        UUID scope = scope(organizationId, "by-ids");
        Set<UUID> distinct = new LinkedHashSet<>(ids);
        Map<UUID, User> found = new HashMap<>();
        for (User user : users.findByOrganizationIdAndIdInAndDeletedAtIsNull(scope, distinct)) {
            found.put(user.getId(), user);
        }
        return distinct.stream().map(id -> {
            User user = found.get(id);
            return user == null
                    ? UserByIdResponse.notFound(id.toString())
                    : new UserByIdResponse(id.toString(), true, user.getFirstNames(), user.getLastNames(),
                            user.getRole(), user.getAccountStatus());
        }).toList();
    }

    private static UserDirectoryEntry toEntry(User user) {
        return new UserDirectoryEntry(user.getId().toString(), user.getFirstNames(), user.getLastNames(),
                UserBatchService.composeFullName(user.getFirstNames(), user.getLastNames()),
                user.getLegajo(), user.getEmail(), user.getRole(), user.getAccountStatus());
    }

    /**
     * Splits a trimmed term on whitespace.
     *
     * @param term the trimmed search term
     * @return its words, in order
     */
    public static List<String> words(String term) {
        return List.of(term.split("\\s+"));
    }

    /**
     * The escaped word at {@code index}, or empty past the last one.
     *
     * @param words the words of the term
     * @param index zero-based position
     * @return the escaped word, or an empty string
     */
    private static String word(List<String> words, int index) {
        return index < words.size() ? escapeLike(words.get(index)) : "";
    }

    /**
     * Escapes {@code like} wildcards so the term is matched literally.
     *
     * @param term the raw search term
     * @return the term with backslash, percent and underscore escaped
     */
    public static String escapeLike(String term) {
        return term.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    /**
     * P9: a service names its organization with {@code ?organization_id=}.
     * A caller that sends none keeps the legacy TUP scope, logged so the
     * remaining legacy clients can be found and migrated.
     *
     * @param organizationId validated context, or null for a legacy caller
     * @param operation directory operation, for the log line only
     * @return the organization the read is scoped to
     */
    private static UUID scope(UUID organizationId, String operation) {
        if (organizationId != null) {
            return organizationId;
        }
        LOG.warn("Directory {} without organization context; using legacy TUP scope", operation);
        return TUP_ID;
    }
}
