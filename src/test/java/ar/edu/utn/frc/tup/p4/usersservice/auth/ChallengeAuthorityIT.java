package ar.edu.utn.frc.tup.p4.usersservice.auth;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.AuthService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.PasswordService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.TotpService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.repositories.UserTotpRepository;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.EphemeralTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.TokenStore;
import ar.edu.utn.frc.tup.p4.usersservice.auth.twofactor.SecretCipher;
import ar.edu.utn.frc.tup.p4.usersservice.auth.twofactor.TotpGenerator;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ClientContext;
import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.DeliveryChannel;
import ar.edu.utn.frc.tup.p4.usersservice.support.MutableClock;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.CredentialService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.twofactor.SecondFactorProvider;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.SessionAuthority;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.UUID;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.CyclicBarrier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.reset;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.any;

/** Password proof must not acquire newer authority while waiting for its second factor. */
@Import({TestOtpSpy.Config.class, LoginTotpIT.TestClock.class})
@SpringBootTest(properties = {"spring.datasource.hikari.maximum-pool-size=2", "spring.datasource.hikari.connection-timeout=1000"})
class ChallengeAuthorityIT extends AbstractIntegrationTest {
    @Autowired AuthService auth;
    @Autowired PasswordService passwords;
    @Autowired UserRepository users;
    @Autowired PasswordEncoder encoder;
    @Autowired SessionAuthority authority;
    @Autowired TestOtpSpy otp;
    @Autowired EphemeralTokenService ephemeral;
    @Autowired TokenStore sessions;
    @Autowired ar.edu.utn.frc.tup.p4.usersservice.shared.security.SessionAdmissionController admission;
    @Autowired OrganizationRepository organizations;
    @Autowired TotpService totp;
    @Autowired UserTotpRepository totps;
    @Autowired SecretCipher cipher;
    @Autowired MutableClock clock;
    @MockitoSpyBean CredentialService credentials;
    @MockitoSpyBean SecondFactorProvider factor;

    @Test
    void passwordProofBeforeRevocationCannotBecomeANewEpochSession() {
        User user = User.create("Synthetic", "Challenge", UUID.randomUUID() + "@utn.edu.ar",
                encoder.encode("BeforePassword123!"), Role.STUDENT, "v1");
        user.forceStatusForTest(AccountStatus.ACTIVE);
        user = users.saveAndFlush(user);
        UUID owner = user.getId();
        var challenge = auth.login(user.getEmail(), "BeforePassword123!");
        String oldCode = otp.lastCode();
        passwords.change(owner, "BeforePassword123!", "AfterPassword456!");
        assertThat(authority.current(owner)).isEqualTo(1);
        assertThatThrownBy(() -> auth.verifyTwoFactor(challenge.challengeId(), oldCode))
                .isInstanceOf(ApiException.class);
        var fresh = auth.login(user.getEmail(), "AfterPassword456!");
        assertThat(auth.verifyTwoFactor(fresh.challengeId(), otp.lastCode()).accessToken()).isNotBlank();
    }

    @ParameterizedTest
    @CsvSource({"EMAIL,false", "EMAIL,true", "TOTP,false", "TOTP,true", "RECOVERY,false", "RECOVERY,true"})
    void everyFactorAndTenantKeepsThePasswordProofEpoch(String method, boolean organization) {
        User user = account(organization);
        List<String> recovery = List.of();
        if (!"EMAIL".equals(method)) {
            totp.setup(user.getId(), "BeforePassword123!");
            recovery = totp.confirm(user.getId(), appCode(user.getId()));
            clock.advance(Duration.ofSeconds(30));
        }
        UUID scope = user.getOrganizationId();
        var pending = auth.login(user.getEmail(), "BeforePassword123!", scope);
        String code = switch (method) {
            case "TOTP" -> appCode(user.getId());
            case "RECOVERY" -> recovery.getFirst();
            default -> otp.lastCode();
        };
        passwords.change(user.getId(), "BeforePassword123!", "AfterPassword456!");
        assertThatThrownBy(() -> auth.verifyTwoFactor(pending.challengeId(), code, scope, ClientContext.NONE))
                .isInstanceOf(ApiException.class);
        assertThat(sessions.findSessions(user.getId())).isEmpty();
        var fresh = auth.login(user.getEmail(), "AfterPassword456!", scope);
        String freshCode = "EMAIL".equals(method) ? otp.lastCode() : code;
        assertThat(auth.verifyTwoFactor(fresh.challengeId(), freshCode, scope, ClientContext.NONE).accessToken()).isNotBlank();
    }

    @Test
    void resendPreservesBindingAndCannotRefreshRevokedAuthority() {
        User user = account(false);
        var challenge = auth.login(user.getEmail(), "BeforePassword123!");
        String key = "desafio-autoridad:v1:platform:" + challenge.challengeId();
        String binding = ephemeral.find(key).orElseThrow();
        auth.sendAlternateCode(challenge.challengeId(), DeliveryChannel.INSTITUTIONAL);
        assertThat(ephemeral.find(key)).contains(binding);
        passwords.change(user.getId(), "BeforePassword123!", "AfterPassword456!");
        assertThatThrownBy(() -> auth.sendAlternateCode(challenge.challengeId(), DeliveryChannel.INSTITUTIONAL))
                .isInstanceOf(ApiException.class);
        assertThat(ephemeral.find(key)).contains(binding);
    }

    @Test
    void legacyExpiredMalformedOrForeignBindingsNeverComplete() {
        User user = account(false);
        for (String invalid : List.of("missing", "1|" + UUID.randomUUID() + "|platform|0",
                "1|" + user.getId() + "|" + UUID.randomUUID() + "|0", "1|" + user.getId() + "|platform|-1")) {
            var challenge = auth.login(user.getEmail(), "BeforePassword123!");
            String code = otp.lastCode();
            String key = "desafio-autoridad:v1:platform:" + challenge.challengeId();
            ephemeral.consume(key);
            if (!"missing".equals(invalid)) {
                ephemeral.save(key, invalid, Duration.ofMinutes(5));
            }
            assertThatThrownBy(() -> auth.verifyTwoFactor(challenge.challengeId(), code)).isInstanceOf(ApiException.class);
        }
        var challenge = auth.login(user.getEmail(), "BeforePassword123!");
        String code = otp.lastCode();
        ephemeral.consume("desafio:platform:" + challenge.challengeId()); // deterministic expiry of the original proof
        assertThatThrownBy(() -> auth.verifyTwoFactor(challenge.challengeId(), code)).isInstanceOf(ApiException.class);
        assertThat(sessions.findSessions(user.getId())).isEmpty();
    }

    @Test
    void revocationCommittedBetweenPasswordReadAndChallengeCreationWins() throws Exception {
        User user = account(false);
        var captured = new CountDownLatch(1);
        var resume = new CountDownLatch(1);
        doAnswer(invocation -> {
            Object result = invocation.callRealMethod();
            captured.countDown();
            assertThat(resume.await(10, TimeUnit.SECONDS)).isTrue();
            return result;
        }).when(credentials).verifyCredentials(eq(user.getEmail()), any(), eq(null));
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var login = executor.submit(() -> auth.login(user.getEmail(), "BeforePassword123!"));
            assertThat(captured.await(10, TimeUnit.SECONDS)).isTrue();
            authority.revoke(user.getId());
            resume.countDown();
            assertThatThrownBy(() -> login.get(10, TimeUnit.SECONDS)).hasCauseInstanceOf(ApiException.class);
        } finally {
            resume.countDown();
            reset(credentials);
        }
    }

    @Test
    void twoConcurrentIssuersUseBothPoolSlotsWithoutNestedAcquisitionAndRejectReplay() throws Exception {
        User first = account(false);
        User second = account(false);
        var one = auth.login(first.getEmail(), "BeforePassword123!");
        String codeOne = otp.lastCode();
        var two = auth.login(second.getEmail(), "BeforePassword123!");
        String codeTwo = otp.lastCode();
        var both = new CyclicBarrier(2);
        doAnswer(invocation -> {
            both.await(10, TimeUnit.SECONDS);
            return invocation.callRealMethod();
        }).when(factor).verify(any(), any());
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var firstNode = executor.submit(() -> auth.verifyTwoFactor(one.challengeId(), codeOne));
            var secondNode = executor.submit(() -> auth.verifyTwoFactor(two.challengeId(), codeTwo));
            assertThat(firstNode.get(15, TimeUnit.SECONDS).accessToken()).isNotBlank();
            assertThat(secondNode.get(15, TimeUnit.SECONDS).accessToken()).isNotBlank();
        } finally {
            reset(factor);
        }
        assertThatThrownBy(() -> auth.verifyTwoFactor(one.challengeId(), codeOne)).isInstanceOf(ApiException.class);
    }

    private User account(boolean organization) {
        UUID scope = organization ? organizations.saveAndFlush(Organization.create("proof-" + UUID.randomUUID().toString().substring(0, 8), "Proof")).getId() : null;
        String email = UUID.randomUUID() + "@utn.edu.ar";
        User user = scope == null ? User.create("Proof", "Test", email, encoder.encode("BeforePassword123!"), Role.STUDENT, "v1")
                : User.createForOrganization(scope, "Proof", "Test", email, encoder.encode("BeforePassword123!"), Role.STUDENT, "v1");
        user.forceStatusForTest(AccountStatus.ACTIVE);
        return users.saveAndFlush(user);
    }

    private String appCode(UUID owner) {
        return TotpGenerator.code(cipher.decrypt(owner, totps.findByUserIdAndDisabledAtIsNull(owner).orElseThrow().sealed()),
                TotpGenerator.step(clock.instant()));
    }

    @Test
    void revocationDuringFactorCompletionSerializesAndDeniesTheIssuedOldSession() throws Exception {
        User user = account(false);
        var pending = auth.login(user.getEmail(), "BeforePassword123!");
        String code = otp.lastCode();
        var verified = new CountDownLatch(1);
        var resume = new CountDownLatch(1);
        var revokerStarted = new CountDownLatch(1);
        doAnswer(invocation -> {
            Object result = invocation.callRealMethod();
            verified.countDown();
            assertThat(resume.await(10, TimeUnit.SECONDS)).isTrue();
            return result;
        }).when(factor).verify(user.getId(), code);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var issuance = executor.submit(() -> auth.verifyTwoFactor(pending.challengeId(), code));
            assertThat(verified.await(10, TimeUnit.SECONDS)).isTrue();
            var revocation = executor.submit(() -> {
                revokerStarted.countDown();
                authority.revoke(user.getId());
                return authority.current(user.getId());
            });
            assertThat(revokerStarted.await(10, TimeUnit.SECONDS)).isTrue();
            resume.countDown();
            String jwt = issuance.get(15, TimeUnit.SECONDS).accessToken();
            assertThat(revocation.get(15, TimeUnit.SECONDS)).isEqualTo(1);
            String sid = com.nimbusds.jwt.SignedJWT.parse(jwt).getJWTClaimsSet().getStringClaim("sid");
            assertThat(admission.admit(user.getId(), sid).active()).isFalse();
        } finally {
            resume.countDown();
            reset(factor);
        }
    }
}
