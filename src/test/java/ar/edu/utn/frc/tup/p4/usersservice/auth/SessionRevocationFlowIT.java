package ar.edu.utn.frc.tup.p4.usersservice.auth;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.TokenResponse;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.AuthService;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Real issuance and rotation through the private admission HTTP security chain. */
class SessionRevocationFlowIT extends AbstractIntegrationTest {
    @Autowired AuthService auth;
    @Autowired UserRepository users;
    @Autowired PasswordEncoder passwords;
    @Autowired WebApplicationContext context;
    private MockMvc http;

    @BeforeEach
    void configureHttp() {
        http = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @Test
    void unequivocalReuseClosesAccessWhileAnotherDeviceRemainsValid() throws Exception {
        UUID owner = owner();
        TokenResponse original = auth.issueTokenPair(owner);
        TokenResponse independent = auth.issueTokenPair(owner);
        TokenResponse successor = auth.refresh(original.refreshToken());
        TokenResponse newest = auth.refresh(successor.refreshToken());
        admit(owner, original, true);

        assertThatThrownBy(() -> auth.refresh(original.refreshToken())).isInstanceOf(ApiException.class);

        admit(owner, newest, false);
        admit(owner, independent, true);
        assertThatThrownBy(() -> auth.refresh(newest.refreshToken())).isInstanceOf(ApiException.class);
    }

    @Test
    void lostResponseRetryPreservesAdmissionAndTheSameSuccessor() throws Exception {
        UUID owner = owner();
        TokenResponse original = auth.issueTokenPair(owner);
        TokenResponse lost = auth.refresh(original.refreshToken());
        TokenResponse retry = auth.refresh(original.refreshToken());
        org.assertj.core.api.Assertions.assertThat(retry.refreshToken()).isEqualTo(lost.refreshToken());
        admit(owner, retry, true);
    }

    private UUID owner() {
        User user = User.create("Synthetic", "Session", "revocation-" + UUID.randomUUID() + "@utn.edu.ar",
                passwords.encode("synthetic-password-123"), Role.STUDENT, "v1");
        user.forceStatusForTest(AccountStatus.ACTIVE);
        return users.saveAndFlush(user).getId();
    }

    private void admit(UUID owner, TokenResponse tokens, boolean active) throws Exception {
        String sid = SignedJWT.parse(tokens.accessToken()).getJWTClaimsSet().getStringClaim("sid");
        // No identity headers: this is the private service-to-service contract.
        http.perform(get("/internal/session-admission/v1/{owner}/{sid}", owner, sid))
                .andExpect(status().isOk()).andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.active").value(active));
    }
}
