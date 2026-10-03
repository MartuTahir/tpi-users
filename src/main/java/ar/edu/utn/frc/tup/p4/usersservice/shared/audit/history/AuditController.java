package ar.edu.utn.frc.tup.p4.usersservice.shared.audit.history;

import ar.edu.utn.frc.tup.p4.usersservice.config.OpenApiConfig;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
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
    private static final String DEFAULT_PAGE_SIZE = "20";

    /** Searches the audit history tables. */
    private final AuditQueryService audit;

    /**
     * Creates the controller with its audit query service.
     *
     * @param auditQueryService audit search service
     */
    public AuditController(AuditQueryService auditQueryService) {
        this.audit = auditQueryService;
    }

    /**
     * Lists the audit log, newest entries first.
     * Subclasses overriding this endpoint must preserve its role authorization.
     *
     * @param entity only entries of this kind of entity
     * @param entityId only entries about this audited row, e.g. the affected user
     * @param actor only entries produced by this user
     * @param from only entries at or after this instant (ISO-8601)
     * @param to only entries before this instant (ISO-8601)
     * @param page zero-based page index
     * @param size page size, at most {@value AuditQueryService#MAX_PAGE_SIZE}
     * @return the requested page of the log
     */
    @Operation(summary = "Lists the audit log (ADMIN)",
               description = """
                        Every entry is the state an audited record had right before one of its
                        updates, together with who wrote that state and when. Newest first.

                        All filters are optional and combine with AND. `entityId` is the id of the
                        audited row: for `USER` entries it is the affected user. `actor` is the user
                        who produced the entry's state. `from` is inclusive and `to` is exclusive.""")
    @ApiResponse(responseCode = "200", description = """
            Page with `items`, `page`, `size` and `total`. Each item contains `entity_type`,
            `entity_id`, `version`, `changed_at`, `actor_user`, `actor_service`, `trace_id` and
            `snapshot`.""")
    @ApiResponse(responseCode = "400", description = "`type`: `validation`. Bad paging or date range.")
    @ApiResponse(responseCode = "403", description = "`type`: `access-denied`. The caller is not ADMIN.")
    @GetMapping
    @PreAuthorize("hasRole('ADMIN')")
    public AuditPageResponse list(
            @RequestParam(required = false) AuditEntityType entity,
            @RequestParam(required = false) UUID entityId,
            @RequestParam(required = false) UUID actor,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = DEFAULT_PAGE_SIZE) int size) {
        return audit.search(new AuditFilter(entity, entityId, actor, from, to), page, size);
    }
}
