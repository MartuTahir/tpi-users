package ar.edu.utn.frc.tup.p4.usersservice.users.invitations;

import ar.edu.utn.frc.tup.p4.usersservice.config.InvitationProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.KafkaTopicsProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.AccountEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.CohortInvitationsClassifiedPayload;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.CohortInvitationsRequestedPayload;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.CohortInvitationsRequestedPayload.InvitationEntryPayload;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.ProcessedEventRepository;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.NotificationEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * The batch mechanics that the listener IT cannot force: the {@code IN} query
 * is issued once per chunk of at most {@code batch-size} e-mails, a duplicate
 * eventId writes nothing, and a SKIPPED entry never gets a token, a mail or an
 * audit row.
 */
class InvitationBatchServiceTest {

    private static final UUID COHORT = UUID.fromString("0b6f3c2e-1d4a-4c8e-9f51-7a2d3e4b5c60");
    private static final UUID TUP_ID = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final UUID OTHER_ORG_ID = UUID.fromString("00000000-0000-4000-8000-000000000002");

    /** Id the outbox assigns to the queued mail; E5 quotes it back. */
    private static final UUID MAIL_EVENT_ID = UUID.fromString("6d0f7a51-2c3b-4e8d-9a70-1f2e3d4c5b6a");

    private UserRepository repo;
    private OrganizationRepository organizations;
    private ProcessedEventRepository processed;
    private InvitationClassifier classifier;
    private InvitationTokenService tokens;
    private AccountEventPublisher events;
    private NotificationEventPublisher mails;
    private InvitationBatchService service;

    @BeforeEach
    void setUp() {
        repo = mock(UserRepository.class);
        organizations = mock(OrganizationRepository.class);
        processed = mock(ProcessedEventRepository.class);
        classifier = mock(InvitationClassifier.class);
        tokens = mock(InvitationTokenService.class);
        events = mock(AccountEventPublisher.class);
        mails = mock(NotificationEventPublisher.class);
        when(mails.send(any(), anyString(), any(), any(), anyString(), anyString(), any()))
                .thenReturn(MAIL_EVENT_ID);
        KafkaTopicsProperties topics = new KafkaTopicsProperties(
                "users.events", "notifications.events", "identity.audit.events", "courses.events");
        // batchSize = 2 so a 3-entry batch proves the chunking.
        InvitationProperties properties = new InvitationProperties(5, 2, 500,
                Duration.ofDays(30), Duration.ofDays(30),
                new InvitationProperties.Rate(10, Duration.ofHours(1), 10, Duration.ofHours(1),
                        3, Duration.ofMinutes(15), 10, Duration.ofMinutes(15),
                        120, Duration.ofMinutes(15),
                        30, Duration.ofMinutes(15)));
        Organization origin = mock(Organization.class);
        when(origin.getId()).thenReturn(TUP_ID);
        when(origin.getSlug()).thenReturn("tup");
        when(origin.getStatus()).thenReturn(Organization.Status.ACTIVE);
        when(organizations.findById(TUP_ID)).thenReturn(Optional.of(origin));
        service = new InvitationBatchService(repo, organizations, processed, classifier, tokens, events, mails,
                topics, properties, "https://front.test");
    }

    private CohortInvitationsRequestedPayload batch(String... emails) {
        List<InvitationEntryPayload> entries = java.util.Arrays.stream(emails)
                .map(email -> new InvitationEntryPayload(UUID.randomUUID(), email))
                .toList();
        return new CohortInvitationsRequestedPayload(UUID.randomUUID(), COHORT, "Programacion IV",
                604800, false, entries, TUP_ID);
    }

    private InvitationTokenIssue issued(String email) {
        return new InvitationTokenIssue(new InvitationTokenState(InvitationTokenState.CURRENT_VERSION,
                InvitationKind.NEW,
                UUID.randomUUID(), COHORT, email, "Programacion IV", Instant.now().plus(Duration.ofDays(7)), TUP_ID),
                "secret-" + email, Duration.ofDays(7));
    }

    @Test
    void the_email_lookup_runs_once_per_chunk_of_at_most_batch_size() {
        when(processed.claim(anyString(), anyString())).thenReturn(true);
        when(repo.findByOrganizationIdAndEmailIn(eq(TUP_ID), anyCollection())).thenReturn(List.of());
        when(classifier.classify(null)).thenReturn(InvitationClassification.of(InvitationKind.NEW));
        when(tokens.issueOrReuse(any(InvitationTokenSpec.class))).thenAnswer(invocation ->
                issued(invocation.getArgument(0, InvitationTokenSpec.class).email()));

        service.handle(UUID.randomUUID(), batch("a@utn.edu.ar", "b@utn.edu.ar", "c@utn.edu.ar"));

        ArgumentCaptor<Collection<String>> emails = ArgumentCaptor.forClass(Collection.class);
        verify(repo, times(2)).findByOrganizationIdAndEmailIn(eq(TUP_ID), emails.capture());
        assertThat(emails.getAllValues().get(0)).hasSize(2);
        assertThat(emails.getAllValues().get(1)).containsExactly("c@utn.edu.ar");
        ArgumentCaptor<Map> variables = ArgumentCaptor.forClass(Map.class);
        verify(mails, times(3)).send(any(), anyString(), any(), any(), anyString(), anyString(), variables.capture());
        assertThat(variables.getAllValues()).allSatisfy(value ->
                assertThat(value.get("enlace").toString()).startsWith("https://front.test/o/tup/invitation#token="));
        ArgumentCaptor<InvitationTokenSpec> specs = ArgumentCaptor.forClass(InvitationTokenSpec.class);
        verify(tokens, times(3)).issueOrReuse(specs.capture());
        assertThat(specs.getAllValues()).allSatisfy(spec -> assertThat(spec.organizationId()).isEqualTo(TUP_ID));
        verify(events, times(1)).publish(eq("users.events"), eq(COHORT.toString()),
                eq("COHORT_INVITATIONS_CLASSIFIED"), eq(1), any(AccountEventPublisher.EventSource.class),
                any(CohortInvitationsClassifiedPayload.class));
        verify(mails, times(3)).send(any(), anyString(), any(), any(), anyString(), anyString(), any());
        verify(tokens, times(3)).rememberMail(anyString(), eq(MAIL_EVENT_ID), eq(Duration.ofDays(7)));
    }

    @Test
    void a_duplicate_eventId_writes_nothing() {
        when(processed.claim(anyString(), anyString())).thenReturn(false);

        service.handle(UUID.randomUUID(), batch("a@utn.edu.ar"));

        verify(repo, never()).findByOrganizationIdAndEmailIn(eq(TUP_ID), anyCollection());
        verify(events, never()).publish(any(), anyString(), anyString(), anyInt(),
                anyString(), any(), any());
        verify(mails, never()).send(any(), anyString(), any(), any(), anyString(), anyString(), any());
    }

    @Test
    void a_skipped_entry_gets_no_token_no_mail_and_no_audit() {
        when(processed.claim(anyString(), anyString())).thenReturn(true);
        when(repo.findByOrganizationIdAndEmailIn(eq(TUP_ID), anyCollection())).thenReturn(List.of());
        when(classifier.classify(null)).thenReturn(
                InvitationClassification.skipped(InvitationSkipReason.NOT_A_STUDENT));

        service.handle(UUID.randomUUID(), batch("admin@utn.edu.ar"));

        verify(tokens, never()).issueOrReuse(any(InvitationTokenSpec.class));
        verify(mails, never()).send(any(), anyString(), any(), any(), anyString(), anyString(), any());
        verify(events, times(1)).publish(eq("users.events"), eq(COHORT.toString()),
                eq("COHORT_INVITATIONS_CLASSIFIED"), eq(1), any(AccountEventPublisher.EventSource.class),
                any(CohortInvitationsClassifiedPayload.class));
        verify(events, never()).publish(eq("identity.audit.events"), anyString(), anyString(),
                anyInt(), any(AccountEventPublisher.EventSource.class), any());
    }

    private List<CohortInvitationsClassifiedPayload.ClassifiedEntryPayload> publishedEntries() {
        ArgumentCaptor<CohortInvitationsClassifiedPayload> payload =
                ArgumentCaptor.forClass(CohortInvitationsClassifiedPayload.class);
        verify(events).publish(eq("users.events"), eq(COHORT.toString()), eq("COHORT_INVITATIONS_CLASSIFIED"),
                eq(1), any(AccountEventPublisher.EventSource.class), payload.capture());
        return payload.getValue().entries();
    }

    @Test
    void a_new_link_is_classified_with_mail_queued_true() {
        when(processed.claim(anyString(), anyString())).thenReturn(true);
        when(repo.findByOrganizationIdAndEmailIn(eq(TUP_ID), anyCollection())).thenReturn(List.of());
        when(classifier.classify(null)).thenReturn(InvitationClassification.of(InvitationKind.NEW));
        when(tokens.issueOrReuse(any(InvitationTokenSpec.class))).thenReturn(issued("a@utn.edu.ar"));

        service.handle(UUID.randomUUID(), batch("a@utn.edu.ar"));

        assertThat(publishedEntries()).singleElement()
                .satisfies(entry -> assertThat(entry.mailQueued()).isTrue());
        verify(mails).send(any(), anyString(), any(), any(), anyString(), anyString(), any());
    }

    @Test
    void a_reused_live_link_is_classified_with_mail_queued_false_and_sends_no_mail() {
        when(processed.claim(anyString(), anyString())).thenReturn(true);
        when(repo.findByOrganizationIdAndEmailIn(eq(TUP_ID), anyCollection())).thenReturn(List.of());
        when(classifier.classify(null)).thenReturn(InvitationClassification.of(InvitationKind.NEW));
        InvitationTokenIssue live = new InvitationTokenIssue(issued("a@utn.edu.ar").state(), null, null);
        when(tokens.issueOrReuse(any(InvitationTokenSpec.class))).thenReturn(live);

        service.handle(UUID.randomUUID(), batch("a@utn.edu.ar"));

        assertThat(publishedEntries()).singleElement().satisfies(entry -> {
            assertThat(entry.mailQueued()).isFalse();
            assertThat(entry.expiresAt()).isEqualTo(live.state().expiresAt());
        });
        verify(mails, never()).send(any(), anyString(), any(), any(), anyString(), anyString(), any());
    }

    @Test
    void a_resend_rotation_is_classified_with_mail_queued_true() {
        when(processed.claim(anyString(), anyString())).thenReturn(true);
        when(repo.findByOrganizationIdAndEmailIn(eq(TUP_ID), anyCollection())).thenReturn(List.of());
        when(classifier.classify(null)).thenReturn(InvitationClassification.of(InvitationKind.NEW));
        // resend=true makes the token service rotate the link, which hands back a fresh secret.
        when(tokens.issueOrReuse(argThat(spec -> spec != null && spec.resend())))
                .thenReturn(issued("a@utn.edu.ar"));
        CohortInvitationsRequestedPayload base = batch("a@utn.edu.ar");
        CohortInvitationsRequestedPayload resend = new CohortInvitationsRequestedPayload(base.batchId(),
                base.courseCohortId(), base.courseName(), base.linkTtlSeconds(), true, base.entries(), TUP_ID);

        service.handle(UUID.randomUUID(), resend);

        assertThat(publishedEntries()).singleElement()
                .satisfies(entry -> assertThat(entry.mailQueued()).isTrue());
        verify(mails).send(any(), anyString(), any(), any(), anyString(), anyString(), any());
    }

    @Test
    void a_skipped_entry_has_no_mail_queued_flag() {
        when(processed.claim(anyString(), anyString())).thenReturn(true);
        when(repo.findByOrganizationIdAndEmailIn(eq(TUP_ID), anyCollection())).thenReturn(List.of());
        when(classifier.classify(null)).thenReturn(
                InvitationClassification.skipped(InvitationSkipReason.NOT_A_STUDENT));

        service.handle(UUID.randomUUID(), batch("admin@utn.edu.ar"));

        assertThat(publishedEntries()).singleElement().satisfies(entry -> {
            assertThat(entry.kind()).isEqualTo("SKIPPED");
            assertThat(entry.mailQueued()).isNull();
        });
    }

    @Test
    void an_existing_account_gets_the_EXISTING_kind_and_a_mail() {
        when(processed.claim(anyString(), anyString())).thenReturn(true);
        User active = User.create("Ana", "Perez", "ana@utn.edu.ar", "$2a$12$h", Role.STUDENT, "v1");
        active.forceStatusForTest(AccountStatus.ACTIVE);
        when(repo.findByOrganizationIdAndEmailIn(eq(TUP_ID), anyCollection())).thenReturn(List.of(active));
        when(classifier.latestByEmail(any())).thenReturn(java.util.Map.of("ana@utn.edu.ar", active));
        when(classifier.classify(active)).thenReturn(InvitationClassification.of(InvitationKind.EXISTING));
        when(tokens.issueOrReuse(any(InvitationTokenSpec.class)))
                .thenReturn(issued("ana@utn.edu.ar"));

        service.handle(UUID.randomUUID(), batch("Ana@UTN.edu.ar"));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<java.util.Map<String, Object>> variables = ArgumentCaptor.forClass(java.util.Map.class);
        verify(mails).send(eq(ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.EmailType.COURSE_INVITATION_EXISTING),
                eq("roster-entry"), any(), eq(TUP_ID), anyString(), eq("ana@utn.edu.ar"), variables.capture());
        assertThat(variables.getValue().get("vence_en_horas"))
                .as("the contract defines vence_en_horas as a number, not a string")
                .isInstanceOf(Long.class);
        verify(tokens).rememberMail("secret-ana@utn.edu.ar", MAIL_EVENT_ID, Duration.ofDays(7));
        verify(events, times(1)).publish(eq("identity.audit.events"), anyString(),
                eq("INVITATION_TOKEN_ISSUED"), eq(1),
                argThat(source -> "roster-entry".equals(source.aggregateType())
                        && TUP_ID.equals(source.organizationId())), any());
    }

    @Test
    void the_organization_from_the_Courses_event_scopes_the_whole_batch() {
        when(processed.claim(anyString(), anyString())).thenReturn(true);
        Organization origin = mock(Organization.class);
        when(origin.getId()).thenReturn(OTHER_ORG_ID);
        when(origin.getSlug()).thenReturn("other-org");
        when(origin.getStatus()).thenReturn(Organization.Status.ACTIVE);
        when(organizations.findById(OTHER_ORG_ID)).thenReturn(Optional.of(origin));
        when(repo.findByOrganizationIdAndEmailIn(eq(OTHER_ORG_ID), anyCollection())).thenReturn(List.of());
        when(classifier.classify(null)).thenReturn(InvitationClassification.of(InvitationKind.NEW));
        when(tokens.issueOrReuse(any(InvitationTokenSpec.class))).thenAnswer(invocation ->
                issued(invocation.getArgument(0, InvitationTokenSpec.class).email()));
        CohortInvitationsRequestedPayload defaultBatch = batch("a@utn.edu.ar");
        CohortInvitationsRequestedPayload eventBatch = new CohortInvitationsRequestedPayload(
                defaultBatch.batchId(), defaultBatch.courseCohortId(), defaultBatch.courseName(),
                defaultBatch.linkTtlSeconds(), defaultBatch.resend(), defaultBatch.entries(), OTHER_ORG_ID);

        service.handle(UUID.randomUUID(), eventBatch);

        verify(repo).findByOrganizationIdAndEmailIn(eq(OTHER_ORG_ID), anyCollection());
        ArgumentCaptor<InvitationTokenSpec> spec = ArgumentCaptor.forClass(InvitationTokenSpec.class);
        verify(tokens).issueOrReuse(spec.capture());
        assertThat(spec.getValue().organizationId()).isEqualTo(OTHER_ORG_ID);
        ArgumentCaptor<Map> variables = ArgumentCaptor.forClass(Map.class);
        verify(mails).send(any(), anyString(), any(), any(), anyString(), anyString(), variables.capture());
        assertThat(variables.getValue().get("enlace").toString())
                .startsWith("https://front.test/o/other-org/invitation#token=");
    }

    @Test
    void an_event_without_any_organization_is_rejected_before_anything_is_claimed() {
        CohortInvitationsRequestedPayload defaultBatch = batch("a@utn.edu.ar");
        CohortInvitationsRequestedPayload noOrganization = new CohortInvitationsRequestedPayload(
                defaultBatch.batchId(), defaultBatch.courseCohortId(), defaultBatch.courseName(),
                defaultBatch.linkTtlSeconds(), defaultBatch.resend(), defaultBatch.entries(), null);

        assertThatThrownBy(() -> service.handle(UUID.randomUUID(), noOrganization))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("no organization_id");

        verifyNoInteractions(processed, tokens, mails, events);
    }

    @Test
    void an_organization_only_in_the_envelope_is_enough() {
        when(processed.claim(anyString(), anyString())).thenReturn(true);
        when(repo.findByOrganizationIdAndEmailIn(eq(TUP_ID), anyCollection())).thenReturn(List.of());
        when(classifier.classify(null)).thenReturn(InvitationClassification.of(InvitationKind.NEW));
        when(tokens.issueOrReuse(any(InvitationTokenSpec.class))).thenAnswer(invocation ->
                issued(invocation.getArgument(0, InvitationTokenSpec.class).email()));
        CohortInvitationsRequestedPayload defaultBatch = batch("a@utn.edu.ar");
        CohortInvitationsRequestedPayload noPayloadOrganization = new CohortInvitationsRequestedPayload(
                defaultBatch.batchId(), defaultBatch.courseCohortId(), defaultBatch.courseName(),
                defaultBatch.linkTtlSeconds(), defaultBatch.resend(), defaultBatch.entries(), null);

        service.handle(UUID.randomUUID(), TUP_ID, noPayloadOrganization);

        verify(repo).findByOrganizationIdAndEmailIn(eq(TUP_ID), anyCollection());
    }
}
