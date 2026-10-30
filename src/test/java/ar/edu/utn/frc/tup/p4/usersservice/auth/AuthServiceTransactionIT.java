package ar.edu.utn.frc.tup.p4.usersservice.auth;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.AuthService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.TokenService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.twofactor.SecondFactorProvider;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.EphemeralTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ClientContext;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.CredentialService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Duration;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;

/** Behavioral replacement for the old annotation-only, self-invocation regression. */
class AuthServiceTransactionIT extends AbstractIntegrationTest {

    @Autowired AuthService auth;
    @Autowired UserRepository users;
    @Autowired PasswordEncoder encoder;
    @Autowired EphemeralTokenService ephemeral;
    @Autowired JdbcTemplate jdbc;
    @MockitoSpyBean SecondFactorProvider factor;
    @MockitoSpyBean CredentialService credentials;
    @MockitoSpyBean TokenService signer;
    private UUID owner;

    @AfterEach
    void cleanup() {
        reset(factor, credentials, signer);
        if (owner != null) {
            jdbc.update("UPDATE users SET deleted_at = UTC_TIMESTAMP(6) WHERE id = ?", owner.toString());
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void ordinaryVerificationAndHistoryCommitTogetherForBothOverloads(boolean contextual) {
        String challenge = prepare();
        doAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
            return invocation.callRealMethod();
        }).when(credentials).recordLoginHistory(eq(owner), any(), any());
        verifyFactor(challenge, contextual);
        assertThat(users.findById(owner).orElseThrow().getFirstNames()).isEqualTo("Verified");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void ordinaryVerificationRollsBackWhenCompletionFailsForBothOverloads(boolean contextual) {
        String challenge = prepare();
        doThrow(new IllegalStateException("Injected completion failure")).when(signer).signPersonToken(any());
        assertThatThrownBy(() -> verifyFactor(challenge, contextual)).isInstanceOf(IllegalStateException.class);
        assertThat(users.findById(owner).orElseThrow().getFirstNames()).isEqualTo("Original");
    }

    private String prepare() {
        User user = User.create("Original", "Transaction", "tx" + UUID.randomUUID() + "@utn.edu.ar",
                encoder.encode("validpassword1"), Role.ADMIN, "v1");
        user.forceStatusForTest(AccountStatus.ACTIVE);
        owner = users.saveAndFlush(user).getId();
        String challenge = UUID.randomUUID().toString();
        ephemeral.save("desafio:platform:" + challenge, owner.toString(), Duration.ofMinutes(5));
        ephemeral.save("desafio-autoridad:v1:platform:" + challenge, "1|" + owner + "|platform|0", Duration.ofMinutes(5));
        doAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
            jdbc.update("UPDATE users SET first_names = 'Verified' WHERE id = ?", owner.toString());
            return null;
        }).when(factor).verify(owner, "123456");
        return challenge;
    }

    private void verifyFactor(String challenge, boolean contextual) {
        if (contextual) {
            auth.verifyTwoFactor(challenge, "123456", ClientContext.NONE);
        } else {
            auth.verifyTwoFactor(challenge, "123456");
        }
    }
}
