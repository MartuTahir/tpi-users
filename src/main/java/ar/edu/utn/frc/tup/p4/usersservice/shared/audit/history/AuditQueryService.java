package ar.edu.utn.frc.tup.p4.usersservice.shared.audit.history;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import jakarta.persistence.criteria.Predicate;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

/**
 * Read-only search over the six audit history tables, merged into one log
 * ordered from newest to oldest.
 */
@Service
@Transactional(readOnly = true)
@SuppressWarnings({"PMD.CouplingBetweenObjects", "PMD.TooManyMethods", "PMD.CommentSize"})
public class AuditQueryService {

    /** Snapshot key for an entity's organization identifier. */
    private static final String ORGANIZATION_ID = "organization_id";

    /** Largest page the log can return. */
    public static final int MAX_PAGE_SIZE = 100;

    /** Most entries per table one request may read, i.e. {@code (page + 1) * size}. */
    public static final int MAX_WINDOW = 10_000;

    /** Wire name of the page index in an error item. */
    private static final String FIELD_PAGE = "page";

    /**
     * Snapshot key of the logical-deletion instant. Snapshot keys are HTTP
     * wire names: the snapshot travels inside a response body, so it follows
     * the snake_case convention like every other body field.
     */
    private static final String DELETED_AT = "deleted_at";

    /** Order of the log: newest first, the history version breaking ties. */
    private static final Comparator<AuditEntryResponse> NEWEST_FIRST =
            Comparator.comparing(AuditEntryResponse::changedAt).reversed()
                    .thenComparing(Comparator.comparing(AuditEntryResponse::version).reversed())
                    .thenComparing(AuditEntryResponse::entityType);

    /** History of {@code users}. */
    private final UserAuditRepository users;

    /** History of {@code email_whitelist}. */
    private final EmailWhitelistAuditRepository whitelist;

    /** History of {@code whitelist_requests}. */
    private final WhitelistRequestAuditRepository requests;

    /** History of {@code service_clients}. */
    private final ServiceClientAuditRepository serviceClients;

    /** History of {@code user_git_provider_links}. */
    private final GitProviderLinkAuditRepository gitLinks;

    /** History of {@code platform_settings}. */
    private final PlatformSettingsAuditRepository platformSettings;

    /**
     * Creates the service with the six history repositories.
     *
     * @param userHistory history of users
     * @param whitelistHistory history of whitelist entries
     * @param requestHistory history of whitelist requests
     * @param serviceClientHistory history of service clients
     * @param gitLinkHistory history of Git provider links
     * @param platformSettingsHistory history of the platform settings
     */
    // One @param per collaborator exceeds PMD's 6-line CommentSize cap.
    @SuppressWarnings("PMD.CommentSize")
    public AuditQueryService(UserAuditRepository userHistory,
                             EmailWhitelistAuditRepository whitelistHistory,
                             WhitelistRequestAuditRepository requestHistory,
                             ServiceClientAuditRepository serviceClientHistory,
                             GitProviderLinkAuditRepository gitLinkHistory,
                             PlatformSettingsAuditRepository platformSettingsHistory) {
        this.users = userHistory;
        this.whitelist = whitelistHistory;
        this.requests = requestHistory;
        this.serviceClients = serviceClientHistory;
        this.gitLinks = gitLinkHistory;
        this.platformSettings = platformSettingsHistory;
    }

    /**
     * Searches the audit log.
     *
     * <p>Every table is read up to the end of the requested page, the results
     * are merged and the page is cut out of the merge: the tables cannot be
     * paged independently without breaking the global order.
     *
     * @param filter the search filters
     * @param page zero-based page index
     * @param size page size, between 1 and {@link #MAX_PAGE_SIZE}
     * @return the requested page and the total number of matching entries
     */
    public AuditPageResponse search(AuditFilter filter, int page, int size) {
        return search(filter, page, size, null);
    }

    /** Searches only audit rows whose persisted organization matches the trusted caller scope.
     * @param filter audit query filters
     * @param page zero-based page index
     * @param size page size
     * @param organizationId trusted organization context, or null for platform-only rows
     * @return the requested page and scoped total
     */
    public AuditPageResponse search(AuditFilter filter, int page, int size, UUID organizationId) {
        validate(filter, page, size);
        PageRequest window = PageRequest.of(0, (int) ((page + 1L) * size),
                Sort.by(Sort.Direction.DESC, "updatedAt").and(Sort.by(Sort.Direction.DESC, "version")));

        List<AuditEntryResponse> merged = new ArrayList<>();
        long total = 0;
        total += collect(filter, AuditEntityType.USER, users, window, merged, this::userSnapshot, organizationId);
        total += collect(filter, AuditEntityType.WHITELIST_ENTRY, whitelist, window, merged,
                this::whitelistSnapshot, organizationId);
        total += collect(filter, AuditEntityType.WHITELIST_REQUEST, requests, window, merged,
                this::requestSnapshot, organizationId);
        total += collect(filter, AuditEntityType.SERVICE_CLIENT, serviceClients, window, merged,
                this::serviceClientSnapshot, organizationId);
        total += collect(filter, AuditEntityType.GIT_PROVIDER_LINK, gitLinks, window, merged,
                this::gitLinkSnapshot, organizationId);
        total += collect(filter, AuditEntityType.PLATFORM_SETTINGS, platformSettings, window, merged,
                this::platformSettingsSnapshot, organizationId);

        List<AuditEntryResponse> items = merged.stream()
                .sorted(NEWEST_FIRST)
                .skip((long) page * size)
                .limit(size)
                .toList();
        return new AuditPageResponse(items, page, size, total);
    }

    private <T extends AuditRecord> long collect(AuditFilter filter, AuditEntityType type,
                                                 AuditRecordRepository<T> repository,
                                                 PageRequest window, List<AuditEntryResponse> into,
                                                 Function<T, Map<String, Object>> snapshot,
                                                 UUID organizationId) {
        if (!filter.includes(type)) {
            return 0;
        }
        if ((type == AuditEntityType.SERVICE_CLIENT || type == AuditEntityType.PLATFORM_SETTINGS)
                && organizationId != null) {
            return 0;
        }
        Specification<T> spec = matching(filter, organizationId,
                type != AuditEntityType.SERVICE_CLIENT && type != AuditEntityType.PLATFORM_SETTINGS);
        Page<T> found = repository.findAll(spec, window);
        found.forEach(record -> into.add(new AuditEntryResponse(
                type, record.getEntityId(), record.getVersion(), record.getUpdatedAt(),
                record.getLastUpdatedUser(), record.getLastUpdatedService(),
                record.getLastUpdatedTraceId(), snapshot.apply(record))));
        return found.getTotalElements();
    }

    private <T extends AuditRecord> Specification<T> matching(AuditFilter filter, UUID organizationId,
                                                              boolean hasOrganization) {
        return (root, query, builder) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (hasOrganization) {
                predicates.add(organizationId == null
                        ? builder.isNull(root.get("organizationId"))
                        : builder.equal(root.get("organizationId"), organizationId));
            }
            if (filter.entityId() != null) {
                predicates.add(builder.equal(root.get("entityId"), filter.entityId()));
            }
            if (filter.actor() != null) {
                predicates.add(builder.equal(root.get("lastUpdatedUser"), filter.actor()));
            }
            if (filter.from() != null) {
                predicates.add(builder.greaterThanOrEqualTo(root.get("updatedAt"), filter.from()));
            }
            if (filter.to() != null) {
                predicates.add(builder.lessThan(root.get("updatedAt"), filter.to()));
            }
            return builder.and(predicates.toArray(new Predicate[0]));
        };
    }

    private void validate(AuditFilter filter, int page, int size) {
        if (page < 0) {
            throw ApiException.belowMinimum("page must not be negative", FIELD_PAGE, 0);
        }
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw ApiException.outOfRange("size must be between 1 and " + MAX_PAGE_SIZE, "size", 1, MAX_PAGE_SIZE);
        }
        if ((page + 1L) * size > MAX_WINDOW) {
            throw ApiException.outOfRange("(page + 1) * size must not exceed " + MAX_WINDOW, FIELD_PAGE, 0,
                    MAX_WINDOW / size - 1);
        }
        if (filter.from() != null && filter.to() != null && !filter.from().isBefore(filter.to())) {
            throw ApiException.invalidValue("from must be before to", "from");
        }
    }

    private Map<String, Object> userSnapshot(UserAudit a) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("first_names", a.getFirstNames());
        m.put("last_names", a.getLastNames());
        m.put(ORGANIZATION_ID, a.getOrganizationId());
        m.put("legajo", a.getLegajo());
        m.put("email", a.getEmail());
        m.put("role", a.getRole());
        m.put("account_status", a.getAccountStatus());
        m.put("email_verified", a.isEmailVerified());
        m.put("github_username", a.getGithubUsername());
        m.put(DELETED_AT, a.getDeletedAt());
        return m;
    }

    private Map<String, Object> whitelistSnapshot(EmailWhitelistAudit a) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put(ORGANIZATION_ID, a.getOrganizationId());
        m.put("email", a.getEmail());
        m.put("role", a.getRole());
        m.put("added_by", a.getAddedBy());
        m.put(DELETED_AT, a.getDeletedAt());
        return m;
    }

    private Map<String, Object> requestSnapshot(WhitelistRequestAudit a) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put(ORGANIZATION_ID, a.getOrganizationId());
        m.put("requested_email", a.getRequestedEmail());
        m.put("requested_by", a.getRequestedBy());
        m.put("reason", a.getReason());
        m.put("status", a.getStatus());
        m.put("resolved_by", a.getResolvedBy());
        m.put("rejection_reason", a.getRejectionReason());
        m.put("resolved_at", a.getResolvedAt());
        return m;
    }

    private Map<String, Object> serviceClientSnapshot(ServiceClientAudit a) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("client_id", a.getClientId());
        m.put("description", a.getDescription());
        m.put(DELETED_AT, a.getDeletedAt());
        return m;
    }

    private Map<String, Object> platformSettingsSnapshot(PlatformSettingsAudit a) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("git_link_required", a.isGitLinkRequired());
        return m;
    }

    private Map<String, Object> gitLinkSnapshot(GitProviderLinkAudit a) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put(ORGANIZATION_ID, a.getOrganizationId());
        m.put("user_id", a.getUserId());
        m.put("provider", a.getProvider());
        m.put("external_user_id", a.getExternalUserId());
        m.put("username", a.getUsername());
        m.put(DELETED_AT, a.getDeletedAt());
        return m;
    }
}
