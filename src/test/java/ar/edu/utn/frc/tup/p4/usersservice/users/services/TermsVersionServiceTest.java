package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ErrorTypes;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.LegalSettings;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.TermsVersion;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.TermsVersionStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.TermsVersionRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.TermsVersionSectionRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.TermsVersionSummaryRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.TermsAuditEvent;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.TermsAuditAction;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** B2 - validations of version creation, scheduling, cancelling and deletion. */
class TermsVersionServiceTest {

    private static final Instant NOW = Instant.parse("2026-02-01T00:00:00Z");

    private final TermsVersionRepository versions = mock(TermsVersionRepository.class);
    private final TermsVersionSectionRepository sections = mock(TermsVersionSectionRepository.class);
    private final TermsVersionSummaryRepository summaries = mock(TermsVersionSummaryRepository.class);
    private final LegalSettingsService settingsService = mock(LegalSettingsService.class);
    private final LegalSettings settings = mock(LegalSettings.class);
    private final UserRepository users = mock(UserRepository.class);
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final TermsVersionEventPublisher events = mock(TermsVersionEventPublisher.class);
    private final TermsAuditRecorder audit = mock(TermsAuditRecorder.class);
    private final TermsAcceptanceRecorder acceptanceLog = mock(TermsAcceptanceRecorder.class);

    private TermsVersionService service;

    @BeforeEach
    void setUp() {
        when(settingsService.current()).thenReturn(settings);
        when(settings.getFallbackLocale()).thenReturn("es");
        when(settings.getMinDaysBetweenVersions()).thenReturn(7);
        when(versions.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        when(users.findByPreAcceptedTermsVersionAndDeletedAtIsNull(any())).thenReturn(List.of());
        service = new TermsVersionService(versions, sections, summaries, settingsService, users, clock, events,
                audit, acceptanceLog);
    }

    private static Map<Role, Map<String, String>> fullSections() {
        Map<Role, Map<String, String>> result = new EnumMap<>(Role.class);
        for (Role role : Role.values()) {
            result.put(role, Map.of("es", "contenido " + role));
        }
        return result;
    }

    @Test
    void createDraft_rejectsWhenVersionCodeAlreadyLive() {
        when(versions.findByVersionCodeAndDeletedAtIsNull("v2"))
                .thenReturn(Optional.of(TermsVersion.draft("v2")));

        assertThatThrownBy(() -> service.createDraft("v2", fullSections(), Map.of("es", "resumen")))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).getType()).isEqualTo(ErrorTypes.VALIDATION));
    }

    @Test
    void createDraft_rejectsWhenASectionIsMissingTheFallbackLocale() {
        when(versions.findByVersionCodeAndDeletedAtIsNull("v2")).thenReturn(Optional.empty());
        Map<Role, Map<String, String>> incomplete = fullSections();
        incomplete.remove(Role.ADMIN);

        assertThatThrownBy(() -> service.createDraft("v2", incomplete, Map.of("es", "resumen")))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).getType()).isEqualTo(ErrorTypes.VALIDATION));
    }

    @Test
    void createDraft_rejectsWhenTheSummaryIsMissingTheFallbackLocale() {
        when(versions.findByVersionCodeAndDeletedAtIsNull("v2")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.createDraft("v2", fullSections(), Map.of("en", "summary")))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).getType()).isEqualTo(ErrorTypes.VALIDATION));
    }

    @Test
    void createDraft_persistsSectionsAndSummaryWhenContentIsComplete() {
        when(versions.findByVersionCodeAndDeletedAtIsNull("v2")).thenReturn(Optional.empty());

        UUID id = service.createDraft("v2", fullSections(), Map.of("es", "resumen"));

        assertThat(id).isNotNull();
        verify(sections, org.mockito.Mockito.times(Role.values().length)).save(any());
        verify(summaries).save(any());
    }

    @Test
    void schedule_rejectsANullEffectiveFromBeforeTouchingTheRepository() {
        assertThatThrownBy(() -> service.schedule(UUID.randomUUID(), null, null))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).getType()).isEqualTo(ErrorTypes.VALIDATION));
        verify(versions, org.mockito.Mockito.never()).findByStatusInForUpdate(anyCollection());
    }

    @Test
    void schedule_404sOnAnUnknownIdEvenWhenTheCooldownAlsoWouldHaveRejectedIt() {
        TermsVersion active = TermsVersion.draft("v1");
        active.schedule(NOW.minusSeconds(1), NOW.minusSeconds(1), null);
        active.activate();
        when(versions.findByStatusInForUpdate(anyCollection())).thenReturn(List.of(active));
        UUID unknownId = UUID.randomUUID();
        when(versions.findByIdForUpdate(unknownId)).thenReturn(Optional.empty());

        // The cooldown has not elapsed either, but the unknown id must win as 404.
        assertThatThrownBy(() -> service.schedule(unknownId, NOW.plus(Duration.ofDays(1)), null))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).getType())
                        .isEqualTo(ErrorTypes.TERMS_VERSION_NOT_FOUND));
    }

    @Test
    void schedule_rejectsAPastEffectiveFrom() {
        TermsVersion draft = TermsVersion.draft("v2");
        when(versions.findByStatusInForUpdate(anyCollection())).thenReturn(List.of());
        when(versions.findByIdForUpdate(draft.getId())).thenReturn(Optional.of(draft));

        assertThatThrownBy(() -> service.schedule(draft.getId(), NOW.minusSeconds(1), null))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).getType()).isEqualTo(ErrorTypes.VALIDATION));
    }

    @Test
    void schedule_rejectsAnEnforcementDateBeforeEffectiveFrom() {
        TermsVersion draft = TermsVersion.draft("v2");
        when(versions.findByStatusInForUpdate(anyCollection())).thenReturn(List.of());
        when(versions.findByIdForUpdate(draft.getId())).thenReturn(Optional.of(draft));

        Instant effectiveFrom = NOW.plus(Duration.ofDays(10));
        assertThatThrownBy(() -> service.schedule(draft.getId(), effectiveFrom, effectiveFrom.minusSeconds(1)))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).getType()).isEqualTo(ErrorTypes.VALIDATION));
    }

    @Test
    void schedule_rejectsWhenAnotherVersionIsAlreadyScheduled() {
        TermsVersion draft = TermsVersion.draft("v2");
        TermsVersion alreadyScheduled = TermsVersion.draft("v3");
        alreadyScheduled.schedule(NOW, NOW.plus(Duration.ofDays(30)), null);
        when(versions.findByStatusInForUpdate(anyCollection())).thenReturn(List.of(alreadyScheduled));
        when(versions.findByIdForUpdate(draft.getId())).thenReturn(Optional.of(draft));

        assertThatThrownBy(() -> service.schedule(draft.getId(), NOW.plus(Duration.ofDays(1)), null))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).getType())
                        .isEqualTo(ErrorTypes.TERMS_VERSION_ALREADY_SCHEDULED));
    }

    @Test
    void schedule_rejectsBeforeTheCooldownElapsesSinceTheActiveVersion() {
        TermsVersion draft = TermsVersion.draft("v2");
        TermsVersion active = TermsVersion.draft("v1");
        active.schedule(NOW.minusSeconds(1), NOW.minusSeconds(1), null);
        active.activate();
        when(versions.findByStatusInForUpdate(anyCollection())).thenReturn(List.of(active));
        when(versions.findByIdForUpdate(draft.getId())).thenReturn(Optional.of(draft));

        // Active became effective "now"; the 7-day cooldown has not elapsed yet.
        assertThatThrownBy(() -> service.schedule(draft.getId(), NOW.plus(Duration.ofDays(1)), null))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).getType())
                        .isEqualTo(ErrorTypes.TERMS_COOLDOWN_NOT_ELAPSED));
    }

    @Test
    void schedule_succeedsOnceTheCooldownHasElapsed() {
        TermsVersion draft = TermsVersion.draft("v2");
        TermsVersion active = TermsVersion.draft("v1");
        active.schedule(NOW.minusSeconds(1), NOW.minusSeconds(1), null);
        active.activate();
        when(versions.findByStatusInForUpdate(anyCollection())).thenReturn(List.of(active));
        when(versions.findByIdForUpdate(draft.getId())).thenReturn(Optional.of(draft));

        Instant effectiveFrom = NOW.plus(Duration.ofDays(8));
        service.schedule(draft.getId(), effectiveFrom, null);

        assertThat(draft.getStatus()).isEqualTo(TermsVersionStatus.SCHEDULED);
        assertThat(draft.getEffectiveFrom()).isEqualTo(effectiveFrom);
        // DEC-T15: scheduling publishes the advance-notice event, not just activation does.
        verify(events).publishScheduled(draft, effectiveFrom, null);
    }

    @Test
    void schedule_publishesTheEnforcementDateWhenOneIsSet() {
        TermsVersion draft = TermsVersion.draft("v2");
        when(versions.findByStatusInForUpdate(anyCollection())).thenReturn(List.of());
        when(versions.findByIdForUpdate(draft.getId())).thenReturn(Optional.of(draft));

        Instant effectiveFrom = NOW.plus(Duration.ofDays(1));
        Instant enforcementDate = effectiveFrom.plus(Duration.ofDays(2));
        service.schedule(draft.getId(), effectiveFrom, enforcementDate);

        verify(events).publishScheduled(draft, effectiveFrom, enforcementDate);
    }

    @Test
    void cancelSchedule_rejectsWhenTheVersionIsNotScheduled() {
        TermsVersion draft = TermsVersion.draft("v2");
        when(versions.findByIdForUpdate(draft.getId())).thenReturn(Optional.of(draft));

        assertThatThrownBy(() -> service.cancelSchedule(draft.getId()))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).getType())
                        .isEqualTo(ErrorTypes.TERMS_VERSION_NOT_SCHEDULED));
        verify(events, never()).publishScheduleCancelled(any(), any());
    }

    @Test
    void cancelSchedule_returnsAScheduledVersionToDraft() {
        TermsVersion scheduled = TermsVersion.draft("v2");
        scheduled.schedule(NOW, NOW.plus(Duration.ofDays(10)), null);
        when(versions.findByIdForUpdate(scheduled.getId())).thenReturn(Optional.of(scheduled));

        service.cancelSchedule(scheduled.getId());

        assertThat(scheduled.getStatus()).isEqualTo(TermsVersionStatus.DRAFT);
        assertThat(scheduled.getEffectiveFrom()).isNull();
        // The draft gives its code back, but the cancellation notice still names the launch's.
        assertThat(scheduled.getVersionCode()).isNull();
        // DEC-T23: undoes the TERMS_VERSION_SCHEDULED notice that may already be out.
        verify(events).publishScheduleCancelled(scheduled, "v2");
    }

    @Test
    void cancelSchedule_isAuditedUnderTheCodeTheLaunchWentOutWith() {
        TermsVersion scheduled = TermsVersion.draft("v1.0.4");
        scheduled.schedule(NOW, NOW.plus(Duration.ofDays(10)), null);
        when(versions.findByIdForUpdate(scheduled.getId())).thenReturn(Optional.of(scheduled));

        service.cancelSchedule(scheduled.getId());

        // The draft gave its code back, but the audit still says which launch was cancelled.
        assertThat(scheduled.getVersionCode()).isNull();
        verify(audit).byAdmin(TermsAuditAction.VERSION_SCHEDULE_CANCELLED,
                new TermsAuditEvent.Subject(scheduled.getId(), "v1.0.4"), null);
    }

    @Test
    void cancelSchedule_tellsThePeopleWhoAcceptedItEarlyThatTheirAcceptanceNoLongerCounts() {
        TermsVersion scheduled = TermsVersion.draft("v1.0.4");
        scheduled.schedule(NOW, NOW.plus(Duration.ofDays(10)), null);
        when(versions.findByIdForUpdate(scheduled.getId())).thenReturn(Optional.of(scheduled));
        User preAccepted = User.create("Ana", "P", "ana@utn.edu.ar", "hash", Role.STUDENT, "v1.0.3");
        preAccepted.preAcceptTerms("v1.0.4");
        when(users.findByPreAcceptedTermsVersionAndDeletedAtIsNull("v1.0.4")).thenReturn(List.of(preAccepted));

        service.cancelSchedule(scheduled.getId());

        verify(acceptanceLog).voided(List.of(preAccepted), "v1.0.4");
    }

    @Test
    void createDraft_isAudited() {
        UUID id = service.createDraft(null, fullSections(), Map.of("es", "resumen"));

        verify(audit).byAdmin(org.mockito.ArgumentMatchers.eq(TermsAuditAction.VERSION_DRAFT_CREATED),
                any(), org.mockito.ArgumentMatchers.isNull());
        assertThat(id).isNotNull();
    }

    @Test
    void cancelSchedule_clearsDanglingPreAcceptancesForItsCode() {
        TermsVersion scheduled = TermsVersion.draft("v2");
        scheduled.schedule(NOW, NOW.plus(Duration.ofDays(10)), null);
        when(versions.findByIdForUpdate(scheduled.getId())).thenReturn(Optional.of(scheduled));
        User preAccepted = User.create("Ana", "P", "ana@utn.edu.ar", "hash", Role.STUDENT, "v1");
        preAccepted.preAcceptTerms("v2");
        when(users.findByPreAcceptedTermsVersionAndDeletedAtIsNull("v2")).thenReturn(List.of(preAccepted));

        service.cancelSchedule(scheduled.getId());

        assertThat(preAccepted.getPreAcceptedTermsVersion()).isNull();
        verify(users).saveAll(List.of(preAccepted));
    }

    @Test
    void cancelSchedule_flagsTheCancellationForEveryAccountThatWasToldAboutTheLaunch() {
        TermsVersion scheduled = TermsVersion.draft("v2");
        scheduled.schedule(NOW, NOW.plus(Duration.ofDays(10)), null);
        when(versions.findByIdForUpdate(scheduled.getId())).thenReturn(Optional.of(scheduled));
        User preAccepted = User.create("Ana", "P", "ana@utn.edu.ar", "hash", Role.STUDENT, "v1");
        preAccepted.preAcceptTerms("v2");
        User readTheNotice = User.create("Beto", "Q", "beto@utn.edu.ar", "hash", Role.STUDENT, "v1");
        readTheNotice.markTermsNoticeSeen("v2");
        when(users.findNotifiedOfScheduledTermsVersion("v2")).thenReturn(List.of(preAccepted, readTheNotice));
        when(users.findByPreAcceptedTermsVersionAndDeletedAtIsNull("v2")).thenReturn(List.of(preAccepted));

        service.cancelSchedule(scheduled.getId());

        assertThat(preAccepted.getCancelledTermsNoticeVersion()).isEqualTo("v2");
        assertThat(readTheNotice.getCancelledTermsNoticeVersion()).isEqualTo("v2");
        // Flagging reads the pre-acceptance, so it has to happen before that gets cleared.
        assertThat(preAccepted.getPreAcceptedTermsVersion()).isNull();
    }

    @Test
    void cancelSchedule_flagsNobodyWhenNoAccountWasToldAboutTheLaunch() {
        TermsVersion scheduled = TermsVersion.draft("v2");
        scheduled.schedule(NOW, NOW.plus(Duration.ofDays(10)), null);
        when(versions.findByIdForUpdate(scheduled.getId())).thenReturn(Optional.of(scheduled));
        User bystander = User.create("Cris", "R", "cris@utn.edu.ar", "hash", Role.STUDENT, "v1");

        service.cancelSchedule(scheduled.getId());

        assertThat(bystander.getCancelledTermsNoticeVersion()).isNull();
        verify(users).findNotifiedOfScheduledTermsVersion("v2");
    }

    @Test
    void schedule_dropsAPendingCancellationNoticeForTheSameCode() {
        TermsVersion draft = TermsVersion.draft("v2");
        when(versions.findByStatusInForUpdate(anyCollection())).thenReturn(List.of());
        when(versions.findByIdForUpdate(draft.getId())).thenReturn(Optional.of(draft));
        User pending = User.create("Ana", "P", "ana@utn.edu.ar", "hash", Role.STUDENT, "v1");
        pending.flagCancelledTermsNotice("v2");
        when(users.findByCancelledTermsNoticeVersionAndDeletedAtIsNull("v2")).thenReturn(List.of(pending));

        service.schedule(draft.getId(), NOW.plus(Duration.ofDays(1)), null);

        assertThat(pending.getCancelledTermsNoticeVersion()).isNull();
    }

    @Test
    void deleteDraft_softDeletesADraftThatWasNeverScheduled() {
        TermsVersion draft = TermsVersion.draft("v2");
        when(versions.findByIdForUpdate(draft.getId())).thenReturn(Optional.of(draft));

        service.deleteDraft(draft.getId());

        assertThat(draft.getDeletedAt()).isNotNull();
        assertThat(draft.getStatus()).isEqualTo(TermsVersionStatus.DRAFT);
    }

    @Test
    void deleteDraft_rejectsAVersionThatWasAlreadyScheduled() {
        TermsVersion scheduled = TermsVersion.draft("v2");
        scheduled.schedule(NOW, NOW.plus(Duration.ofDays(10)), null);
        when(versions.findByIdForUpdate(scheduled.getId())).thenReturn(Optional.of(scheduled));

        assertThatThrownBy(() -> service.deleteDraft(scheduled.getId()))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).getType())
                        .isEqualTo(ErrorTypes.TERMS_VERSION_NOT_DELETABLE));
    }

    @Test
    void deleteDraft_clearsDanglingPreAcceptancesForItsCode() {
        TermsVersion draft = TermsVersion.draft("v2");
        when(versions.findByIdForUpdate(draft.getId())).thenReturn(Optional.of(draft));
        User preAccepted = User.create("Ana", "P", "ana@utn.edu.ar", "hash", Role.STUDENT, "v1");
        preAccepted.preAcceptTerms("v2");
        when(users.findByPreAcceptedTermsVersionAndDeletedAtIsNull("v2")).thenReturn(List.of(preAccepted));

        service.deleteDraft(draft.getId());

        assertThat(preAccepted.getPreAcceptedTermsVersion()).isNull();
        verify(users).saveAll(List.of(preAccepted));
    }

    @Test
    void requirePublicByVersionCode_rejectsADraftAs404() {
        TermsVersion draft = TermsVersion.draft("v2");
        when(versions.findByVersionCodeAndDeletedAtIsNull("v2")).thenReturn(Optional.of(draft));

        assertThatThrownBy(() -> service.requirePublicByVersionCode("v2"))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).getType())
                        .isEqualTo(ErrorTypes.TERMS_VERSION_NOT_FOUND));
    }

    @Test
    void requirePublicByVersionCode_rejectsARetiredVersionAs404() {
        TermsVersion retired = TermsVersion.draft("v2");
        retired.schedule(NOW.minusSeconds(10), NOW.minusSeconds(10), null);
        retired.activate();
        retired.retire(NOW);
        when(versions.findByVersionCodeAndDeletedAtIsNull("v2")).thenReturn(Optional.of(retired));

        assertThatThrownBy(() -> service.requirePublicByVersionCode("v2"))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).getType())
                        .isEqualTo(ErrorTypes.TERMS_VERSION_NOT_FOUND));
    }

    @Test
    void requirePublicByVersionCode_acceptsAScheduledVersion() {
        TermsVersion scheduled = TermsVersion.draft("v2");
        scheduled.schedule(NOW, NOW.plus(Duration.ofDays(10)), null);
        when(versions.findByVersionCodeAndDeletedAtIsNull("v2")).thenReturn(Optional.of(scheduled));

        assertThat(service.requirePublicByVersionCode("v2")).isSameAs(scheduled);
    }
}
