package ar.edu.utn.frc.tup.p4.usersservice.auth;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.AdminEmergencyRecoveryService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.AuthService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.TokenStore;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.OutboxClaim;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.OutboxDeliveryStore;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.OutboxEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.OutboxRepository;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.entities.OutboxEvent;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.entities.OutboxStatus;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.NotificationEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ClientContext;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.CredentialService;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import jakarta.persistence.EntityManager;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.AopTestUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;

/** Enabled producer contract, atomic intents and broker-failure recovery on real SQL/Redis. */
@SpringBootTest(properties = "users.admin-emergency-recovery.notifications-enabled=true")
class AdminEmergencyNotificationIT extends AbstractIntegrationTest {

    private static final String SECRET = "notification-installation-test-secret";
    private static final String TYPE = "EMAIL_ADMIN_MFA_EMERGENCY_USED";
    private static final String PASSWORD = "validpassword1";
    private final List<UUID> created = new ArrayList<>();

    @DynamicPropertySource
    static void secret(DynamicPropertyRegistry registry) {
        registry.add("users.breakglass.secret-hash", () -> new BCryptPasswordEncoder(4).encode(SECRET));
    }

    @Autowired AdminEmergencyRecoveryService recovery;
    @Autowired AuthService auth;
    @Autowired EntityManager entityManager;
    @Autowired OrganizationRepository organizations;
    @Autowired UserRepository users;
    @Autowired PasswordEncoder encoder;
    @Autowired JdbcTemplate jdbc;
    @Autowired OutboxDeliveryStore delivery;
    @MockitoSpyBean OutboxRepository outbox;
    @MockitoSpyBean TokenStore sessions;
    @MockitoSpyBean CredentialService credentials;
    @MockitoSpyBean NotificationEventPublisher mail;

    @AfterEach
    void retireFixtures() {
        reset(outbox, sessions, credentials, mail);
        for (UUID id : created) {
            jdbc.update("UPDATE users SET deleted_at = CURRENT_TIMESTAMP, account_status = 'DEACTIVATED' WHERE id = ?",
                    id.toString());
        }
    }

    private User account(Role role, AccountStatus status) {
        return account(null, role, status);
    }

    private User account(UUID organizationId, Role role, AccountStatus status) {
        User user = User.createForOrganization(organizationId, "Emergency", "Notification",
                "alert-" + UUID.randomUUID() + "@utn.edu.ar", encoder.encode(PASSWORD), role, "v1");
        user.forceStatusForTest(status);
        users.saveAndFlush(user);
        created.add(user.getId());
        return user;
    }

    private String challenge(User user) {
        return auth.login(user.getEmail(), PASSWORD, user.getOrganizationId()).challengeId();
    }

    private List<OutboxEvent> alerts(UUID reference) {
        return outbox.findAll().stream().filter(e -> TYPE.equals(e.getEventType()))
                .filter(e -> reference.toString().equals(outboxPayload(e).path("correlation_id").asText())).toList();
    }

    @Test
    void organizationRecoveryAlertsOnlyOtherAdministratorsInThatOrganization() {
        Organization first = Organization.create(
                "emergency-a-" + UUID.randomUUID().toString().substring(0, 8), "First");
        Organization second = Organization.create(
                "emergency-b-" + UUID.randomUUID().toString().substring(0, 8), "Second");
        organizations.saveAndFlush(first);
        organizations.saveAndFlush(second);
        User owner = account(first.getId(), Role.ADMIN, AccountStatus.ACTIVE);
        User sameOrganization = account(first.getId(), Role.ADMIN, AccountStatus.ACTIVE);
        User otherOrganization = account(second.getId(), Role.ADMIN, AccountStatus.ACTIVE);
        var issued = recovery.issue(owner.getId(), SECRET);

        auth.verifyTwoFactor(challenge(owner), issued.code(), first.getId(), ClientContext.NONE);

        var requests = alerts(issued.reference());
        assertThat(requests).extracting(OutboxEvent::getAggregateId)
                .containsExactly(sameOrganization.getId()).doesNotContain(otherOrganization.getId());
        assertThat(outboxEnvelope(requests.getFirst()).path("organization_id").asText())
                .isEqualTo(first.getId().toString());
    }

    @Test
    void enabledDeliverySnapshotsOnlyOtherEligibleMailboxesWithoutLeakingAddressesIntoAudit() {
        User owner = account(Role.ADMIN, AccountStatus.ACTIVE);
        User first = account(Role.ADMIN, AccountStatus.ACTIVE);
        User second = account(Role.ADMIN, AccountStatus.ACTIVE);
        User pending = account(Role.ADMIN, AccountStatus.PENDING_EMAIL);
        User inactive = account(Role.ADMIN, AccountStatus.DEACTIVATED);
        User deleted = account(Role.ADMIN, AccountStatus.ACTIVE);
        User student = account(Role.STUDENT, AccountStatus.ACTIVE);
        User blank = account(Role.ADMIN, AccountStatus.ACTIVE);
        User malformed = account(Role.ADMIN, AccountStatus.ACTIVE);
        jdbc.update("UPDATE users SET deleted_at = CURRENT_TIMESTAMP WHERE id = ?", deleted.getId().toString());
        jdbc.update("UPDATE users SET email = '' WHERE id = ?", blank.getId().toString());
        jdbc.update("UPDATE users SET email = 'not-an-address' WHERE id = ?", malformed.getId().toString());
        var issued = recovery.issue(owner.getId(), SECRET);

        auth.verifyTwoFactor(challenge(owner), issued.code());

        var requests = alerts(issued.reference());
        var eligible = credentials.emergencyAlertRecipients(owner.getId(), owner.getOrganizationId());
        assertThat(requests).hasSize(eligible.size() - 2);
        assertThat(requests).extracting(OutboxEvent::getAggregateId).contains(first.getId(), second.getId())
                .doesNotContain(owner.getId(), pending.getId(), inactive.getId(), deleted.getId(), student.getId(),
                        blank.getId(), malformed.getId()).doesNotHaveDuplicates();
        assertThat(requests).allSatisfy(event -> {
            assertThat(event.getDestinationTopic()).isEqualTo("notifications.events");
            assertThat(event.getAggregateType()).isEqualTo("user");
            assertThat(event.getMessageKey()).isEqualTo(event.getAggregateId().toString());
            assertThat(event.getPayload()).doesNotContain(issued.code(), SECRET, "code_hash", "password", "eventType");
            var envelope = outboxEnvelope(event);
            assertThat(envelope.path("event_type").asText()).isEqualTo(TYPE);
            assertThat(envelope.path("event_version").asInt()).isEqualTo(1);
            assertThat(envelope.path("event_id").asText()).isEqualTo(event.getEventId().toString());
            assertThat(envelope.path("producer").asText()).isEqualTo("tema-01-users-service");
            var payload = envelope.path("payload");
            assertThat(payload.path("to").asText())
                    .isEqualTo(entityManager.find(User.class, event.getAggregateId()).getEmail());
            assertThat(payload.path("variables").fieldNames()).toIterable()
                    .containsExactlyInAnyOrder("adminId", "recoveryReference", "occurredAt");
            assertThat(payload.path("variables").path("adminId").asText()).isEqualTo(owner.getId().toString());
            assertThat(payload.path("variables").path("recoveryReference").asText()).isEqualTo(issued.reference().toString());
            assertThat(payload.path("variables").path("occurredAt").asText()).isNotBlank();
        });
        var audit = findOutboxEvent(owner.getId(), "ADMIN_MFA_EMERGENCY_USED");
        assertThat(audit.getPayload()).contains("OUTBOX_QUEUED").doesNotContain("@", issued.code(), SECRET);
        assertThat(outboxPayload(audit).path("recipient_ids")).hasSize(requests.size());
        assertThatThrownBy(() -> auth.verifyTwoFactor(challenge(owner), issued.code())).isInstanceOf(RuntimeException.class);
        assertThat(alerts(issued.reference())).hasSize(requests.size());
        assertThat(countOutboxEvents(owner.getId(), "ADMIN_MFA_EMERGENCY_USED")).isEqualTo(1);
    }

    @Test
    void missingRecipientsAreExplicitAndDoNotBlockRecoveryOrInventMail() {
        User owner = account(Role.ADMIN, AccountStatus.ACTIVE);
        doReturn(List.of()).when(credentials)
                .emergencyAlertRecipients(owner.getId(), owner.getOrganizationId());
        var issued = recovery.issue(owner.getId(), SECRET);
        auth.verifyTwoFactor(challenge(owner), issued.code());
        assertThat(alerts(issued.reference())).isEmpty();
        assertThat(outboxPayload(findOutboxEvent(owner.getId(), "ADMIN_MFA_EMERGENCY_USED"))
                .path("alert_status").asText()).isEqualTo("NO_ELIGIBLE_RECIPIENTS");
    }

    @Test
    void notificationIntentFailureRollsBackCodeAuditAndEarlierMailIntentsTogether() {
        User owner = account(Role.ADMIN, AccountStatus.ACTIVE);
        account(Role.ADMIN, AccountStatus.ACTIVE);
        account(Role.ADMIN, AccountStatus.ACTIVE);
        var issued = recovery.issue(owner.getId(), SECRET);
        AtomicInteger attempted = new AtomicInteger();
        doAnswer(invocation -> {
            if (attempted.incrementAndGet() == 2) {
                throw new IllegalStateException("Injected second notification-intent failure");
            }
            return invocation.callRealMethod();
        }).when(AopTestUtils.<NotificationEventPublisher>getUltimateTargetObject(mail))
                .send(any(), eq("user"), any(UUID.class), nullable(UUID.class),
                        eq(issued.reference().toString()), anyString(), anyMap());
        String challenge = challenge(owner);
        assertThatThrownBy(() -> auth.verifyTwoFactor(challenge, issued.code())).isInstanceOf(RuntimeException.class);
        assertThat(attempted).hasValue(2);
        assertThat(alerts(issued.reference())).isEmpty();
        assertThat(countOutboxEvents(owner.getId(), "ADMIN_MFA_EMERGENCY_USED")).isZero();
        assertThat(jdbc.queryForObject("SELECT used_at IS NULL FROM admin_emergency_code WHERE id = ?", Boolean.class,
                issued.reference().toString())).isTrue();
        assertThat(sessions.findSessions(owner.getId())).isEmpty();
        reset(mail);
        auth.verifyTwoFactor(challenge(owner), issued.code());
        assertThat(alerts(issued.reference())).isNotEmpty();
    }

    @Test
    void mandatoryAuditFailureRollsBackEnabledMailIntentsAndCode() {
        User owner = account(Role.ADMIN, AccountStatus.ACTIVE);
        account(Role.ADMIN, AccountStatus.ACTIVE);
        var issued = recovery.issue(owner.getId(), SECRET);
        doThrow(new IllegalStateException("Injected USED audit failure")).when(outbox)
                .save(argThat(event -> "ADMIN_MFA_EMERGENCY_USED".equals(event.getEventType())));
        String challenge = challenge(owner);
        assertThatThrownBy(() -> auth.verifyTwoFactor(challenge, issued.code())).isInstanceOf(RuntimeException.class);
        assertThat(alerts(issued.reference())).isEmpty();
        assertThat(countOutboxEvents(owner.getId(), "ADMIN_MFA_EMERGENCY_USED")).isZero();
        assertThat(jdbc.queryForObject("SELECT used_at IS NULL FROM admin_emergency_code WHERE id = ?", Boolean.class,
                issued.reference().toString())).isTrue();
        assertThat(sessions.findSessions(owner.getId())).isEmpty();
    }

    @Test
    void nullAndControlCharacterMailboxesAreExcludedWithoutDisclosure() {
        User owner = account(Role.ADMIN, AccountStatus.ACTIVE);
        doReturn(List.of(new CredentialService.AlertRecipient(UUID.randomUUID(), null),
                new CredentialService.AlertRecipient(UUID.randomUUID(), "valid@example.org\r\nBcc:other@example.org")))
                .when(credentials).emergencyAlertRecipients(owner.getId(), owner.getOrganizationId());
        var issued = recovery.issue(owner.getId(), SECRET);
        auth.verifyTwoFactor(challenge(owner), issued.code());
        assertThat(alerts(issued.reference())).isEmpty();
        assertThat(findOutboxEvent(owner.getId(), "ADMIN_MFA_EMERGENCY_USED").getPayload())
                .contains("NO_ELIGIBLE_RECIPIENTS").doesNotContain("@", "Bcc");
    }

    @Test
    void sessionFailureAfterCommitPreservesBothAuditAndNotificationIntentsWithoutReplay() {
        User owner = account(Role.ADMIN, AccountStatus.ACTIVE);
        User recipient = account(Role.ADMIN, AccountStatus.ACTIVE);
        var issued = recovery.issue(owner.getId(), SECRET);
        doThrow(new IllegalStateException("Injected session failure")).when(sessions)
                .saveSession(eq(owner.getId()), any(TokenStore.SessionData.class), any());
        String challenge = challenge(owner);
        assertThatThrownBy(() -> auth.verifyTwoFactor(challenge, issued.code())).isInstanceOf(RuntimeException.class);
        assertThat(countOutboxEvents(owner.getId(), "ADMIN_MFA_EMERGENCY_USED")).isEqualTo(1);
        assertThat(alerts(issued.reference())).extracting(OutboxEvent::getAggregateId).contains(recipient.getId());
        int before = alerts(issued.reference()).size();
        assertThatThrownBy(() -> recovery.consume(challenge(owner), issued.code())).isInstanceOf(RuntimeException.class);
        assertThat(alerts(issued.reference())).hasSize(before);
    }

    @Test
    void concurrentRedemptionQueuesOnlyOneAlertPerRecipient() throws Exception {
        User owner = account(Role.ADMIN, AccountStatus.ACTIVE);
        User recipient = account(Role.ADMIN, AccountStatus.ACTIVE);
        var issued = recovery.issue(owner.getId(), SECRET);
        String first = challenge(owner);
        String second = challenge(owner);
        CountDownLatch start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var a = pool.submit(() -> consumeAfter(start, first, issued.code()));
            var b = pool.submit(() -> consumeAfter(start, second, issued.code()));
            start.countDown();
            assertThat(List.of(a.get(), b.get())).containsExactlyInAnyOrder(true, false);
        }
        assertThat(alerts(issued.reference())).extracting(OutboxEvent::getAggregateId)
                .contains(recipient.getId()).doesNotHaveDuplicates();
        assertThat(countOutboxEvents(owner.getId(), "ADMIN_MFA_EMERGENCY_USED")).isEqualTo(1);
    }

    private boolean consumeAfter(CountDownLatch start, String challenge, String code) throws InterruptedException {
        start.await();
        try {
            recovery.consume(challenge, code);
            return true;
        } catch (RuntimeException expected) {
            return false;
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void unavailableKafkaRetainsCommittedNotificationForRetryWithTheSameEventIdAndPayload() {
        User owner = account(Role.ADMIN, AccountStatus.ACTIVE);
        var recipients = new ArrayList<CredentialService.AlertRecipient>();
        for (int index = 0; index < 3; index++) {
            User recipient = account(Role.ADMIN, AccountStatus.ACTIVE);
            recipients.add(new CredentialService.AlertRecipient(recipient.getId(), recipient.getEmail()));
        }
        doReturn(recipients).when(AopTestUtils.<CredentialService>getUltimateTargetObject(credentials))
                .emergencyAlertRecipients(owner.getId(), owner.getOrganizationId());
        var issued = recovery.issue(owner.getId(), SECRET);
        auth.verifyTwoFactor(challenge(owner), issued.code());
        var events = alerts(issued.reference());
        assertThat(events).hasSize(3).extracting(OutboxEvent::getEventId).doesNotHaveDuplicates();
        assertThat(events).extracting(OutboxEvent::getAggregateId)
                .containsExactlyInAnyOrderElementsOf(recipients.stream().map(CredentialService.AlertRecipient::userId).toList());
        assertThat(events).allSatisfy(event -> {
            assertThat(event.getAggregateType()).isEqualTo("user");
            assertThat(event.getMessageKey()).isEqualTo(event.getAggregateId().toString());
            assertThat(outboxPayload(event).path("correlation_id").asText()).isEqualTo(issued.reference().toString());
        });
        KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
        var publisher = new OutboxEventPublisher(delivery, kafka);
        for (var event : events) {
            retryAfterBrokerFailure(event, kafka, publisher);
        }
        assertThat(alerts(issued.reference())).hasSize(3);
        assertThat(countOutboxEvents(owner.getId(), "ADMIN_MFA_EMERGENCY_USED")).isEqualTo(1);
    }

    private void retryAfterBrokerFailure(OutboxEvent event, KafkaTemplate<String, String> kafka,
                                        OutboxEventPublisher publisher) {
        UUID lease = UUID.randomUUID();
        jdbc.update("UPDATE outbox_events SET status = 'IN_PROGRESS', lease_token = ?,"
                + " lease_until = DATE_ADD(UTC_TIMESTAMP(6), INTERVAL 5 MINUTE) WHERE outbox_id = ?",
                lease.toString(), event.getOutboxId().toString());
        var claim = new OutboxClaim(event.getOutboxId(), event.getEventId(), event.getDestinationTopic(), event.getMessageKey(),
                event.getPayload(), lease);
        when(kafka.send(org.mockito.ArgumentMatchers.<ProducerRecord<String, String>>any()))
                .thenReturn(CompletableFuture.failedFuture(new IllegalStateException("Injected broker unavailable")));
        publisher.publish(claim);
        var failed = outbox.findById(event.getOutboxId()).orElseThrow();
        assertThat(failed.getStatus()).isEqualTo(OutboxStatus.PENDING);
        assertThat(failed.getAttempts()).isEqualTo(1);
        assertThat(failed.getPayload()).isEqualTo(event.getPayload());
        assertThat(failed.getEventId()).isEqualTo(event.getEventId());
        assertThat(failed.getPublishedAt()).isNull();
        jdbc.update("UPDATE outbox_events SET status = 'IN_PROGRESS', lease_token = ?,"
                + " lease_until = DATE_ADD(UTC_TIMESTAMP(6), INTERVAL 5 MINUTE) WHERE outbox_id = ?",
                lease.toString(), event.getOutboxId().toString());
        when(kafka.send(org.mockito.ArgumentMatchers.<ProducerRecord<String, String>>any()))
                .thenReturn(CompletableFuture.completedFuture(null));
        publisher.publish(claim);
        assertThat(outbox.findById(event.getOutboxId()).orElseThrow().getStatus()).isEqualTo(OutboxStatus.PUBLISHED);
        assertThat(outbox.findById(event.getOutboxId()).orElseThrow().getEventId()).isEqualTo(event.getEventId());
        assertThat(outbox.findById(event.getOutboxId()).orElseThrow().getPayload()).isEqualTo(event.getPayload());
    }
}
