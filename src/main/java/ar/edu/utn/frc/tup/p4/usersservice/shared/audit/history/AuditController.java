package ar.edu.utn.frc.tup.p4.usersservice.shared.audit.history;

import ar.edu.utn.frc.tup.p4.authz.RequirePermission;
import ar.edu.utn.frc.tup.p4.usersservice.config.OpenApiConfig;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.OrganizationResourceGuard;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Exposes the audit log to administrators.
 */
@Tag(name = "Audit",
     description = "Read-only history of the changes made to audited records, for ADMIN.")
@SecurityRequirement(name = OpenApiConfig.COOKIE_SCHEME)
@RestController
@RequestMapping("${app.api.private-path}/admin/audit")
@SuppressWarnings("PMD.CommentSize")
public class AuditController {

    /** Default number of entries per page. */
    private static final int DEFAULT_PAGE_SIZE = 20;

    /** Searches the audit history tables. */
    private final AuditQueryService audit;

    /** Resolves the actor's organization and validates support reads. */
    private final OrganizationResourceGuard organizationGuard;

    /**
     * Creates the controller with its audit query service.
     *
     * @param auditQueryService audit search service
     * @param resourceOrganizationGuard resolves the actor's organization
     */
    public AuditController(AuditQueryService auditQueryService,
                           OrganizationResourceGuard resourceOrganizationGuard) {
        this.audit = auditQueryService;
        this.organizationGuard = resourceOrganizationGuard;
    }

    /**
     * Lists the audit log, newest entries first unless {@code sort} asks otherwise.
     * Subclasses overriding this endpoint must preserve its role authorization.
     *
     * @param principal authenticated administrator
     * @param entity only entries of these kinds of entity; repeat the parameter or comma-separate it
     * @param queryParameters query parameters; entity_id takes precedence over the entityId alias,
     *                        and sort carries the column and direction to order by
     * @param actor only entries produced by this user
     * @param from only entries at or after this instant (ISO-8601)
     * @param to only entries before this instant (ISO-8601)
     * @param pageable zero-based page and size, at most {@value AuditQueryService#MAX_PAGE_SIZE}
     * @return the requested page of the log
     */
    @Operation(summary = "Lists the audit log (ADMIN)",
               parameters = {
                       @Parameter(name = "entity_id", in = ParameterIn.QUERY,
                               description = "Audited row id. The legacy entityId alias is also accepted; "
                                       + "entity_id takes precedence when both are supplied.",
                               schema = @Schema(type = "string", format = "uuid")),
                       @Parameter(name = "entityId", in = ParameterIn.QUERY, deprecated = true,
                               description = "Legacy alias for entity_id; entity_id takes precedence.",
                               schema = @Schema(type = "string", format = "uuid")),
                       @Parameter(name = "sort", in = ParameterIn.QUERY, example = "actor,asc",
                               description = "Order of the log, `<field>,<asc|desc>`; the direction "
                                       + "defaults to `asc`. Fields: `changed_at`, `actor`, `action`, "
                                       + "`entity`, `subject`. Omit it for `changed_at,desc`. An unknown field or "
                                       + "direction is a 400.",
                               schema = @Schema(type = "string"))
               },
               description = """
                        Every entry is a state of an audited record, together with who wrote that
                        state and when. Newest first. The older entries of a record are the states
                        it had right before each of its updates; its newest entry (`current` is
                        true, `version` is null) is the state it has now. `changed_fields` names
                        the snapshot columns whose value differs from the previous state of the
                        same record, and is null for the first state of a record.

                        All filters are optional and combine with AND. `entity` may be repeated
                        (`entity=USER&entity=SERVICE_CLIENT`) or comma-separated; an entry matches
                        if it is of any of the given kinds. `entity_id` is the id of the
                        audited row: for `USER` entries it is the affected user. The legacy `entityId`
                        alias is accepted; `entity_id` takes precedence if both are supplied. `actor`
                        is the user who produced the entry's state. `from` is inclusive and `to` is
                        exclusive.

                        `sort` is `<field>,<asc|desc>` and orders every matching entry before the
                        page is cut. Fields: `changed_at`, `actor` (the names of the person, else
                        the service name), `action` (the name in the `action` field), `entity`
                        (the kind) and `subject` (the record by its readable field: names or
                        email of an account, email of an invitation, a whitelist entry or a
                        request, client id, Git user name). Entries without a value go last;
                        equal values keep the newest first. Without `sort` the log is
                        `changed_at,desc`.

                        `action` names what the entry did, read from `changed_fields`:
                        `CREATED` (first state), `REMOVED` / `RESTORED` (`deleted_at` set or
                        cleared), `ROLE_CHANGED` (role of an account), `STATUS_CHANGED` (state
                        of an account, an invitation or a request), `UNCHANGED` (no shown
                        column changed) and `UPDATED` (anything else).""")
    @ApiResponse(responseCode = "200", description = """
            Page with `items`, `page`, `size` and `total`. Each item contains `entity_type`,
            `entity_id`, `version`, `changed_at`, `actor_user`, `actor_service`, `trace_id`,
            `snapshot`, `current`, `changed_fields` and `action`.""")
    @ApiResponse(responseCode = "400",
                 description = "`type`: `validation`. Bad paging, date range or `sort`.")
    @ApiResponse(responseCode = "403", description = "`type`: `access-denied`. The caller is not ADMIN.")
    @GetMapping
    @RequirePermission(value = "users.audit.read", legacyRoles = {"ADMIN"})
    public AuditPageResponse list(
            @AuthenticationPrincipal GatewayPrincipal principal,
            @Parameter(description = "Kinds of entity to include. Repeat the parameter "
                    + "(entity=USER&entity=SERVICE_CLIENT) or comma-separate the values "
                    + "(entity=USER,SERVICE_CLIENT); an entry matches any of them. "
                    + "Omit it for every kind.")
            @RequestParam(required = false) List<AuditEntityType> entity,
            @Parameter(hidden = true) @RequestParam MultiValueMap<String, String> queryParameters,
            @RequestParam(required = false) UUID actor,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @PageableDefault(size = DEFAULT_PAGE_SIZE) Pageable pageable) {
        boolean hasSnakeCaseEntityId = queryParameters.containsKey("entity_id");
        String parameterName = hasSnakeCaseEntityId ? "entity_id" : "entityId";
        String rawEntityId = queryParameters.getFirst(parameterName);
        UUID effectiveEntityId = parseEntityId(rawEntityId, parameterName);
        validateRawPageSize(queryParameters.getFirst("size"));
        // Read raw, like entity_id: a repeated sort is rejected instead of keeping the first one.
        List<String> rawSort = queryParameters.get("sort");
        AuditSort order = AuditSort.parse(rawSort == null ? null : String.join(",", rawSort));
        UUID organizationId = organizationGuard.requireReadableOrganization(principal);
        return audit.search(new AuditFilter(entityTypes(entity), effectiveEntityId, actor, from, to),
                order, pageable.getPageNumber(), pageable.getPageSize(), organizationId);
    }

    private void validateRawPageSize(String rawSize) {
        if (rawSize == null) {
            return;
        }
        try {
            int size = Integer.parseInt(rawSize);
            if (size < 1 || size > AuditQueryService.MAX_PAGE_SIZE) {
                throw ApiException.validation("size must be between 1 and " + AuditQueryService.MAX_PAGE_SIZE);
            }
        } catch (NumberFormatException failure) {
            ApiException invalid = ApiException.validation("size must be an integer");
            invalid.initCause(failure);
            throw invalid;
        }
    }

    private static Set<AuditEntityType> entityTypes(List<AuditEntityType> requested) {
        if (requested == null) {
            return Set.of();
        }
        if (requested.contains(null)) {
            throw ApiException.invalidValue("Parameter 'entity' contains an empty value.", "entity",
                    List.of(AuditEntityType.values()));
        }
        return new HashSet<>(requested);
    }

    @SuppressWarnings("PMD.PreserveStackTrace")
    private UUID parseEntityId(String rawEntityId, String parameterName) {
        if (rawEntityId == null || rawEntityId.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(rawEntityId);
        } catch (IllegalArgumentException ex) {
            throw ApiException.invalidFormat(
                    "Parameter '" + parameterName + "' does not have the expected format.", parameterName);
        }
    }
}
