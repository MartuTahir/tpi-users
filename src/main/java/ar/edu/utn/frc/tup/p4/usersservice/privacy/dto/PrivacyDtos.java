package ar.edu.utn.frc.tup.p4.usersservice.privacy.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * Request and response bodies of the privacy API. Wire names are snake_case;
 * no body ever carries a name, e-mail or student number except the identity
 * block that a privacy elevation unlocks.
 */
// One documented record per body exceeds the CommentSize and GodClass limits.
@SuppressWarnings({"PMD.CommentSize", "PMD.GodClass", "PMD.ExcessivePublicCount",
        "PMD.AvoidDuplicateLiterals"})
public final class PrivacyDtos {

    /** Wire name of the data keys a request is limited to. */
    public static final String SCOPE_DATA_KEYS = "scope_data_keys";

    /** Longest free text (reasons, justifications, messages). */
    public static final int LONG_TEXT = 2000;

    /** Maximum length of a reason or function code. */
    public static final int CODE_LENGTH = 40;

    /** Maximum length of a data key or field name. */
    public static final int KEY_LENGTH = 80;

    /** Maximum length of a corrected value. */
    public static final int VALUE_LENGTH = 500;

    /** Maximum length of an evidence reference. */
    public static final int REF_LENGTH = 255;

    /** Most evidence files one request may carry. */
    public static final int MAX_EVIDENCE = 10;

    /** Longest response timeout of a service, in hours (30 days). */
    public static final int MAX_TIMEOUT_HOURS = 720;

    /** Most people in one erasure batch. */
    public static final int BATCH_MAX = 500;

    /** Fewest days without signing in that count as inactive. */
    public static final int MIN_INACTIVITY_DAYS = 30;

    /** Longest legal basis. */
    public static final int NORM = 500;

    /** Longest short description. */
    public static final int SHORT_TEXT = 120;

    /** Longest legal name. */
    public static final int LEGAL_NAME = 200;

    /** Longest address. */
    public static final int ADDRESS = 300;

    /** Longest contact. */
    public static final int CONTACT = 255;

    /** Longest AAIP registration. */
    public static final int AAIP = 80;

    private PrivacyDtos() {
    }

    /**
     * Fresh password and second-factor code, plus the typed scope when the action is irreversible.
     *
     * @param password      the current password
     * @param twoFactorCode a fresh second-factor code
     * @param typedScope    the typed request number or name, when asked
     */
    public record ConfirmationBody(
            @NotBlank String password,
            @NotBlank @JsonProperty("two_factor_code") String twoFactorCode,
            @JsonProperty("typed_scope") String typedScope) { }

    /**
     * A person files a data-rights request for themselves.
     *
     * @param type            ACCESS, RECTIFICATION, UPDATE, ERASURE, OBJECTION, OBJECTION_LIFT or RESTRICTION
     * @param requesterType   SELF (default), LEGAL_REPRESENTATIVE, ATTORNEY or HEIR
     * @param scopeDataKeys   data keys the request is limited to (not for ACCESS)
     * @param reason          why (required for erasure and objection)
     * @param responseChannel SCREEN (default), EMAIL or OFFICIAL_CHANNEL
     * @param items           values to correct (required for RECTIFICATION and UPDATE)
     * @param evidenceIds     files uploaded before (POST /me/data-requests/evidence) to attach to the request
     * @param confirmation    password and second factor
     */
    public record CreateRequestBody(
            @NotBlank String type,
            @JsonProperty("requester_type") String requesterType,
            @JsonProperty(SCOPE_DATA_KEYS) List<String> scopeDataKeys,
            @Size(max = LONG_TEXT) String reason,
            @JsonProperty("response_channel") String responseChannel,
            List<@Valid RectificationItemBody> items,
            @JsonProperty("evidence_ids") @Size(max = MAX_EVIDENCE) List<java.util.UUID> evidenceIds,
            @NotNull @Valid ConfirmationBody confirmation) { }

    /**
     * One value a person asks to correct. The new value is kept encrypted and
     * never travels in an event: the services fetch it by request id.
     *
     * @param dataKey     catalog key of the data (for example users.identity)
     * @param fieldName   the field inside it
     * @param newValue    the value the person says is right
     * @param evidenceRef reference to the supporting evidence, or null
     */
    public record RectificationItemBody(
            @JsonProperty("data_key") @NotBlank @Size(max = KEY_LENGTH)
            @jakarta.validation.constraints.Pattern(regexp = "[a-z0-9_]+(\\.[a-z0-9_]+)+") String dataKey,
            @JsonProperty("field_name") @NotBlank @Size(max = KEY_LENGTH) String fieldName,
            @JsonProperty("new_value") @NotBlank @Size(max = VALUE_LENGTH) String newValue,
            @JsonProperty("evidence_ref") @Size(max = REF_LENGTH) String evidenceRef) { }

    /**
     * Staff log a request received in writing.
     *
     * @param userId           the person the request is about, in the caller's organization
     * @param type             right exercised
     * @param requesterType    SELF, LEGAL_REPRESENTATIVE, ATTORNEY or HEIR
     * @param declaredReceivedAt when it was received (the deadline starts here)
     * @param scopeDataKeys    data keys the request is limited to
     * @param reason           why
     * @param responseChannel  SCREEN, EMAIL or OFFICIAL_CHANNEL
     * @param contact          contact left by the requester (kept encrypted)
     * @param evidenceIds      files uploaded before (POST /staff/privacy/data-requests/evidence) to attach
     * @param confirmation     password and second factor of the staff member
     */
    public record IntakeBody(
            @NotNull @JsonProperty("user_id") java.util.UUID userId,
            @NotBlank String type,
            @JsonProperty("requester_type") String requesterType,
            @JsonProperty("declared_received_at") Instant declaredReceivedAt,
            @JsonProperty(SCOPE_DATA_KEYS) List<String> scopeDataKeys,
            @Size(max = LONG_TEXT) String reason,
            @JsonProperty("response_channel") String responseChannel,
            @Size(max = NORM) String contact,
            @JsonProperty("evidence_ids") @Size(max = MAX_EVIDENCE) List<java.util.UUID> evidenceIds,
            @NotNull @Valid ConfirmationBody confirmation) { }

    /**
     * One step of the timeline. Roles, never admin names.
     *
     * @param event      what happened
     * @param fromStatus previous state, or null
     * @param toStatus   new state, or null
     * @param actorRole  REQUESTER, RESOLVER or SYSTEM
     * @param at         when
     */
    public record TimelineEntry(
            String event,
            @JsonProperty("from_status") String fromStatus,
            @JsonProperty("to_status") String toStatus,
            @JsonProperty("actor_role") String actorRole,
            Instant at) { }

    /**
     * A request as the person (or an admin) sees it.
     *
     * @param id               request id
     * @param number           DR-YYYY-NNNNNN
     * @param type             right exercised
     * @param status           lifecycle state
     * @param requesterType    on whose behalf
     * @param channel          PROFILE, STAFF_WRITTEN or CONTACT_CHANNEL
     * @param responseChannel  SCREEN, EMAIL or OFFICIAL_CHANNEL
     * @param resolutionTier   ORGANIZATION, PLATFORM or PLATFORM_PEER
     * @param locale           es, en or pt
     * @param declaredReceivedAt when it was received
     * @param dueAt            legal deadline
     * @param warningAt        reminder date
     * @param overdue          deadline passed (the request stays open)
     * @param decision         resolver decision, or null
     * @param decisionNorm     legal basis of a rejection or partial approval
     * @param scopeDataKeys    data keys the request is limited to
     * @param createdAt        creation instant
     * @param timeline         what happened, when and with which role
     * @param isOwn            whether the request is about the caller (the UI disables self-resolution)
     */
    public record DataRequestResponse(
            String id,
            String number,
            String type,
            String status,
            @JsonProperty("requester_type") String requesterType,
            String channel,
            @JsonProperty("response_channel") String responseChannel,
            @JsonProperty("resolution_tier") String resolutionTier,
            String locale,
            @JsonProperty("declared_received_at") Instant declaredReceivedAt,
            @JsonProperty("due_at") Instant dueAt,
            @JsonProperty("warning_at") Instant warningAt,
            boolean overdue,
            String decision,
            @JsonProperty("decision_norm") String decisionNorm,
            @JsonProperty(SCOPE_DATA_KEYS) String scopeDataKeys,
            @JsonProperty("created_at") Instant createdAt,
            List<TimelineEntry> timeline,
            @JsonProperty("is_own") boolean isOwn) {

        /**
         * @param own whether the request is about the caller
         * @return the same row with that flag
         */
        public DataRequestResponse withOwn(boolean own) {
            return new DataRequestResponse(id, number, type, status, requesterType, channel, responseChannel,
                    resolutionTier, locale, declaredReceivedAt, dueAt, warningAt, overdue, decision, decisionNorm,
                    scopeDataKeys, createdAt, timeline, own);
        }
    }

    /**
     * The identity block of a request, only with an active privacy elevation.
     *
     * @param userId     the person
     * @param firstNames given names
     * @param lastNames  family names
     * @param email      primary e-mail
     * @param legajo     student number, or null
     */
    public record IdentityBlock(
            @JsonProperty("user_id") String userId,
            @JsonProperty("first_names") String firstNames,
            @JsonProperty("last_names") String lastNames,
            String email,
            String legajo) { }

    /**
     * Reveals a sealed identity.
     *
     * @param cause        why the identity is needed (required, kept encrypted)
     * @param confirmation password, second factor and the typed user id
     */
    public record RevealBody(
            @NotBlank @Size(max = LONG_TEXT) String cause,
            @NotNull @Valid ConfirmationBody confirmation) { }

    /**
     * A revealed identity.
     *
     * @param identity    the identity of the anonymized account
     * @param retainUntil end of the term after which the identity is gone
     */
    public record RevealedIdentityResponse(
            IdentityBlock identity,
            @JsonProperty("retain_until") Instant retainUntil) { }

    /**
     * A request in the admin view.
     *
     * @param request        the request and its timeline
     * @param identity       identity, or null without an elevation
     * @param canAct         whether the caller may resolve it
     * @param elevated       whether a privacy elevation is active
     */
    public record AdminRequestResponse(
            DataRequestResponse request,
            IdentityBlock identity,
            @JsonProperty("can_act") boolean canAct,
            boolean elevated) { }

    /**
     * The counters of an inbox.
     *
     * @param byStatus request counts by state
     * @param overdue  how many are past their deadline
     */
    public record SummaryResponse(
            @JsonProperty("by_status") java.util.Map<String, Long> byStatus,
            long overdue) { }

    /**
     * A resolver decision.
     *
     * @param decision      APPROVE, APPROVE_PARTIAL or REJECT
     * @param norm          legal basis (required to reject or approve partially)
     * @param justification reason, kept encrypted
     * @param scopeDataKeys data keys a partial approval covers
     * @param confirmation  password and second factor
     */
    public record DecisionBody(
            @NotBlank String decision,
            @Size(max = NORM) String norm,
            @Size(max = LONG_TEXT) String justification,
            @JsonProperty(SCOPE_DATA_KEYS) List<String> scopeDataKeys,
            @NotNull @Valid ConfirmationBody confirmation) { }

    /**
     * An action that only needs the confirmation, with an optional text.
     *
     * @param message      justification or message, kept encrypted
     * @param confirmation password and second factor
     */
    public record ActionBody(
            @Size(max = LONG_TEXT) String message,
            @NotNull @Valid ConfirmationBody confirmation) { }

    /**
     * Opens a privacy elevation.
     *
     * @param confirmation password and second factor
     */
    public record ElevationBody(@NotNull @Valid ConfirmationBody confirmation) { }

    /**
     * When the elevation ends.
     *
     * @param expiresAt the instant the elevation expires
     */
    public record ElevationResponse(@JsonProperty("expires_at") Instant expiresAt) { }

    /**
     * A task of "My pending items".
     *
     * @param id          task id
     * @param taskType    kind of task
     * @param referenceId what it is about
     * @param status      OPEN, COMPLETED or CANCELLED
     * @param urgent      the deadline passed
     * @param dueAt       deadline
     * @param createdAt   when issued
     */
    public record TaskResponse(
            String id,
            @JsonProperty("task_type") String taskType,
            @JsonProperty("reference_id") String referenceId,
            String status,
            boolean urgent,
            @JsonProperty("due_at") Instant dueAt,
            @JsonProperty("created_at") Instant createdAt) { }

    /**
     * The tasks of the caller.
     *
     * @param openCount how many are open
     * @param tasks     the tasks
     */
    public record TasksResponse(@JsonProperty("open_count") long openCount, List<TaskResponse> tasks) { }

    /**
     * One term of a retention template.
     *
     * @param dataKey      catalog key
     * @param termDays     days
     * @param triggerEvent what starts the term
     * @param action       what happens at the end
     * @param category     A, B, C or D (read only)
     */
    public record TermBody(
            @NotBlank @JsonProperty("data_key") String dataKey,
            @JsonProperty("term_days") int termDays,
            @JsonProperty("trigger_event") String triggerEvent,
            String action,
            String category) { }

    /**
     * The terms an organization (or the platform) applies.
     *
     * @param templateId  template id, or null for catalog defaults
     * @param version     version, or null for catalog defaults
     * @param status      DRAFT, PENDING_APPROVAL, PUBLISHED or DEFAULTS
     * @param needsSecondApproval a second org admin must approve before publishing
     * @param terms       the terms
     */
    public record TemplateResponse(
            @JsonProperty("template_id") String templateId,
            Integer version,
            String status,
            @JsonProperty("needs_second_approval") boolean needsSecondApproval,
            List<TermBody> terms) { }

    /**
     * Saves a draft of the terms.
     *
     * @param terms         the terms to change (the others keep their value)
     * @param justification why a C term goes below the recommended one (kept encrypted)
     * @param confirmation  password and second factor
     */
    public record TemplateDraftBody(
            @NotNull @Valid List<TermBody> terms,
            @Size(max = LONG_TEXT) String justification,
            @NotNull @Valid ConfirmationBody confirmation) { }

    /**
     * A non-business date.
     *
     * @param day         the date
     * @param description what it is
     */
    public record CalendarDay(@NotNull LocalDate day, @NotBlank @Size(max = SHORT_TEXT) String description) { }

    /**
     * Replaces the business calendar.
     *
     * @param days         the non-business dates
     * @param confirmation password and second factor
     */
    public record CalendarBody(@NotNull @Valid List<CalendarDay> days,
                               @NotNull @Valid ConfirmationBody confirmation) { }

    /**
     * The business calendar.
     *
     * @param days the non-business dates
     */
    public record CalendarResponse(List<CalendarDay> days) { }

    /**
     * The privacy profile of an organization or of the platform.
     *
     * @param role             CONTROLLER or PROCESSOR
     * @param legalName        legal name of the controller
     * @param address          address
     * @param dataContact      contact for data matters
     * @param aaipRegistration AAIP registration, or null (the legend then says it is pending)
     */
    public record ProfileResponse(
            String role,
            @JsonProperty("legal_name") String legalName,
            String address,
            @JsonProperty("data_contact") String dataContact,
            @JsonProperty("aaip_registration") String aaipRegistration) { }

    /**
     * Changes the privacy profile.
     *
     * @param role             CONTROLLER or PROCESSOR
     * @param legalName        legal name
     * @param address          address
     * @param dataContact      contact for data matters
     * @param aaipRegistration AAIP registration, or blank when pending
     * @param confirmation     password and second factor
     */
    public record ProfileBody(
            @NotBlank String role,
            @NotBlank @Size(max = LEGAL_NAME) @JsonProperty("legal_name") String legalName,
            @NotBlank @Size(max = ADDRESS) String address,
            @NotBlank @Size(max = CONTACT) @JsonProperty("data_contact") String dataContact,
            @Size(max = AAIP) @JsonProperty("aaip_registration") String aaipRegistration,
            @NotNull @Valid ConfirmationBody confirmation) { }

    /**
     * One entry of the audit.
     *
     * @param seq          position in the chain
     * @param action       action or read code
     * @param actorId      who acted
     * @param subjectUserId the person reached
     * @param scope        what it applied to
     * @param outcome      OK or DENIED
     * @param createdAt    when
     */
    public record AuditEntryResponse(
            long seq,
            String action,
            @JsonProperty("actor_id") String actorId,
            @JsonProperty("subject_user_id") String subjectUserId,
            String scope,
            String outcome,
            @JsonProperty("created_at") Instant createdAt) { }

    /**
     * Result of verifying the chains.
     *
     * @param chain        which chain
     * @param intact       whether every hash and link checked out
     * @param entries      entries examined
     * @param brokenAtSeq  first broken position, or null
     */
    public record VerifyResponse(
            String chain,
            boolean intact,
            long entries,
            @JsonProperty("broken_at_seq") Long brokenAtSeq) { }

    /**
     * What a person sees in "my data and privacy".
     *
     * @param profile          legend data: responsible, address, contact, AAIP
     * @param aaipStatus       REGISTERED or NOT_REGISTERED (the front writes the legend in the user language)
     * @param openRequests     how many requests are open
     * @param terms            retention terms the institution published
     */
    public record OverviewResponse(
            ProfileResponse profile,
            @JsonProperty("aaip_status") String aaipStatus,
            @JsonProperty("open_requests") int openRequests,
            List<TermBody> terms) { }

    /**
     * Platform floor of a category.
     *
     * @param category        A, B, C or D
     * @param minDays         the minimum term
     * @param recommendedDays the recommended term
     */
    public record FloorBody(
            @NotBlank String category,
            @JsonProperty("min_days") int minDays,
            @JsonProperty("recommended_days") int recommendedDays) { }

    /**
     * Replaces the platform floors.
     *
     * @param floors       the four floors
     * @param confirmation password and second factor
     */
    public record FloorsBody(@NotNull @Valid List<FloorBody> floors,
                             @NotNull @Valid ConfirmationBody confirmation) { }

    /**
     * The terms an institution publishes (public, no session needed).
     *
     * @param organizationSlug the institution
     * @param profile          who is responsible and how to reach them
     * @param aaipStatus       REGISTERED or NOT_REGISTERED (the front writes the legend in the user language)
     * @param terms            the terms in force
     */
    public record PublicTermsResponse(
            @JsonProperty("organization_slug") String organizationSlug,
            ProfileResponse profile,
            @JsonProperty("aaip_status") String aaipStatus,
            List<TermBody> terms) { }

    /**
     * Places a retention hold on a person.
     *
     * @param userId        the person
     * @param reasonCode    why (LEGAL_PROCEEDING, INVESTIGATION, AUDIT...)
     * @param justification free text, kept encrypted
     * @param confirmation  password and second factor
     */
    public record HoldBody(
            @JsonProperty("user_id") @NotNull java.util.UUID userId,
            @JsonProperty("reason_code") @NotBlank @Size(max = CODE_LENGTH) String reasonCode,
            @NotBlank @Size(max = LONG_TEXT) String justification,
            @NotNull @Valid ConfirmationBody confirmation) { }

    /**
     * A retention hold.
     *
     * @param id               hold id
     * @param userId           the person
     * @param reasonCode       why
     * @param status           PLACING, ACTIVE or RELEASED
     * @param expectedServices services that must acknowledge it
     * @param acknowledged     services that did
     * @param placedAt         when it was placed
     * @param activatedAt      when every service acknowledged, or null
     * @param releasedAt       when it was released, or null
     */
    public record HoldResponse(
            String id,
            @JsonProperty("user_id") String userId,
            @JsonProperty("reason_code") String reasonCode,
            String status,
            @JsonProperty("expected_services") List<String> expectedServices,
            List<String> acknowledged,
            @JsonProperty("placed_at") Instant placedAt,
            @JsonProperty("activated_at") Instant activatedAt,
            @JsonProperty("released_at") Instant releasedAt) { }

    /**
     * Turns an objection on or off.
     *
     * @param active       true to object, false to lift the objection
     * @param confirmation password and second factor
     */
    public record ObjectionBody(
            @NotNull Boolean active,
            @NotNull @Valid ConfirmationBody confirmation) { }

    /**
     * The state of an objection.
     *
     * @param functionCode the function
     * @param active       whether the person objects
     * @param updatedAt    last change, or null when never set
     */
    public record ObjectionResponse(
            @JsonProperty("function_code") String functionCode,
            boolean active,
            @JsonProperty("updated_at") Instant updatedAt) { }

    /**
     * Grants or revokes the transfer of data to external AI providers.
     *
     * @param granted      true to allow it
     * @param confirmation password and second factor
     */
    public record AiConsentBody(
            @NotNull Boolean granted,
            @NotNull @Valid ConfirmationBody confirmation) { }

    /**
     * The AI transfer consent. A person starts without having consented.
     *
     * @param granted   whether the transfer is allowed
     * @param updatedAt last change, or null when never set
     */
    public record AiConsentResponse(
            boolean granted,
            @JsonProperty("updated_at") Instant updatedAt) { }

    /**
     * Runs the retention sweep.
     *
     * @param dryRun       true (default) to count only
     * @param confirmation password and second factor (typed scope SWEEP for a real run)
     */
    public record SweepBody(
            @JsonProperty("dry_run") Boolean dryRun,
            @NotNull @Valid ConfirmationBody confirmation) { }

    /**
     * What the sweep removed, or would remove.
     *
     * @param dryRun whether nothing was touched
     * @param counts rows per table
     */
    public record SweepResponse(
            @JsonProperty("dry_run") boolean dryRun,
            java.util.Map<String, Integer> counts) { }

    /**
     * Re-applies the erasures remembered by the ledger after a restore.
     *
     * @param confirmation password, second factor and the typed word RESTORE
     */
    public record RestoreBody(@NotNull @Valid ConfirmationBody confirmation) { }

    /**
     * Result of a restore.
     *
     * @param reapplied people erased again
     */
    public record RestoreResponse(int reapplied) { }

    /**
     * Truncates the old entries of a privacy chain.
     *
     * @param table        AUDIT, ACCESS, REQUEST_LOG or LEDGER
     * @param scopeKey     organization id or PLATFORM
     * @param upToSeq      last sequence number to remove
     * @param confirmation password, second factor and the typed chain key
     */
    public record TruncateBody(
            @NotBlank String table,
            @JsonProperty("scope_key") @NotBlank String scopeKey,
            @JsonProperty("up_to_seq") @NotNull Long upToSeq,
            @NotNull @Valid ConfirmationBody confirmation) { }

    /**
     * Result of a truncation.
     *
     * @param removed entries removed
     */
    public record TruncateResponse(int removed) { }

    /**
     * Creates an erasure batch.
     *
     * @param kind         MANUAL (default) or INACTIVITY
     * @param userIds      the people
     * @param reason       why (kept encrypted)
     * @param confirmation password and second factor
     */
    public record BatchBody(
            String kind,
            @JsonProperty("user_ids") @NotNull @Size(min = 1, max = BATCH_MAX) List<java.util.UUID> userIds,
            @NotBlank @Size(max = LONG_TEXT) String reason,
            @NotNull @Valid ConfirmationBody confirmation) { }

    /**
     * A person of a batch.
     *
     * @param userId    the person
     * @param status    PENDING, ERASED or FAILED
     * @param requestId the erasure request opened for them, or null
     * @param detail    error code when it failed, or null
     * @param underHold whether a retention hold will block the erasure
     */
    public record BatchMemberResponse(
            @JsonProperty("user_id") String userId,
            String status,
            @JsonProperty("request_id") String requestId,
            String detail,
            @JsonProperty("under_hold") boolean underHold) { }

    /**
     * An erasure batch.
     *
     * @param id                 batch id
     * @param number             batch number (typed to execute it)
     * @param kind               MANUAL or INACTIVITY
     * @param status             PENDING_APPROVAL, QUARANTINE, EXECUTING, COMPLETED or CANCELLED
     * @param approvals          approvals so far
     * @param approvalsRequired  approvals needed
     * @param members            the people
     * @param quarantineUntil    when it can run, or null
     * @param executedAt         when it ran, or null
     */
    public record BatchResponse(
            String id,
            String number,
            String kind,
            String status,
            int approvals,
            @JsonProperty("approvals_required") int approvalsRequired,
            List<BatchMemberResponse> members,
            @JsonProperty("quarantine_until") Instant quarantineUntil,
            @JsonProperty("executed_at") Instant executedAt) { }

    /**
     * Opens warnings for inactive accounts.
     *
     * @param days         days without signing in
     * @param confirmation password and second factor
     */
    public record InactivityBody(
            @NotNull @jakarta.validation.constraints.Min(MIN_INACTIVITY_DAYS) Integer days,
            @NotNull @Valid ConfirmationBody confirmation) { }

    /**
     * An account that qualifies for an inactivity warning.
     *
     * @param userId    the account
     * @param lastLogin last sign-in, or null if it never signed in
     */
    public record InactiveAccountResponse(
            @JsonProperty("user_id") String userId,
            @JsonProperty("last_login") Instant lastLogin) { }

    /**
     * A retention hold requested by another service.
     *
     * @param id          request id
     * @param service     who asked
     * @param userId      the person
     * @param reasonCode  why
     * @param status      RECEIVED, ACCEPTED, REJECTED or EXPIRED
     * @param holdId      the hold it produced, or null
     * @param requestedAt when it arrived
     * @param expiresAt   when it expires if nobody decides
     */
    public record HoldRequestResponse(
            String id,
            String service,
            @JsonProperty("user_id") String userId,
            @JsonProperty("reason_code") String reasonCode,
            String status,
            @JsonProperty("hold_id") String holdId,
            @JsonProperty("requested_at") Instant requestedAt,
            @JsonProperty("expires_at") Instant expiresAt) { }

    /**
     * A person found by the staff who log a request received in writing: just enough to recognize them.
     *
     * @param userId        the account
     * @param displayName   first and last names
     * @param maskedEmail   the e-mail with only its first letter and domain visible
     * @param legajo        the student number, or null
     * @param role          the role of the account
     */
    public record PersonHit(
            @JsonProperty("user_id") String userId,
            @JsonProperty("display_name") String displayName,
            @JsonProperty("masked_email") String maskedEmail,
            String legajo,
            String role) { }
}
