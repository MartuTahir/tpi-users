package ar.edu.utn.frc.tup.p4.usersservice.auth;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.AdminEmergencyRecoveryService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.AuthService;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ClientContext;
import com.zaxxer.hikari.HikariDataSource;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.TotpService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.TokenService;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.CredentialService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.repositories.UserTotpRepository;
import ar.edu.utn.frc.tup.p4.usersservice.auth.twofactor.SecretCipher;
import ar.edu.utn.frc.tup.p4.usersservice.auth.twofactor.TotpGenerator;
import ar.edu.utn.frc.tup.p4.usersservice.auth.repositories.AdminEmergencyCodeRepository;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.TokenStore;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.DeviceHistoryStore;
import ar.edu.utn.frc.tup.p4.usersservice.config.CookieProperties;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.EphemeralTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.OutboxRepository;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import io.micrometer.core.instrument.MeterRegistry;
import ar.edu.utn.frc.tup.p4.usersservice.support.MutableClock;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.TermsVersionStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.TermsVersionRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.AopTestUtils;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Duration;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.never;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.argThat;

/** Real SQL issuance, expiry and audit boundaries for administrator recovery. */
@Import(AdminEmergencyRecoveryIT.TestClock.class)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.hikari.maximum-pool-size=2", "spring.datasource.hikari.connection-timeout=1000",
        "users.ratelimit.lockout.base=PT30S", "users.ratelimit.lockout.max=PT15M"})
class AdminEmergencyRecoveryIT extends AbstractIntegrationTest {

    private static final String SECRET = "installation-test-secret";
    private static final String HASH = new BCryptPasswordEncoder(4).encode(SECRET);
    private static final Instant START = Instant.parse("2026-10-16T12:00:00Z");
    private final List<UUID> created = new ArrayList<>();
    private static final HttpClient CLIENT = HttpClient.newHttpClient();
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String DEVICE = UUID.randomUUID().toString();
    @LocalServerPort int port;

    @TestConfiguration
    static class TestClock {
        @Bean
        @Primary
        MutableClock emergencyClock() {
            return new MutableClock(START);
        }
    }

    @DynamicPropertySource
    static void recoverySecret(DynamicPropertyRegistry registry) {
        registry.add("users.breakglass.secret-hash", () -> HASH);
    }

    @Autowired AdminEmergencyRecoveryService recovery;
    @Autowired UserRepository users;
    @Autowired TermsVersionRepository terms;
    @Autowired PasswordEncoder encoder;
    @Autowired JdbcTemplate jdbc;
    @MockitoSpyBean OutboxRepository outbox;
    @MockitoSpyBean AdminEmergencyCodeRepository codeStore;
    @MockitoSpyBean TokenStore sessions;
    @MockitoSpyBean EphemeralTokenService ephemeral;
    @Autowired MutableClock clock;
    @Autowired TotpService totp;
    @Autowired UserTotpRepository totps;
    @Autowired SecretCipher cipher;
    @MockitoSpyBean CredentialService credentials;
    @MockitoSpyBean TokenService signer;
    @Autowired MeterRegistry meters;
    @Autowired AuthService auth;
    @MockitoSpyBean HikariDataSource dataSource;
    @Autowired StringRedisTemplate redis;
    @MockitoSpyBean DeviceHistoryStore devices;
    @Autowired CookieProperties cookieProperties;

    @Test
    void bothEmergencyEntryPointsReachAdmissionWithoutHoldingAJdbcConnection() throws Exception {
        for (boolean contextual : List.of(false, true)) {
            User admin = account(Role.ADMIN, AccountStatus.ACTIVE);
            var issued = recovery.issue(admin.getId(), SECRET);
            String challenge = challenge(admin);
            doAnswer(invocation -> {
                assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
                assertThat(dataSource.getHikariPoolMXBean().getActiveConnections()).isZero();
                return invocation.callRealMethod();
            }).when(ephemeral).find("desafio:platform:" + challenge);
            doAnswer(invocation -> {
                assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
                assertThat(dataSource.getHikariPoolMXBean().getActiveConnections()).isEqualTo(1);
                return invocation.callRealMethod();
            }).when(codeStore).consume(eq(admin.getId()), any(), any());
            if (contextual) {
                auth.verifyTwoFactor(challenge, issued.code(), new ClientContext(null, null, DEVICE));
            } else {
                auth.verifyTwoFactor(challenge, issued.code());
            }
            assertThat(sessions.findSessions(admin.getId())).hasSize(1);
            if (contextual) {
                assertThat(devices.devicesOf(admin.getId(), Instant.now())).containsOnlyKeys(DEVICE);
                org.mockito.Mockito.verify(devices).record(eq(admin.getId()), eq(DEVICE), any(), any());
            }
        }
    }

    @AfterEach
    void retireFixtures() {
        reset(outbox, codeStore, sessions, ephemeral, credentials, signer, dataSource, devices);
        for (UUID id : created) {
            jdbc.update("UPDATE users SET deleted_at = CURRENT_TIMESTAMP, account_status = 'DEACTIVATED' WHERE id = ?",
                    id.toString());
        }
        clock.set(START);
    }

    private User account(Role role, AccountStatus status) {
        User user = User.create("Emergency", "Test", "em" + UUID.randomUUID() + "@utn.edu.ar",
                encoder.encode("validpassword1"), role,
                terms.findByStatusAndDeletedAtIsNull(TermsVersionStatus.ACTIVE).orElseThrow().getVersionCode());
        user.forceStatusForTest(status);
        users.saveAndFlush(user);
        created.add(user.getId());
        return user;
    }

    @Test
    void issuesOnlyAHashAndCommitsItsAuditWithAnExactFifteenMinuteLifetime() {
        User admin = account(Role.ADMIN, AccountStatus.ACTIVE);
        var issued = recovery.issue(admin.getId(), SECRET);

        assertThat(issued.expiresAt()).isEqualTo(START.plus(Duration.ofMinutes(15)));
        assertThat(issued.code()).matches("EM-[2-9A-HJKMNP-Z]{5}(-[2-9A-HJKMNP-Z]{5}){3}");
        assertThat(issued.toString()).doesNotContain(issued.code(), SECRET);
        String hash = jdbc.queryForObject("SELECT code_hash FROM admin_emergency_code WHERE id = ?", String.class,
                issued.reference().toString());
        assertThat(hash).matches("[0-9a-f]{64}").doesNotContain(issued.code().replace("-", ""));
        assertThat(outbox.findAll()).filteredOn(e -> admin.getId().equals(e.getAggregateId()))
                .anySatisfy(e -> assertThat(e.getEventType()).isEqualTo("ADMIN_MFA_EMERGENCY_ISSUED"))
                .allSatisfy(e -> assertThat(e.getPayload()).doesNotContain(issued.code(), hash, SECRET));
    }

    @Test
    void deniesAnInvalidInstallationSecretWithoutIssuingAnything() {
        User admin = account(Role.ADMIN, AccountStatus.ACTIVE);
        assertThatThrownBy(() -> recovery.issue(admin.getId(), "wrong")).isInstanceOf(SecurityException.class);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM admin_emergency_code WHERE user_id = ?", Long.class,
                admin.getId().toString())).isZero();
        assertThat(countOutboxEvents(admin.getId(), "ADMIN_MFA_EMERGENCY_REJECTED")).isEqualTo(1);
    }

    @Test
    void refusesNonAdminsPendingDeletedAndUnknownAccounts() {
        User student = account(Role.STUDENT, AccountStatus.ACTIVE);
        User pending = account(Role.ADMIN, AccountStatus.PENDING_EMAIL);
        User deleted = account(Role.ADMIN, AccountStatus.ACTIVE);
        jdbc.update("UPDATE users SET deleted_at = CURRENT_TIMESTAMP WHERE id = ?", deleted.getId().toString());
        for (UUID id : List.of(student.getId(), pending.getId(), deleted.getId(), UUID.randomUUID())) {
            assertThatThrownBy(() -> recovery.issue(id, SECRET)).isInstanceOf(SecurityException.class);
        }
    }

    @Test
    void reissuanceRetiresEveryPreviousOutstandingCode() {
        User admin = account(Role.ADMIN, AccountStatus.ACTIVE);
        var first = recovery.issue(admin.getId(), SECRET);
        var second = recovery.issue(admin.getId(), SECRET);
        assertThat(second.code()).isNotEqualTo(first.code());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM admin_emergency_code WHERE user_id = ?"
                + " AND used_at IS NULL AND retired_at IS NULL", Long.class, admin.getId().toString())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT retired_at IS NOT NULL FROM admin_emergency_code WHERE id = ?",
                Boolean.class, first.reference().toString())).isTrue();
    }

    private HttpResponse<String> post(String path, String body) throws Exception {
        return CLIENT.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/users/public/platform/" + path))
                .header("Cookie", "fu_did=" + DEVICE)
                .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body)).build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private String challenge(User user) throws Exception {
        var response = post("login", "{\"email\":\"" + user.getEmail() + "\",\"password\":\"validpassword1\"}");
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().allValues("Set-Cookie")).isEmpty();
        return JSON.readTree(response.body()).get("challenge_id").asText();
    }

    private HttpResponse<String> verify(String challenge, String code) throws Exception {
        return post("2fa/verify", "{\"challenge_id\":\"" + challenge + "\",\"code\":\"" + code + "\"}");
    }

    private void invalid(HttpResponse<String> response) throws Exception {
        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(value ->
                assertThat(value).startsWith("application/problem+json"));
        var body = JSON.readTree(response.body());
        assertThat(body.get("type").asText()).endsWith("invalid-code");
        assertThat(body.path("code").asText()).isEqualTo("USERS_INVALID_CODE");
        assertThat(body.path("params").isObject()).isTrue();
        assertThat(body.path("errors").isArray()).isTrue();
        assertThat(Instant.parse(body.path("timestamp").asText())).isNotNull();
        assertThat(response.headers().allValues("Set-Cookie")).isEmpty();
    }

    @Test
    void consumesOnlyAfterPasswordAndCommitsSafeRecipientIntentBeforeReturningNormalCookies() throws Exception {
        User admin = account(Role.ADMIN, AccountStatus.ACTIVE);
        User recipient = account(Role.ADMIN, AccountStatus.ACTIVE);
        User pending = account(Role.ADMIN, AccountStatus.PENDING_EMAIL);
        User deactivated = account(Role.ADMIN, AccountStatus.DEACTIVATED);
        User deleted = account(Role.ADMIN, AccountStatus.ACTIVE);
        User student = account(Role.STUDENT, AccountStatus.ACTIVE);
        jdbc.update("UPDATE users SET deleted_at = CURRENT_TIMESTAMP WHERE id = ?", deleted.getId().toString());
        var issued = recovery.issue(admin.getId(), SECRET);
        invalid(verify(UUID.randomUUID().toString(), issued.code()));
        assertThat(post("login", "{\"email\":\"" + admin.getEmail() + "\",\"password\":\"wrong\"}").statusCode())
                .isEqualTo(401);
        assertThat(sessions.findSessions(admin.getId())).isEmpty();
        assertThat(devices.devicesOf(admin.getId(), Instant.now())).isEmpty();
        var response = verify(challenge(admin), issued.code());
        assertThat(response.statusCode()).isEqualTo(200);
        assertSessionCookies(response);
        assertThat(sessions.findSessions(admin.getId())).hasSize(1);
        assertThat(devices.devicesOf(admin.getId(), Instant.now())).containsOnlyKeys(DEVICE);
        org.mockito.Mockito.verify(devices).record(eq(admin.getId()), eq(DEVICE), any(), any());
        assertThat(jdbc.queryForObject("SELECT used_at IS NOT NULL FROM admin_emergency_code WHERE id = ?",
                Boolean.class, issued.reference().toString())).isTrue();
        var event = findOutboxEvent(admin.getId(), "ADMIN_MFA_EMERGENCY_USED");
        assertThat(event.getPayload()).contains(recipient.getId().toString(), "DELIVERY_DISABLED")
                .doesNotContain(issued.code(), SECRET, pending.getId().toString(), deactivated.getId().toString(),
                        deleted.getId().toString(), student.getId().toString());
        assertThat(outboxPayload(event).path("recipient_ids")).noneSatisfy(id ->
                assertThat(id.asText()).isEqualTo(admin.getId().toString()));
        invalid(verify(challenge(admin), issued.code()));
        assertThat(countOutboxEvents(admin.getId(), "ADMIN_MFA_EMERGENCY_USED")).isEqualTo(1);
        assertThat(outbox.findAll()).noneSatisfy(e -> {
            assertThat(e.getEventType()).isEqualTo("EMAIL_ADMIN_MFA_EMERGENCY_USED");
            assertThat(e.getPayload()).contains(issued.reference().toString());
        });
    }

    @Test
    void expiryIsExclusiveAndUsesServerTime() throws Exception {
        for (Duration elapsed : List.of(Duration.ofMinutes(15).minusMillis(1), Duration.ofMinutes(15),
                Duration.ofMinutes(15).plusMillis(1))) {
            clock.set(START);
            User admin = account(Role.ADMIN, AccountStatus.ACTIVE);
            var issued = recovery.issue(admin.getId(), SECRET);
            clock.advance(elapsed);
            var response = verify(challenge(admin), issued.code());
            if (elapsed.compareTo(Duration.ofMinutes(15)) < 0) {
                assertThat(response.statusCode()).isEqualTo(200);
            } else {
                invalid(response);
            }
        }
    }

    @Test
    void wrongOwnerRetiredCodesAndChangedEligibilityFailUniformly() throws Exception {
        User admin = account(Role.ADMIN, AccountStatus.ACTIVE);
        User other = account(Role.ADMIN, AccountStatus.ACTIVE);
        var first = recovery.issue(admin.getId(), SECRET);
        invalid(verify(challenge(other), first.code()));
        assertThat(sessions.findSessions(other.getId())).isEmpty();
        assertThat(devices.devicesOf(other.getId(), Instant.now())).isEmpty();
        var next = recovery.issue(admin.getId(), SECRET);
        invalid(verify(challenge(admin), first.code()));
        String challenge = challenge(admin);
        jdbc.update("UPDATE users SET account_status = 'DEACTIVATED' WHERE id = ?", admin.getId().toString());
        invalid(verify(challenge, next.code()));
        assertThat(countOutboxEvents(admin.getId(), "ADMIN_MFA_EMERGENCY_USED")).isZero();
        assertThat(countOutboxEvents(admin.getId(), "ADMIN_MFA_EMERGENCY_REJECTED")).isEqualTo(2);
    }

    @Test
    void mandatoryAuditFailureRollsBackUseAndFailsClosedThenAllowsAFreshPasswordChallenge() throws Exception {
        User admin = account(Role.ADMIN, AccountStatus.ACTIVE);
        var issued = recovery.issue(admin.getId(), SECRET);
        doThrow(new IllegalStateException("Injected mandatory-audit failure")).when(outbox)
                .save(argThat(event -> event.getEventType().equals("ADMIN_MFA_EMERGENCY_USED")));
        String challenge = challenge(admin);
        var response = verify(challenge, issued.code());
        assertThat(response.statusCode()).isEqualTo(500);
        assertThat(response.headers().allValues("Set-Cookie")).isEmpty();
        assertThat(sessions.findSessions(admin.getId())).isEmpty();
        assertThat(devices.devicesOf(admin.getId(), Instant.now())).isEmpty();
        org.mockito.Mockito.verify(devices, never()).record(eq(admin.getId()), any(), any(), any());
        assertThat(jdbc.queryForObject("SELECT used_at IS NULL FROM admin_emergency_code WHERE id = ?",
                Boolean.class, issued.reference().toString())).isTrue();
        assertThat(countOutboxEvents(admin.getId(), "ADMIN_MFA_EMERGENCY_USED")).isZero();
        assertThat(countOutboxEvents(admin.getId(), "ADMIN_MFA_EMERGENCY_REJECTED")).isEqualTo(1);
        assertThat(ephemeral.find("desafio:platform:" + challenge)).isEmpty();
        invalid(verify(challenge, issued.code()));
        org.mockito.Mockito.verify(sessions, never()).clearRateLimit("totp-login", admin.getId().toString());
        reset(outbox);
        assertThat(verify(challenge(admin), issued.code()).statusCode()).isEqualTo(200);
    }

    @Test
    void jdbcCommitFailureLeavesNoSessionOrUseEvidenceAndRequiresFreshPasswordProof() throws Exception {
        User admin = account(Role.ADMIN, AccountStatus.ACTIVE);
        var issued = recovery.issue(admin.getId(), SECRET);
        String challenge = challenge(admin);
        AtomicBoolean armed = new AtomicBoolean();
        AtomicBoolean failed = new AtomicBoolean();
        doAnswer(invocation -> {
            Connection connection = spy((Connection) invocation.callRealMethod());
            doAnswer(commit -> {
                if (armed.compareAndSet(true, false)) {
                    failed.set(true);
                    throw new SQLException("Injected JDBC commit failure before server commit");
                }
                return commit.callRealMethod();
            }).when(connection).commit();
            return connection;
        }).when(dataSource).getConnection();
        doAnswer(invocation -> {
            Object result = invocation.callRealMethod();
            armed.set(true);
            return result;
        }).when(codeStore).consume(eq(admin.getId()), any(), any());
        var response = verify(challenge, issued.code());
        assertThat(failed).isTrue();
        assertThat(response.statusCode()).isEqualTo(500);
        assertThat(response.headers().allValues("Set-Cookie")).isEmpty();
        assertThat(sessions.findSessions(admin.getId())).isEmpty();
        org.mockito.Mockito.verify(devices, never()).record(eq(admin.getId()), any(), any(), any());
        assertThat(jdbc.queryForObject("SELECT used_at IS NULL FROM admin_emergency_code WHERE id = ?",
                Boolean.class, issued.reference().toString())).isTrue();
        assertThat(countOutboxEvents(admin.getId(), "ADMIN_MFA_EMERGENCY_USED")).isZero();
        assertThat(ephemeral.find("desafio:platform:" + challenge)).isEmpty();
        assertThat(redis.opsForValue().get("ratelimit:totp-login:" + admin.getId())).isEqualTo("1");
        org.mockito.Mockito.verify(sessions, never()).clearRateLimit("totp-login", admin.getId().toString());
        reset(codeStore, dataSource);
        invalid(verify(challenge, issued.code()));
        assertThat(verify(challenge(admin), issued.code()).statusCode()).isEqualTo(200);
        assertThat(redis.hasKey("ratelimit:totp-login:" + admin.getId())).isFalse();
    }

    @Test
    void sqlCommitBoundaryFailureRollsBackCodeAndAuditWithoutCreatingASession() throws Exception {
        User admin = account(Role.ADMIN, AccountStatus.ACTIVE);
        var issued = recovery.issue(admin.getId(), SECRET);
        doAnswer(invocation -> {
            Object result = invocation.callRealMethod();
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void beforeCommit(boolean readOnly) {
                    throw new IllegalStateException("Injected SQL pre-commit failure");
                }
            });
            return result;
        }).when(codeStore).consume(eq(admin.getId()), any(), any());
        var response = verify(challenge(admin), issued.code());
        assertThat(response.statusCode()).isEqualTo(500);
        assertThat(response.headers().allValues("Set-Cookie")).isEmpty();
        assertThat(sessions.findSessions(admin.getId())).isEmpty();
        assertThat(jdbc.queryForObject("SELECT used_at IS NULL FROM admin_emergency_code WHERE id = ?",
                Boolean.class, issued.reference().toString())).isTrue();
        assertThat(countOutboxEvents(admin.getId(), "ADMIN_MFA_EMERGENCY_USED")).isZero();
    }

    @Test
    void sessionFailureAfterCommitBurnsTheCodeAndPreservesMandatoryEvidence() throws Exception {
        User admin = account(Role.ADMIN, AccountStatus.ACTIVE);
        var issued = recovery.issue(admin.getId(), SECRET);
        doThrow(new IllegalStateException("Injected Redis session failure"))
                .when(sessions).saveSession(eq(admin.getId()), any(TokenStore.SessionData.class), any());
        var response = verify(challenge(admin), issued.code());
        assertThat(response.statusCode()).isEqualTo(500);
        assertThat(response.headers().allValues("Set-Cookie")).isEmpty();
        assertThat(countOutboxEvents(admin.getId(), "ADMIN_MFA_EMERGENCY_USED")).isEqualTo(1);
        assertThat(sessions.findSessions(admin.getId())).isEmpty();
        org.mockito.Mockito.verify(devices, never()).record(eq(admin.getId()), any(), any(), any());
        assertThat(jdbc.queryForObject("SELECT used_at IS NOT NULL FROM admin_emergency_code WHERE id = ?",
                Boolean.class, issued.reference().toString())).isTrue();
        invalid(verify(challenge(admin), issued.code()));
    }

    @Test
    void redisChallengeFailureRollsBackConsumptionAndCreatesNoSession() throws Exception {
        User admin = account(Role.ADMIN, AccountStatus.ACTIVE);
        var issued = recovery.issue(admin.getId(), SECRET);
        String challenge = challenge(admin);
        doThrow(new IllegalStateException("Injected Redis challenge failure"))
                .when(ephemeral).consume("desafio:platform:" + challenge);
        var response = verify(challenge, issued.code());
        assertThat(response.statusCode()).isEqualTo(500);
        assertThat(response.headers().allValues("Set-Cookie")).isEmpty();
        assertThat(sessions.findSessions(admin.getId())).isEmpty();
        assertThat(jdbc.queryForObject("SELECT used_at IS NULL FROM admin_emergency_code WHERE id = ?",
                Boolean.class, issued.reference().toString())).isTrue();
    }

    @Test
    void concurrentSameAndDifferentPasswordChallengesCreateExactlyOneSessionAndUseEvent() throws Exception {
        for (boolean sameChallenge : List.of(true, false)) {
            User admin = account(Role.ADMIN, AccountStatus.ACTIVE);
            var issued = recovery.issue(admin.getId(), SECRET);
            String first = challenge(admin);
            String second = sameChallenge ? first : challenge(admin);
            CountDownLatch admission = new CountDownLatch(2);
            doAnswer(invocation -> {
                assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
                admission.countDown();
                assertThat(admission.await(5, TimeUnit.SECONDS)).isTrue();
                return invocation.callRealMethod();
            }).when(ephemeral).find(argThat(key -> key.equals("desafio:platform:" + first)
                    || key.equals("desafio:platform:" + second)));
            CountDownLatch start = new CountDownLatch(1);
            try (var pool = Executors.newFixedThreadPool(2)) {
                var a = pool.submit(() -> { start.await(); return verify(first, issued.code()).statusCode(); });
                var b = pool.submit(() -> { start.await(); return verify(second, issued.code()).statusCode(); });
                start.countDown();
                assertThat(List.of(a.get(), b.get())).containsExactlyInAnyOrder(200, 400);
            }
            assertThat(sessions.findSessions(admin.getId())).hasSize(1);
            assertThat(countOutboxEvents(admin.getId(), "ADMIN_MFA_EMERGENCY_USED")).isEqualTo(1);
            assertThat(devices.devicesOf(admin.getId(), Instant.now())).containsOnlyKeys(DEVICE);
            org.mockito.Mockito.verify(devices).record(eq(admin.getId()), eq(DEVICE), any(), any());
        }
    }

    @Test
    void issuanceAuditFailurePreservesTheOldCodeAndRecordsTheRejectedOperation() {
        User admin = account(Role.ADMIN, AccountStatus.ACTIVE);
        var first = recovery.issue(admin.getId(), SECRET);
        doThrow(new IllegalStateException("Injected issuance-audit failure")).when(outbox)
                .save(argThat(event -> event.getEventType().equals("ADMIN_MFA_EMERGENCY_ISSUED")));
        assertThatThrownBy(() -> recovery.issue(admin.getId(), SECRET)).isInstanceOf(IllegalStateException.class);
        assertThat(jdbc.queryForObject("SELECT retired_at IS NULL FROM admin_emergency_code WHERE id = ?",
                Boolean.class, first.reference().toString())).isTrue();
        assertThat(countOutboxEvents(admin.getId(), "ADMIN_MFA_EMERGENCY_ISSUED")).isEqualTo(1);
        assertThat(countOutboxEvents(admin.getId(), "ADMIN_MFA_EMERGENCY_REJECTED")).isEqualTo(1);
    }

    @Test
    void concurrentIssuanceLeavesExactlyOneUsableCode() throws Exception {
        User admin = account(Role.ADMIN, AccountStatus.ACTIVE);
        CountDownLatch start = new CountDownLatch(1);
        AdminEmergencyRecoveryService.Issued first;
        AdminEmergencyRecoveryService.Issued second;
        try (var pool = Executors.newFixedThreadPool(2)) {
            var a = pool.submit(() -> { start.await(); return recovery.issue(admin.getId(), SECRET); });
            var b = pool.submit(() -> { start.await(); return recovery.issue(admin.getId(), SECRET); });
            start.countDown();
            first = a.get();
            second = b.get();
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM admin_emergency_code WHERE user_id = ?"
                + " AND used_at IS NULL AND retired_at IS NULL", Long.class, admin.getId().toString())).isEqualTo(1);
        assertThat(List.of(verify(challenge(admin), first.code()).statusCode(),
                verify(challenge(admin), second.code()).statusCode())).containsExactlyInAnyOrder(200, 400);
    }

    @Test
    void reissuanceRacingConsumptionNeverResurrectsTheOldCode() throws Exception {
        User admin = account(Role.ADMIN, AccountStatus.ACTIVE);
        var old = recovery.issue(admin.getId(), SECRET);
        String challenge = challenge(admin);
        CountDownLatch start = new CountDownLatch(1);
        AdminEmergencyRecoveryService.Issued next;
        try (var pool = Executors.newFixedThreadPool(2)) {
            var use = pool.submit(() -> { start.await(); return verify(challenge, old.code()).statusCode(); });
            var issue = pool.submit(() -> { start.await(); return recovery.issue(admin.getId(), SECRET); });
            start.countDown();
            assertThat(use.get()).isIn(200, 400);
            next = issue.get();
        }
        invalid(verify(challenge(admin), old.code()));
        assertThat(verify(challenge(admin), next.code()).statusCode()).isEqualTo(200);
    }

    @Test
    void attemptsUseTheExistingLoginFactorBudgetAndEmitCredentialFreeRejections() throws Exception {
        User admin = account(Role.ADMIN, AccountStatus.ACTIVE);
        var issued = recovery.issue(admin.getId(), SECRET);
        String challenge = challenge(admin);
        String wrong = "EM-22222-22222-22222-22222";
        for (int attempt = 0; attempt < 5; attempt++) {
            invalid(verify(challenge, wrong));
            assertThat(redis.opsForValue().get("ratelimit:totp-login:" + admin.getId())).isEqualTo("" + (attempt + 1));
        }
        assertThat(countOutboxEvents(admin.getId(), "ADMIN_MFA_EMERGENCY_REJECTED")).isEqualTo(5);
        long before = totalOutboxEvents();
        double rejected = transientRejections("LOGIN_BUDGET_REJECTED");
        for (int attempt = 0; attempt < 12; attempt++) {
            var limited = verify(challenge, attempt % 2 == 0 ? wrong : issued.code());
            assertThat(limited.statusCode()).isEqualTo(429);
            assertThat(JSON.readTree(limited.body()).path("type").asText()).endsWith("too-many-attempts");
            assertThat(limited.headers().allValues("Set-Cookie")).isEmpty();
        }
        assertThat(totalOutboxEvents()).isEqualTo(before);
        assertThat(transientRejections("LOGIN_BUDGET_REJECTED")).isEqualTo(rejected + 12);
        assertThat(countOutboxEvents(admin.getId(), "ADMIN_MFA_EMERGENCY_USED")).isZero();
        assertThat(sessions.findSessions(admin.getId())).isEmpty();
        org.mockito.Mockito.verify(sessions, never()).clearRateLimit("totp-login", admin.getId().toString());
    }

    @Test
    void concurrentWrongGuessesAtomicallyAdmitOnlyFiveDurableRejections() throws Exception {
        User admin = account(Role.ADMIN, AccountStatus.ACTIVE);
        recovery.issue(admin.getId(), SECRET);
        String challenge = challenge(admin);
        long before = totalOutboxEvents();
        double rejected = transientRejections("LOGIN_BUDGET_REJECTED");
        CountDownLatch start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(24)) {
            var calls = new ArrayList<java.util.concurrent.Future<Integer>>();
            for (int index = 0; index < 24; index++) {
                calls.add(pool.submit(() -> {
                    start.await();
                    return verify(challenge, "EM-22222-22222-22222-22222").statusCode();
                }));
            }
            start.countDown();
            var statuses = new ArrayList<Integer>();
            for (var call : calls) {
                statuses.add(call.get(15, TimeUnit.SECONDS));
            }
            assertThat(statuses).filteredOn(status -> status == 400).hasSize(5);
            assertThat(statuses).filteredOn(status -> status == 429).hasSize(19);
        }
        assertThat(totalOutboxEvents()).isEqualTo(before + 5);
        assertThat(countOutboxEvents(admin.getId(), "ADMIN_MFA_EMERGENCY_REJECTED")).isEqualTo(5);
        assertThat(transientRejections("LOGIN_BUDGET_REJECTED")).isEqualTo(rejected + 19);
        assertThat(sessions.findSessions(admin.getId())).isEmpty();
        assertThat(countOutboxEvents(admin.getId(), "ADMIN_MFA_EMERGENCY_USED")).isZero();
        assertThat(devices.devicesOf(admin.getId(), Instant.now())).isEmpty();
        org.mockito.Mockito.verify(devices, never()).record(eq(admin.getId()), any(), any(), any());
        org.mockito.Mockito.verify(sessions, never()).clearRateLimit("totp-login", admin.getId().toString());
    }

    private double transientRejections(String reason) {
        var counter = meters.find("users.auth.emergency.rejections").tag("reason", reason).counter();
        return counter == null ? 0 : counter.count();
    }

    @Test
    void repeatedUnknownChallengesDoNotGrowTheOutboxOrLockOutLegitimateRecovery() throws Exception {
        User admin = account(Role.ADMIN, AccountStatus.ACTIVE);
        var issued = recovery.issue(admin.getId(), SECRET);
        String validChallenge = challenge(admin);
        String repeated = UUID.randomUUID().toString();
        long before = totalOutboxEvents();
        double rejected = transientRejections("MISSING_PASSWORD_CHALLENGE");
        for (int attempt = 0; attempt < 32; attempt++) {
            invalid(verify(attempt % 2 == 0 ? repeated : UUID.randomUUID().toString(), issued.code()));
        }
        assertThat(totalOutboxEvents()).isEqualTo(before);
        assertThat(transientRejections("MISSING_PASSWORD_CHALLENGE")).isEqualTo(rejected + 32);
        assertThat(meters.find("users.auth.emergency.rejections").counters()).hasSize(4).allSatisfy(counter ->
                assertThat(counter.getId().getTags()).hasSize(1).allSatisfy(tag -> assertThat(tag.getKey()).isEqualTo("reason")));
        assertThat(verify(validChallenge, issued.code()).statusCode()).isEqualTo(200);
        assertThat(countOutboxEvents(admin.getId(), "ADMIN_MFA_EMERGENCY_ISSUED")).isEqualTo(1);
        assertThat(countOutboxEvents(admin.getId(), "ADMIN_MFA_EMERGENCY_USED")).isEqualTo(1);
    }

    @Test
    void unknownChallengeRejectionDoesNotDependOnAuditPersistence() throws Exception {
        long before = totalOutboxEvents();
        doThrow(new IllegalStateException("Injected outbox failure")).when(outbox).save(any());
        invalid(verify(UUID.randomUUID().toString(), "EM-22222-22222-22222-22222"));
        assertThat(totalOutboxEvents()).isEqualTo(before);
    }

    @Test
    void rejectionPersistenceFailurePreservesTheInvalidCodeErrorAndUnspentCredential() throws Exception {
        User admin = account(Role.ADMIN, AccountStatus.ACTIVE);
        var issued = recovery.issue(admin.getId(), SECRET);
        String challenge = challenge(admin);
        doThrow(new IllegalStateException("Injected rejection-audit failure")).when(outbox)
                .save(argThat(event -> event.getEventType().equals("ADMIN_MFA_EMERGENCY_REJECTED")));
        assertThatThrownBy(() -> recovery.consume(challenge, "EM-22222-22222-22222-22222"))
                .isInstanceOf(ApiException.class).satisfies(exception -> {
                    assertThat(((ApiException) exception).getStatus().value()).isEqualTo(400);
                    assertThat(exception.getSuppressed()).hasSize(1);
                });
        assertThat(jdbc.queryForObject("SELECT used_at IS NULL FROM admin_emergency_code WHERE id = ?",
                Boolean.class, issued.reference().toString())).isTrue();
        assertThat(sessions.findSessions(admin.getId())).isEmpty();
        reset(outbox);
        assertThat(verify(challenge, issued.code()).statusCode()).isEqualTo(200);
    }

    @Test
    void recoveryPreservesTotpOrdinaryCodesAndExistingSessionsAndCannotAuthorizeManagement() throws Exception {
        User admin = account(Role.ADMIN, AccountStatus.ACTIVE);
        totp.setup(admin.getId(), "validpassword1");
        byte[] secret = cipher.decrypt(admin.getId(), totps.findByUserIdAndDisabledAtIsNull(admin.getId()).orElseThrow().sealed());
        var ordinary = totp.confirm(admin.getId(), TotpGenerator.code(secret, TotpGenerator.step(clock.instant())));
        java.util.Arrays.fill(secret, (byte) 0);
        var before = totp.status(admin.getId());
        clock.advance(Duration.ofSeconds(TotpGenerator.PERIOD_SECONDS));
        assertThat(verify(challenge(admin), ordinary.getFirst()).statusCode()).isEqualTo(200);
        var oldSession = sessions.findSessions(admin.getId()).getFirst();
        var issued = recovery.issue(admin.getId(), SECRET);
        assertThatThrownBy(() -> totp.disable(admin.getId(), "validpassword1", issued.code())).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> totp.regenerateRecoveryCodes(admin.getId(), issued.code())).isInstanceOf(RuntimeException.class);
        assertThat(verify(challenge(admin), issued.code().toLowerCase().replace("-", " ")).statusCode()).isEqualTo(200);
        assertThat(sessions.findSessions(admin.getId())).hasSize(2).contains(oldSession);
        assertThat(totp.status(admin.getId()).enabled()).isTrue();
        assertThat(totp.status(admin.getId()).recoveryCodesRemaining()).isEqualTo(before.recoveryCodesRemaining() - 1);
    }

    @Test
    void deletionAndRoleChangesAfterThePasswordChallengePreventUse() throws Exception {
        for (String change : List.of("deleted_at = CURRENT_TIMESTAMP", "role = 'STUDENT'")) {
            User admin = account(Role.ADMIN, AccountStatus.ACTIVE);
            var issued = recovery.issue(admin.getId(), SECRET);
            String challenge = challenge(admin);
            jdbc.update("UPDATE users SET " + change + " WHERE id = ?", admin.getId().toString());
            invalid(verify(challenge, issued.code()));
            assertThat(countOutboxEvents(admin.getId(), "ADMIN_MFA_EMERGENCY_USED")).isZero();
        }
    }

    @Test
    void aSuspensionAfterThePasswordChallengeIsNamedAndLeavesTheCodeUnused() throws Exception {
        User admin = account(Role.ADMIN, AccountStatus.ACTIVE);
        var issued = recovery.issue(admin.getId(), SECRET);
        String challenge = challenge(admin);
        jdbc.update("UPDATE users SET account_status = 'SUSPENDED' WHERE id = ?", admin.getId().toString());

        var response = verify(challenge, issued.code());
        assertThat(response.statusCode()).isEqualTo(403);
        assertThat(JSON.readTree(response.body()).get("type").asText()).endsWith("account-suspended");
        assertThat(response.headers().allValues("Set-Cookie")).isEmpty();
        assertThat(countOutboxEvents(admin.getId(), "ADMIN_MFA_EMERGENCY_USED")).isZero();

        // Refused before the durable consumption: once reactivated, the same code still works.
        jdbc.update("UPDATE users SET account_status = 'ACTIVE' WHERE id = ?", admin.getId().toString());
        assertThat(verify(challenge(admin), issued.code()).statusCode()).isEqualTo(200);
    }

    @Test
    void noEligibleRecipientsDoesNotPreventRecoveryAndIsExplicitInTheAudit() throws Exception {
        User admin = account(Role.ADMIN, AccountStatus.ACTIVE);
        doReturn(List.of()).when(AopTestUtils.<CredentialService>getUltimateTargetObject(credentials))
                .emergencyAlertRecipients(admin.getId(), admin.getOrganizationId());
        var issued = recovery.issue(admin.getId(), SECRET);
        assertThat(verify(challenge(admin), issued.code()).statusCode()).isEqualTo(200);
        var payload = outboxPayload(findOutboxEvent(admin.getId(), "ADMIN_MFA_EMERGENCY_USED"));
        assertThat(payload.path("recipient_ids").isEmpty()).isTrue();
        assertThat(payload.path("alert_status").asText()).isEqualTo("NO_ELIGIBLE_RECIPIENTS");
    }

    @Test
    void signingFailureReturnsNoCredentialsAndCannotResurrectTheCommittedCode() throws Exception {
        User admin = account(Role.ADMIN, AccountStatus.ACTIVE);
        var issued = recovery.issue(admin.getId(), SECRET);
        doThrow(new IllegalStateException("Injected signing failure")).when(signer).signPersonToken(any());
        var response = verify(challenge(admin), issued.code());
        assertThat(response.statusCode()).isEqualTo(500);
        assertThat(response.headers().allValues("Set-Cookie")).isEmpty();
        assertThat(countOutboxEvents(admin.getId(), "ADMIN_MFA_EMERGENCY_USED")).isEqualTo(1);
        assertThat(devices.devicesOf(admin.getId(), Instant.now())).isEmpty();
        org.mockito.Mockito.verify(devices, never()).record(eq(admin.getId()), any(), any(), any());
        invalid(verify(challenge(admin), issued.code()));
    }

    @Test
    void deviceHistoryFailureDoesNotUndoAuditedRecoveryOrPreventItsSession() throws Exception {
        User admin = account(Role.ADMIN, AccountStatus.ACTIVE);
        var issued = recovery.issue(admin.getId(), SECRET);
        doThrow(new IllegalStateException("Injected device-history failure"))
                .when(devices).record(eq(admin.getId()), eq(DEVICE), any(), any());
        assertSessionCookies(verify(challenge(admin), issued.code()));
        assertThat(sessions.findSessions(admin.getId())).hasSize(1);
        assertThat(devices.devicesOf(admin.getId(), Instant.now())).isEmpty();
        assertThat(countOutboxEvents(admin.getId(), "ADMIN_MFA_EMERGENCY_USED")).isEqualTo(1);
        invalid(verify(challenge(admin), issued.code()));
        assertThat(sessions.findSessions(admin.getId())).hasSize(1);
    }

    @Test
    void loginCompletionSqlFailureCannotReuseTheCommittedFactorOrRecordADevice() throws Exception {
        User admin = account(Role.ADMIN, AccountStatus.ACTIVE);
        var issued = recovery.issue(admin.getId(), SECRET);
        doThrow(new IllegalStateException("Injected login-completion SQL failure"))
                .when(AopTestUtils.<CredentialService>getUltimateTargetObject(credentials)).recordLogin(admin.getId());
        var response = verify(challenge(admin), issued.code());
        assertThat(response.statusCode()).isEqualTo(500);
        assertThat(response.headers().allValues("Set-Cookie")).isEmpty();
        assertThat(countOutboxEvents(admin.getId(), "ADMIN_MFA_EMERGENCY_USED")).isEqualTo(1);
        assertThat(sessions.findSessions(admin.getId())).isEmpty();
        assertThat(devices.devicesOf(admin.getId(), Instant.now())).isEmpty();
        org.mockito.Mockito.verify(devices, never()).record(eq(admin.getId()), any(), any(), any());
        reset(credentials);
        invalid(verify(challenge(admin), issued.code()));
    }

    private void assertSessionCookies(HttpResponse<String> response) throws Exception {
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(JSON.readTree(response.body()).fieldNames()).toIterable().containsExactlyInAnyOrder("expires_in", "trusted_device");
        assertThat(response.headers().allValues("Set-Cookie")).hasSize(3)
                .anyMatch(cookie -> cookie.startsWith("fu_pat=") && cookie.contains("Path=/;"))
                .anyMatch(cookie -> cookie.startsWith("fu_prt=") && cookie.contains("Path=/api/users/;"))
                .anyMatch(cookie -> cookie.startsWith("fu_did=" + DEVICE + ";") && cookie.contains("Path=/api/;"))
                .allSatisfy(cookie -> {
                    assertThat(cookie).contains("HttpOnly", "SameSite=Strict", "Max-Age=");
                    assertThat(cookie.contains("Secure")).isEqualTo(cookieProperties.secure());
                });
    }

    @Test
    void challengeLookupFailureFailsClosedWithBoundedTelemetryAndNoOutboxWrite() throws Exception {
        User admin = account(Role.ADMIN, AccountStatus.ACTIVE);
        var issued = recovery.issue(admin.getId(), SECRET);
        String challenge = challenge(admin);
        long before = totalOutboxEvents();
        double rejected = transientRejections("CHALLENGE_LOOKUP_FAILURE");
        doThrow(new IllegalStateException("Injected Redis lookup failure")).when(ephemeral)
                .find("desafio:platform:" + challenge);
        var response = verify(challenge, issued.code());
        assertThat(response.statusCode()).isEqualTo(500);
        assertThat(response.headers().allValues("Set-Cookie")).isEmpty();
        assertThat(sessions.findSessions(admin.getId())).isEmpty();
        assertThat(totalOutboxEvents()).isEqualTo(before);
        assertThat(transientRejections("CHALLENGE_LOOKUP_FAILURE")).isEqualTo(rejected + 1);
    }

    @Test
    void challengeDisappearingOrChangingOwnerBeforeAtomicConsumeRollsBackTheCode() throws Exception {
        for (Optional<String> value : List.of(Optional.<String>empty(), Optional.of(UUID.randomUUID().toString()))) {
            User admin = account(Role.ADMIN, AccountStatus.ACTIVE);
            var issued = recovery.issue(admin.getId(), SECRET);
            String challenge = challenge(admin);
            doReturn(value).when(ephemeral).consume("desafio:platform:" + challenge);
            invalid(verify(challenge, issued.code()));
            assertThat(sessions.findSessions(admin.getId())).isEmpty();
            assertThat(countOutboxEvents(admin.getId(), "ADMIN_MFA_EMERGENCY_USED")).isZero();
            assertThat(countOutboxEvents(admin.getId(), "ADMIN_MFA_EMERGENCY_REJECTED")).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT used_at IS NULL FROM admin_emergency_code WHERE id = ?",
                    Boolean.class, issued.reference().toString())).isTrue();
            reset(ephemeral);
            assertThat(verify(challenge(admin), issued.code()).statusCode()).isEqualTo(200);
        }
    }

    @Test
    void loginBudgetInfrastructureFailureDoesNotWriteDurableRejectionsOrSpendTheCode() throws Exception {
        User admin = account(Role.ADMIN, AccountStatus.ACTIVE);
        var issued = recovery.issue(admin.getId(), SECRET);
        String challenge = challenge(admin);
        long before = totalOutboxEvents();
        double rejected = transientRejections("LOGIN_BUDGET_REJECTED");
        doThrow(new IllegalStateException("Injected rate-store failure")).when(sessions)
                .checkRateLimit(eq("totp-login"), eq(admin.getId().toString()), any(), any(Integer.class), eq(true));
        var response = verify(challenge, issued.code());
        assertThat(response.statusCode()).isEqualTo(500);
        assertThat(response.headers().allValues("Set-Cookie")).isEmpty();
        assertThat(sessions.findSessions(admin.getId())).isEmpty();
        assertThat(totalOutboxEvents()).isEqualTo(before);
        assertThat(transientRejections("LOGIN_BUDGET_REJECTED")).isEqualTo(rejected + 1);
        reset(sessions);
        assertThat(verify(challenge, issued.code()).statusCode()).isEqualTo(200);
    }
}
