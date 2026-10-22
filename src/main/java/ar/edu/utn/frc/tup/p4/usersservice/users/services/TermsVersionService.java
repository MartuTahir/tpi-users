package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.TermsVersion;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.TermsVersionSection;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.TermsVersionSummary;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.TermsAuditEvent;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.TermsAuditAction;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.TermsVersionStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.TermsVersionRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.TermsVersionSectionRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.TermsVersionSummaryRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Creates, edits, schedules, cancels and deletes {@link TermsVersion} drafts
 * (DEC-T01/T05/T08/T09/T14/T16). The activation job (B3) and the TERMS gate
 * (B4) read versions straight from {@link TermsVersionRepository}: this
 * service is only for the admin-authored lifecycle.
 */
@Service
// Clearing dangling pre-acceptances (DEC-T17) pushed the admin lifecycle
// orchestration this class already owned over PMD's class-complexity
// threshold. Splitting it into a new layer is outside this review-fix change.
@SuppressWarnings({"PMD.CommentSize", "PMD.GodClass"})
public class TermsVersionService {

    /** The only shape a code can have: vX.Y.Z, X and Y one digit, Z up to two (DEC-T18). */
    private static final Pattern VERSION_CODE = Pattern.compile("^v\\d\\.\\d\\.\\d{1,2}$");

    /** Persistence for the version rows themselves. */
    private final TermsVersionRepository versions;

    /** Persistence for the per-role, per-locale legal text. */
    private final TermsVersionSectionRepository sections;

    /** Persistence for the per-locale change summary. */
    private final TermsVersionSummaryRepository summaries;

    /** Reads the configured cooldown and fallback locale. */
    private final LegalSettingsService settings;

    /** Clears a dead pre-acceptance when its version is cancelled or deleted. */
    private final UserRepository users;

    /** Clock used for every "now" comparison, for testability. */
    private final Clock clock;

    /** Publishes the DEC-T15 "just scheduled" event. */
    private final TermsVersionEventPublisher events;

    /** The audit log admins read: what is done with versions. */
    private final TermsAuditRecorder audit;

    /** What people's own histories say when a launch they accepted early is cancelled. */
    private final TermsAcceptanceRecorder acceptanceLog;

    /**
     * @param versionRepository persistence for the version rows
     * @param sectionRepository persistence for the per-role, per-locale legal text
     * @param summaryRepository persistence for the per-locale change summary
     * @param legalSettingsService reads the configured cooldown and fallback locale
     * @param userRepository clears a dead pre-acceptance when its version is cancelled or deleted
     * @param systemClock clock used for every "now" comparison
     * @param eventPublisher publishes the DEC-T15 "just scheduled" event
     * @param auditRecorder the audit log admins read
     * @param acceptanceRecorder the people's own histories
     */
    public TermsVersionService(TermsVersionRepository versionRepository,
                               TermsVersionSectionRepository sectionRepository,
                               TermsVersionSummaryRepository summaryRepository,
                               LegalSettingsService legalSettingsService,
                               UserRepository userRepository,
                               Clock systemClock,
                               TermsVersionEventPublisher eventPublisher,
                               TermsAuditRecorder auditRecorder,
                               TermsAcceptanceRecorder acceptanceRecorder) {
        this.versions = versionRepository;
        this.sections = sectionRepository;
        this.summaries = summaryRepository;
        this.settings = legalSettingsService;
        this.users = userRepository;
        this.clock = systemClock;
        this.events = eventPublisher;
        this.audit = auditRecorder;
        this.acceptanceLog = acceptanceRecorder;
    }

    /**
     * Creates a new DRAFT with its content.
     *
     * @param versionCode the public identifier, or {@code null} to give it when scheduling;
     *        when present it must not already be live
     * @param sectionsByRoleAndLocale legal text, keyed by role then locale
     * @param summaryByLocale the change summary, keyed by locale
     * @return the id of the new draft
     * @throws ApiException 400 if {@code versionCode} is already live, or content is
     *         missing for the fallback locale (DEC-T16)
     */
    @Transactional
    public UUID createDraft(String versionCode, Map<Role, Map<String, String>> sectionsByRoleAndLocale,
                            Map<String, String> summaryByLocale) {
        if (versionCode != null && versions.findByVersionCodeAndDeletedAtIsNull(versionCode).isPresent()) {
            throw ApiException.validation("versionCode \"" + versionCode + "\" is already in use.");
        }
        validateContent(sectionsByRoleAndLocale, summaryByLocale);
        TermsVersion draft = TermsVersion.draft(versionCode);
        versions.saveAndFlush(draft);
        writeContent(draft.getId(), sectionsByRoleAndLocale, summaryByLocale);
        audit.byAdmin(TermsAuditAction.VERSION_DRAFT_CREATED, TermsAuditRecorder.subject(draft), null);
        return draft.getId();
    }

    /**
     * Replaces the content of an existing DRAFT wholesale.
     *
     * @param id the draft to edit
     * @param sectionsByRoleAndLocale legal text, keyed by role then locale
     * @param summaryByLocale the change summary, keyed by locale
     * @throws ApiException 404 if no live version matches, 409 if it is not a DRAFT,
     *         400 if content is missing for the fallback locale
     */
    @Transactional
    public void editDraft(UUID id, Map<Role, Map<String, String>> sectionsByRoleAndLocale,
                          Map<String, String> summaryByLocale) {
        TermsVersion draft = requireDraft(id);
        validateContent(sectionsByRoleAndLocale, summaryByLocale);
        // Saving what is already there is not an edit: the draft keeps its "last edited" moment.
        if (hasSameContent(draft.getId(), sectionsByRoleAndLocale, summaryByLocale)) {
            return;
        }
        sections.deleteByTermsVersionId(draft.getId());
        summaries.deleteByTermsVersionId(draft.getId());
        writeContent(draft.getId(), sectionsByRoleAndLocale, summaryByLocale);
        draft.markEdited(clock.instant());
        audit.byAdmin(TermsAuditAction.VERSION_DRAFT_EDITED, TermsAuditRecorder.subject(draft), null);
    }

    /**
     * Whether the stored content of a draft is what is about to be written, blanks aside (a blank
     * text is never stored, so it counts as absent).
     *
     * @param termsVersionId the draft being edited
     * @param newSections the legal text about to be written, keyed by role then locale
     * @param newSummaries the change summary about to be written, keyed by locale
     * @return {@code true} when writing it would change nothing
     */
    @SuppressWarnings("PMD.AvoidInstantiatingObjectsInLoops")
    private boolean hasSameContent(UUID termsVersionId, Map<Role, Map<String, String>> newSections,
                                   Map<String, String> newSummaries) {
        Map<Role, Map<String, String>> storedSections = new EnumMap<>(Role.class);
        for (TermsVersionSection section : sections.findByTermsVersionId(termsVersionId)) {
            storedSections.computeIfAbsent(section.getRole(), role -> new HashMap<>())
                    .put(section.getLocale(), section.getContent());
        }
        Map<String, String> storedSummaries = new HashMap<>();
        for (TermsVersionSummary summary : summaries.findByTermsVersionId(termsVersionId)) {
            storedSummaries.put(summary.getLocale(), summary.getSummary());
        }
        Map<Role, Map<String, String>> incomingSections = new EnumMap<>(Role.class);
        for (Map.Entry<Role, Map<String, String>> byRole : newSections.entrySet()) {
            Map<String, String> texts = withoutBlanks(byRole.getValue());
            if (!texts.isEmpty()) {
                incomingSections.put(byRole.getKey(), texts);
            }
        }
        return storedSections.equals(incomingSections) && storedSummaries.equals(withoutBlanks(newSummaries));
    }

    private static Map<String, String> withoutBlanks(Map<String, String> byLocale) {
        Map<String, String> texts = new HashMap<>();
        byLocale.forEach((locale, text) -> {
            if (!isBlank(text)) {
                texts.put(locale, text);
            }
        });
        return texts;
    }

    /**
     * DRAFT -> SCHEDULED. Locks the ACTIVE/SCHEDULED rows so the cooldown and
     * at-most-one-SCHEDULED invariants (scenarios 7a/7c) are checked atomically
     * against a concurrent admin.
     *
     * @param id the draft to schedule
     * @param effectiveFrom when the activation job should promote this version
     * @param enforcementDate when it starts blocking non-acceptors, or {@code null} to never block
     * @throws ApiException 400 if {@code effectiveFrom} is {@code null} or the dates are invalid,
     *         404 if no live version matches, 409 if another version is already SCHEDULED, the
     *         cooldown has not elapsed, or the code is regressive
     */
    @Transactional
    public void schedule(UUID id, Instant effectiveFrom, Instant enforcementDate) {
        schedule(id, null, effectiveFrom, enforcementDate);
    }

    /**
     * DRAFT -> SCHEDULED, giving the draft the code it goes out under (the admin picks it here, so
     * drafts never reserve numbers and the sequence cannot end up with gaps). The code must be
     * well formed, unused, higher than every version that actually went out and no more than one
     * major ahead of it.
     *
     * @param id the draft to schedule
     * @param requestedCode the code to give it, or {@code null} to keep the one it already has
     * @param effectiveFrom when the activation job should promote this version
     * @param enforcementDate when it starts blocking non-acceptors, or {@code null} to never block
     * @throws ApiException 400 if the code is missing, malformed, in use or skips a major, or the
     *         dates are invalid; 404 if no live version matches; 409 if another version is already
     *         SCHEDULED, the cooldown has not elapsed, or the code is not higher than the live one
     */
    // The entity's own IllegalState/IllegalArgumentException is a validation
    // signal, not a failure worth chaining as a cause on the ApiException.
    @SuppressWarnings("PMD.PreserveStackTrace")
    @Transactional
    public void schedule(UUID id, String requestedCode, Instant effectiveFrom, Instant enforcementDate) {
        if (effectiveFrom == null) {
            throw ApiException.validation("effectiveFrom is required");
        }

        List<TermsVersion> liveNow = versions.findByStatusInForUpdate(
                EnumSet.of(TermsVersionStatus.ACTIVE, TermsVersionStatus.SCHEDULED));

        // Resource existence (404) is checked before any business-state conflict
        // (409): otherwise an unknown id can surface as "already scheduled" or
        // "cooldown not elapsed" instead of "not found".
        TermsVersion draft = versions.findByIdForUpdate(id).orElseThrow(ApiException::termsVersionNotFound);

        boolean anotherAlreadyScheduled = liveNow.stream()
                .anyMatch(v -> v.getStatus() == TermsVersionStatus.SCHEDULED && !v.getId().equals(id));
        if (anotherAlreadyScheduled) {
            throw ApiException.termsVersionAlreadyScheduled();
        }

        Optional<TermsVersion> active = liveNow.stream()
                .filter(v -> v.getStatus() == TermsVersionStatus.ACTIVE)
                .findFirst();

        int minDays = settings.current().getMinDaysBetweenVersions();
        active.ifPresent(a -> {
            Instant nextAllowed = a.getEffectiveFrom().plus(Duration.ofDays(minDays));
            if (effectiveFrom.isBefore(nextAllowed)) {
                throw ApiException.termsCooldownNotElapsed(nextAllowed);
            }
        });

        // The code is decided now, against what actually went out: a *different* draft may have
        // been scheduled and activated meanwhile, so this is the real guarantee (the admin UI only
        // suggests the next one), since scheduling can also be called directly.
        String code = codeToScheduleUnder(draft, requestedCode);
        if (requestedCode == null || requestedCode.isBlank()) {
            // The draft's own code (set before this rule, or kept from a cancelled launch) only has
            // to be higher than the live version, as it always did.
            active.ifPresent(a -> {
                if (!SemanticVersion.isHigher(code, a.getVersionCode())) {
                    throw ApiException.termsVersionCodeRegressive(a.getVersionCode());
                }
            });
        } else {
            requireCodeAllowed(draft, code);
        }

        try {
            draft.assignVersionCode(code);
            draft.schedule(clock.instant(), effectiveFrom, enforcementDate);
        } catch (IllegalStateException notADraft) {
            throw ApiException.termsVersionNotDraft();
        } catch (IllegalArgumentException invalidDates) {
            throw ApiException.validation(invalidDates.getMessage());
        }

        // DEC-T24: a relaunch under the same code makes any unacknowledged "it was cancelled"
        // notice for it wrong, and the new advance notice replaces it.
        List<User> staleNotices = users.findByCancelledTermsNoticeVersionAndDeletedAtIsNull(draft.getVersionCode());
        staleNotices.forEach(u -> u.clearCancelledTermsNoticeIfMatches(draft.getVersionCode()));
        users.saveAll(staleNotices);
        // A relaunch under the same code is news again for whoever dismissed the earlier run:
        // cancelSchedule keeps the dismissal on purpose (it tells who to notify), so it is
        // forgotten here, once the version is scheduled again.
        List<User> dismissedEarlierRun = users.findByTermsLastSeenVersionAndDeletedAtIsNull(draft.getVersionCode());
        dismissedEarlierRun.forEach(u -> u.clearTermsNoticeSeenIfMatches(draft.getVersionCode()));
        users.saveAll(dismissedEarlierRun);
        events.publishScheduled(draft, effectiveFrom, enforcementDate);
        audit.byAdmin(TermsAuditAction.VERSION_SCHEDULED, TermsAuditRecorder.subject(draft),
                "effective_from=" + effectiveFrom + "; enforcement_date="
                        + (enforcementDate == null ? "none" : enforcementDate));
    }

    /**
     * SCHEDULED -> DRAFT. Also clears {@code preAcceptedTermsVersion} for every
     * account pointing at this version's code: once cancelled, it will never
     * go ACTIVE under this code, so the pre-acceptance would otherwise dangle
     * (never promoted, never cleaned) until an unrelated revoke touched it.
     *
     * @param id the scheduled version to cancel
     * @throws ApiException 404 if no live version matches, 409 if it is not SCHEDULED
     */
    @SuppressWarnings("PMD.PreserveStackTrace")
    @Transactional
    public void cancelSchedule(UUID id) {
        TermsVersion version = versions.findByIdForUpdate(id).orElseThrow(ApiException::termsVersionNotFound);
        // The draft gives its code back when the launch is cancelled, but the notices about that
        // launch are still told by it.
        String cancelledCode = version.getVersionCode();
        try {
            version.cancelSchedule(clock.instant());
        } catch (IllegalStateException notScheduled) {
            throw ApiException.termsVersionNotScheduled();
        }
        // DEC-T24: before the pre-acceptances are cleared - they are part of who was told.
        flagCancelledNotice(cancelledCode);
        clearDanglingPreAcceptances(cancelledCode);
        // DEC-T23: undoes the TERMS_VERSION_SCHEDULED notice that may already be out.
        events.publishScheduleCancelled(version, cancelledCode);
        audit.byAdmin(TermsAuditAction.VERSION_SCHEDULE_CANCELLED,
                new TermsAuditEvent.Subject(version.getId(), cancelledCode), null);
    }

    /**
     * Withdraws a DRAFT that never reached SCHEDULED (administrative hygiene).
     * Logical deletion only (DEC-T14); see {@link TermsVersion#deleteDraft(Instant)}.
     * Also clears {@code preAcceptedTermsVersion} for every account pointing
     * at this draft's code, same reason as {@link #cancelSchedule}: a draft
     * can only reach this state after being cancelled back from SCHEDULED, by
     * which point a stray pre-acceptance may already exist.
     *
     * @param id the draft to withdraw
     * @throws ApiException 404 if no live version matches, 409 if it is not a DRAFT
     */
    @SuppressWarnings("PMD.PreserveStackTrace")
    @Transactional
    public void deleteDraft(UUID id) {
        TermsVersion draft = versions.findByIdForUpdate(id).orElseThrow(ApiException::termsVersionNotFound);
        try {
            draft.deleteDraft(clock.instant());
        } catch (IllegalStateException notADraft) {
            throw ApiException.termsVersionNotDeletable();
        }
        clearDanglingPreAcceptances(draft.getVersionCode());
        audit.byAdmin(TermsAuditAction.VERSION_DRAFT_DELETED, TermsAuditRecorder.subject(draft), null);
    }

    /**
     * DEC-T24 - marks the cancellation as pending for the accounts that were
     * told about this launch: they dismissed its advance notice or pre-accepted
     * it. Per-entity, not a bulk {@code UPDATE}, so it is audited (DEC-T21).
     *
     * @param versionCode the version code of the launch that was just cancelled
     */
    private void flagCancelledNotice(String versionCode) {
        List<User> notified = users.findNotifiedOfScheduledTermsVersion(versionCode);
        notified.forEach(u -> u.flagCancelledTermsNotice(versionCode));
        users.saveAll(notified);
    }

    /**
     * @param draft the draft being scheduled
     * @param requested the code the admin typed, or {@code null}
     * @return the code it will go out under: the requested one, else the one it already has
     */
    private static String codeToScheduleUnder(TermsVersion draft, String requested) {
        if (draft.getStatus() != TermsVersionStatus.DRAFT) {
            throw ApiException.termsVersionNotDraft();
        }
        if (requested == null || requested.isBlank()) {
            // The code the draft already has was checked when it was set (or predates the rule).
            if (draft.getVersionCode() == null) {
                throw ApiException.validation("versionCode is required to schedule a draft that has none.");
            }
            return draft.getVersionCode();
        }
        String code = requested.trim();
        if (!VERSION_CODE.matcher(code).matches()) {
            throw ApiException.validation("versionCode must be in the vX.Y.Z format");
        }
        return code;
    }

    /**
     * @param draft the draft being scheduled
     * @param code the code it would go out under
     * @throws ApiException 400 if the code is in use by another version or skips a major; 409 if it
     *         is not higher than the highest version that went out
     */
    private void requireCodeAllowed(TermsVersion draft, String code) {
        versions.findByVersionCodeAndDeletedAtIsNull(code)
                .filter(other -> !other.getId().equals(draft.getId()))
                .ifPresent(other -> {
                    throw ApiException.validation("versionCode \"" + code + "\" is already in use.");
                });
        Optional<TermsVersion> highest = versions.findByStatusInAndDeletedAtIsNull(
                        EnumSet.of(TermsVersionStatus.ACTIVE, TermsVersionStatus.SCHEDULED,
                                TermsVersionStatus.RETIRED)).stream()
                .filter(other -> !other.getId().equals(draft.getId()))
                .filter(other -> SemanticVersion.parse(other.getVersionCode()).isPresent())
                .max(Comparator.comparing(other -> SemanticVersion.parse(other.getVersionCode()).orElseThrow()));
        Optional<SemanticVersion> parsed = SemanticVersion.parse(code);
        if (highest.isEmpty() || parsed.isEmpty()) {
            return;
        }
        SemanticVersion candidate = parsed.get();
        SemanticVersion top = SemanticVersion.parse(highest.get().getVersionCode()).orElseThrow();
        if (candidate.compareTo(top) <= 0) {
            throw ApiException.termsVersionCodeRegressive(highest.get().getVersionCode());
        }
        if (candidate.major() > top.major() + 1) {
            throw ApiException.validation("versionCode skips a major version: the next one available is v"
                    + (top.major() + 1) + ".x.x.");
        }
    }

    /**
     * Clears {@code preAcceptedTermsVersion} for every account still pointing
     * at a version code that can no longer be promoted (DEC-T17): cancelled
     * back to DRAFT, or withdrawn. A draft that never had a code has nothing to clear.
     *
     * @param versionCode the version code that stopped being SCHEDULED, or {@code null}
     */
    private void clearDanglingPreAcceptances(String versionCode) {
        if (versionCode == null) {
            return;
        }
        List<User> dangling = users.findByPreAcceptedTermsVersionAndDeletedAtIsNull(versionCode);
        dangling.forEach(User::withdrawPreAcceptance);
        users.saveAll(dangling);
        // Their history must say so: otherwise accepting the version again later reads as twice.
        acceptanceLog.voided(dangling, versionCode);
    }

    /**
     * @return the current ACTIVE version, if any (there is at most one)
     */
    @Transactional(readOnly = true)
    public Optional<TermsVersion> getActiveVersion() {
        return versions.findByStatusAndDeletedAtIsNull(TermsVersionStatus.ACTIVE);
    }

    /**
     * @return the current SCHEDULED version, if any (there is at most one)
     */
    @Transactional(readOnly = true)
    public Optional<TermsVersion> getScheduledVersion() {
        return versions.findByStatusAndDeletedAtIsNull(TermsVersionStatus.SCHEDULED);
    }

    /**
     * @param id the version id
     * @return the matching live version
     * @throws ApiException 404 if no live version matches
     */
    @Transactional(readOnly = true)
    public TermsVersion requireLive(UUID id) {
        return versions.findByIdAndDeletedAtIsNull(id).orElseThrow(ApiException::termsVersionNotFound);
    }

    /**
     * @param versionCode the public version identifier
     * @return the matching live version
     * @throws ApiException 404 if no live version matches
     */
    @Transactional(readOnly = true)
    public TermsVersion requireLiveByVersionCode(String versionCode) {
        return versions.findByVersionCodeAndDeletedAtIsNull(versionCode)
                .orElseThrow(ApiException::termsVersionNotFound);
    }

    /**
     * Same as {@link #requireLiveByVersionCode}, but only ACTIVE or SCHEDULED
     * counts as a match (DEC-T07/anti-enumeration, AGENTS.md #5): a DRAFT or
     * RETIRED code gets the exact same 404 as one that never existed, so a
     * caller can never probe which draft codes an admin is preparing.
     *
     * @param versionCode the public version identifier
     * @return the matching ACTIVE or SCHEDULED version
     * @throws ApiException 404 if no ACTIVE or SCHEDULED version matches
     */
    @Transactional(readOnly = true)
    public TermsVersion requirePublicByVersionCode(String versionCode) {
        TermsVersion version = requireLiveByVersionCode(versionCode);
        if (version.getStatus() != TermsVersionStatus.ACTIVE && version.getStatus() != TermsVersionStatus.SCHEDULED) {
            throw ApiException.termsVersionNotFound();
        }
        return version;
    }

    /**
     * Same as {@link #requireLiveByVersionCode}, but a DRAFT never counts as a
     * match (anti-enumeration, AGENTS.md #5): reading one specific version's
     * full content by code - {@code GET public/legal/terms/{version_code]},
     * no authentication required - must never expose a version an admin is
     * still preparing. Unlike {@link #requirePublicByVersionCode}, a RETIRED
     * version does match: its content stays public forever (DEC-T14).
     *
     * @param versionCode the public version identifier
     * @return the matching ACTIVE, SCHEDULED or RETIRED version
     * @throws ApiException 404 if no such version matches, or it is a DRAFT
     */
    @Transactional(readOnly = true)
    public TermsVersion requireReadableByVersionCode(String versionCode) {
        TermsVersion version = requireLiveByVersionCode(versionCode);
        if (version.getStatus() == TermsVersionStatus.DRAFT) {
            throw ApiException.termsVersionNotFound();
        }
        return version;
    }

    /**
     * DEC-T14 - the public, nothing-ever-deleted history, newest-retired first.
     *
     * @param pageable paging parameters
     * @return a page of RETIRED versions
     */
    @Transactional(readOnly = true)
    public Page<TermsVersion> retiredHistory(Pageable pageable) {
        return versions.findByStatusAndDeletedAtIsNullOrderByRetiredAtDesc(TermsVersionStatus.RETIRED, pageable);
    }

    /**
     * @return every live version, any status, newest first (ADMIN panel)
     */
    @Transactional(readOnly = true)
    public List<TermsVersion> listAll() {
        return versions.findByDeletedAtIsNullOrderByCreatedAtDesc();
    }

    /**
     * The raw, per-locale sections of a version (ADMIN only sees every locale at once).
     *
     * @param termsVersionId the version to read
     * @return every section row of that version
     */
    @Transactional(readOnly = true)
    public List<TermsVersionSection> rawSections(UUID termsVersionId) {
        return sections.findByTermsVersionId(termsVersionId);
    }

    /**
     * The raw, per-locale summaries of a version (ADMIN only sees every locale at once).
     *
     * @param termsVersionId the version to read
     * @return every summary row of that version
     */
    @Transactional(readOnly = true)
    public List<TermsVersionSummary> rawSummaries(UUID termsVersionId) {
        return summaries.findByTermsVersionId(termsVersionId);
    }

    /**
     * DEC-T16 - resolves every role's section in one locale, falling back to
     * the configured fallback locale when a role has no content in it.
     *
     * @param termsVersionId the version to read
     * @param locale the requested locale
     * @return the resolved content, keyed by role
     */
    @Transactional(readOnly = true)
    public Map<Role, String> resolveSections(UUID termsVersionId, String locale) {
        String fallback = settings.current().getFallbackLocale();
        List<TermsVersionSection> rows = sections.findByTermsVersionId(termsVersionId);
        Map<Role, String> resolved = new EnumMap<>(Role.class);
        for (Role role : Role.values()) {
            resolved.put(role, contentFor(rows, role, locale, fallback));
        }
        return resolved;
    }

    /**
     * DEC-T16 - resolves the change summary in one locale, falling back to
     * the configured fallback locale when it has no content in it.
     *
     * @param termsVersionId the version to read
     * @param locale the requested locale
     * @return the resolved summary
     */
    @Transactional(readOnly = true)
    public String resolveSummary(UUID termsVersionId, String locale) {
        String fallback = settings.current().getFallbackLocale();
        List<TermsVersionSummary> rows = summaries.findByTermsVersionId(termsVersionId);
        return rows.stream().filter(r -> r.getLocale().equals(locale)).map(TermsVersionSummary::getSummary)
                .findFirst()
                .or(() -> rows.stream().filter(r -> r.getLocale().equals(fallback))
                        .map(TermsVersionSummary::getSummary).findFirst())
                .orElse("");
    }

    private String contentFor(List<TermsVersionSection> rows, Role role, String locale, String fallback) {
        return rows.stream().filter(r -> r.getRole() == role && r.getLocale().equals(locale))
                .map(TermsVersionSection::getContent).findFirst()
                .or(() -> rows.stream().filter(r -> r.getRole() == role && r.getLocale().equals(fallback))
                        .map(TermsVersionSection::getContent).findFirst())
                .orElse("");
    }

    private TermsVersion requireDraft(UUID id) {
        TermsVersion version = versions.findByIdAndDeletedAtIsNull(id).orElseThrow(ApiException::termsVersionNotFound);
        if (version.getStatus() != TermsVersionStatus.DRAFT) {
            throw ApiException.termsVersionNotDraft();
        }
        return version;
    }

    /**
     * DEC-T16 - the fallback locale is mandatory for the 4 role sections and
     * the change summary; every other locale is optional.
     *
     * @param sectionsByRoleAndLocale legal text, keyed by role then locale
     * @param summaryByLocale the change summary, keyed by locale
     */
    private void validateContent(Map<Role, Map<String, String>> sectionsByRoleAndLocale,
                                 Map<String, String> summaryByLocale) {
        String fallback = settings.current().getFallbackLocale();
        for (Role role : Role.values()) {
            Map<String, String> byLocale = sectionsByRoleAndLocale == null
                    ? null : sectionsByRoleAndLocale.get(role);
            if (byLocale == null || isBlank(byLocale.get(fallback))) {
                throw ApiException.validation(
                        "Section content for role " + role + " must include the fallback locale (" + fallback + ").");
            }
        }
        if (summaryByLocale == null || isBlank(summaryByLocale.get(fallback))) {
            throw ApiException.validation(
                    "The change summary must include the fallback locale (" + fallback + ").");
        }
    }

    private void writeContent(UUID termsVersionId, Map<Role, Map<String, String>> sectionsByRoleAndLocale,
                              Map<String, String> summaryByLocale) {
        for (Map.Entry<Role, Map<String, String>> byRole : sectionsByRoleAndLocale.entrySet()) {
            for (Map.Entry<String, String> byLocale : byRole.getValue().entrySet()) {
                if (!isBlank(byLocale.getValue())) {
                    sections.save(TermsVersionSection.create(
                            termsVersionId, byRole.getKey(), byLocale.getKey(), byLocale.getValue()));
                }
            }
        }
        for (Map.Entry<String, String> byLocale : summaryByLocale.entrySet()) {
            if (!isBlank(byLocale.getValue())) {
                summaries.save(TermsVersionSummary.create(termsVersionId, byLocale.getKey(), byLocale.getValue()));
            }
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
