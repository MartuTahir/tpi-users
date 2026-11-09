package ar.edu.utn.frc.tup.p4.usersservice.privacy.dto;

import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos.ConfirmationBody;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/** Request bodies and responses of the operations over a request: inventory, executions, services. */
@SuppressWarnings({"PMD.CommentSize", "PMD.ExcessivePublicCount", "PMD.AvoidDuplicateLiterals",
        "PMD.MissingStaticMethodInNonInstantiatableClass"})
public final class OperationsDtos {

    private OperationsDtos() {
    }

    /**
     * One catalog entry a request reaches.
     *
     * @param dataKey          catalog key
     * @param service          who holds it
     * @param section          section of the catalog
     * @param category         A, B, C or D
     * @param action           what would be done (DELETE, DISSOCIATE, ANONYMIZE, BLOCK...)
     * @param termDays         term of the category
     * @param recipients       recipients of the data
     * @param integrated       whether the service answers on privacy.events
     * @param blockedByHold    whether an active hold would stop the action
     */
    public record InventoryEntry(
            @JsonProperty("data_key") String dataKey,
            String service,
            String section,
            String category,
            String action,
            @JsonProperty("term_days") int termDays,
            String recipients,
            boolean integrated,
            @JsonProperty("blocked_by_hold") boolean blockedByHold) { }

    /**
     * A hold that touches the person.
     *
     * @param id         hold id
     * @param status     PLACING or ACTIVE
     * @param reasonCode why it was placed
     */
    public record HoldSummary(String id, String status, @JsonProperty("reason_code") String reasonCode) { }

    /**
     * What the advisor proposes.
     *
     * @param decision APPROVE, APPROVE_PARTIAL or REJECT
     * @param norm     legal basis when it is not a plain approval, or null
     * @param reasons  codes that explain the proposal
     */
    public record Proposal(String decision, String norm, List<String> reasons) { }

    /**
     * Inventory of a request.
     *
     * @param requestId the request
     * @param entries   catalog entries it reaches, per service
     * @param holds     holds that block it
     * @param proposal  proposed decision
     */
    public record InventoryResponse(
            @JsonProperty("request_id") String requestId,
            List<InventoryEntry> entries,
            List<HoldSummary> holds,
            Proposal proposal) { }

    /**
     * One line of the dry run.
     *
     * @param service  who would act
     * @param category category of the data, or null
     * @param target   table or area
     * @param rows     rows affected, or null when the service does not report a preview
     * @param status   COUNTED or PENDING_INTEGRATION
     */
    public record PreviewLine(String service, String category, String target, Integer rows, String status) { }

    /**
     * Dry run of an execution; nothing is changed.
     *
     * @param requestId the request
     * @param lines     counts per service and category
     */
    public record PreviewResponse(@JsonProperty("request_id") String requestId, List<PreviewLine> lines) { }

    /**
     * What a service answered.
     *
     * @param id          response id, to justify it
     * @param service     who answered or was waited for
     * @param phase       EXECUTION, EXPIRY or ACK
     * @param status      answer status (TIMED_OUT when it never came)
     * @param results     counts the service reported, or null
     * @param receivedAt  when it arrived
     * @param justified   whether an administrator justified it
     */
    public record ExecutionResponseView(
            String id,
            String service,
            String phase,
            String status,
            String results,
            @JsonProperty("received_at") Instant receivedAt,
            boolean justified) { }

    /**
     * One execution of a request.
     *
     * @param id                 execution id
     * @param type               ERASURE, ACCESS, RECTIFICATION...
     * @param status             OPEN, ATTENTION, BLOCKED_BY_HOLD, COMPLETED, SUPERSEDED
     * @param supersedesId       the execution it re-issues, or null
     * @param expectedServices   services waited for
     * @param pendingIntegration services not integrated yet
     * @param resendCount        times the order was sent again
     * @param lastSentAt         when it was last sent, or null
     * @param openedAt           when it opened
     * @param responses          answers so far
     */
    public record ExecutionView(
            String id,
            String type,
            String status,
            @JsonProperty("supersedes_id") String supersedesId,
            @JsonProperty("expected_services") List<String> expectedServices,
            @JsonProperty("pending_integration") List<String> pendingIntegration,
            @JsonProperty("resend_count") int resendCount,
            @JsonProperty("last_sent_at") Instant lastSentAt,
            @JsonProperty("opened_at") Instant openedAt,
            List<ExecutionResponseView> responses) { }

    /**
     * Justifies an answer that is not EXECUTED.
     *
     * @param code         why it is accepted (NOT_APPLICABLE_CONFIRMED, MANUAL_ACTION, LEGAL_BASIS...)
     * @param note         free text, kept encrypted
     * @param confirmation password and second factor
     */
    public record JustificationBody(
            @NotBlank @Size(max = PrivacyDtos.CODE_LENGTH) String code,
            @Size(max = PrivacyDtos.LONG_TEXT) String note,
            @NotNull @Valid ConfirmationBody confirmation) { }

    /**
     * Registers a step an administrator carried out.
     *
     * @param note         free text, kept encrypted, or null
     * @param confirmation password and second factor
     */
    public record StepBody(
            @Size(max = PrivacyDtos.LONG_TEXT) String note,
            @NotNull @Valid ConfirmationBody confirmation) { }

    /**
     * An expected service.
     *
     * @param service              service name
     * @param status               ENABLED, PENDING_INTEGRATION or DISABLED
     * @param flows                flows it takes part in
     * @param responseTimeoutHours hours before the order is sent again
     * @param updatedAt            last change
     */
    public record ServiceView(
            String service,
            String status,
            List<String> flows,
            @JsonProperty("response_timeout_hours") int responseTimeoutHours,
            @JsonProperty("updated_at") Instant updatedAt) { }

    /**
     * Changes an expected service.
     *
     * @param status               ENABLED, PENDING_INTEGRATION or DISABLED
     * @param flows                flows it takes part in
     * @param responseTimeoutHours hours before the order is sent again
     * @param confirmation         password and second factor
     */
    public record ServiceBody(
            @NotBlank String status,
            List<String> flows,
            @JsonProperty("response_timeout_hours") @jakarta.validation.constraints.Min(1)
            @jakarta.validation.constraints.Max(PrivacyDtos.MAX_TIMEOUT_HOURS) Integer responseTimeoutHours,
            @NotNull @Valid ConfirmationBody confirmation) { }

    /**
     * A restore from backup.
     *
     * @param id         restore id
     * @param status     RUNNING, COMPLETED or FAILED
     * @param startedBy  who started it
     * @param startedAt  when it started
     * @param finishedAt when it ended, or null
     * @param reapplied  people erased again, or null
     */
    public record RestoreView(
            String id,
            String status,
            @JsonProperty("started_by") String startedBy,
            @JsonProperty("started_at") Instant startedAt,
            @JsonProperty("finished_at") Instant finishedAt,
            Integer reapplied) { }

    /**
     * A version of a retention template.
     *
     * @param version     version number
     * @param status      DRAFT, PENDING_APPROVAL, PUBLISHED or ARCHIVED
     * @param createdBy   who drafted it
     * @param publishedAt when it was published, or null
     */
    public record TemplateVersionView(
            int version,
            String status,
            @JsonProperty("created_by") String createdBy,
            @JsonProperty("published_at") Instant publishedAt) { }

    /**
     * Differences between two versions of a template.
     *
     * @param from    first version
     * @param to      second version
     * @param changes terms that differ, by data key: {from, to} in days (null when absent)
     */
    public record TemplateDiff(int from, int to, Map<String, Map<String, Integer>> changes) { }
}
