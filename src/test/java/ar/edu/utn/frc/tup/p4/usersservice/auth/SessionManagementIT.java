package ar.edu.utn.frc.tup.p4.usersservice.auth;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.TokenResponse;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.AuthService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.TokenStore;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.entities.OutboxEvent;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.IdentityHeaders;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ClientContext;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Exercises the private HTTP contract for listing and remotely closing sessions.
 *
 * <p>The gateway is tested separately because users-service trusts the identity
 * headers it receives from that gateway. These tests pin the other half of the
 * contract: the endpoint must revoke and remove the selected Redis session and
 * leave the current session untouched.</p>
 */
@Import(TestOtpSpy.Config.class)
class SessionManagementIT extends AbstractIntegrationTest {

    private static final String PASSWORD = "validpassword1";
    private static final UUID TUP_ID = UUID.fromString("00000000-0000-4000-8000-000000000001");

    @Autowired AuthService auth;
    @Autowired UserRepository users;
    @Autowired PasswordEncoder encoder;
    @Autowired TokenStore store;
    @Autowired TestOtpSpy otpSpy;
    @Autowired WebApplicationContext context;

    private MockMvc mvc;

    @BeforeEach
    void setUpMvc() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @Test
    void listsSessionsAndClosesOneIdempotentlyWithAnAuditEvent() throws Exception {
        User user = activeUser();
        String currentSid = sid(login(user));
        String otherSid = sid(login(user));

        mvc.perform(get("/api/users/auth/sessions").headers(identity(user, currentSid)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].id", containsInAnyOrder(currentSid, otherSid)));

        mvc.perform(delete("/api/users/auth/sessions/{sessionId}", otherSid)
                        .headers(identity(user, currentSid)))
                .andExpect(status().isNoContent());

        assertThat(store.findSession(user.getId(), currentSid)).isPresent();
        assertThat(store.findSession(user.getId(), otherSid)).isEmpty();

        OutboxEvent audit = findOutboxEvent(user.getId(), "SESSIONS_REMOTELY_CLOSED");
        assertThat(outboxPayload(audit).get("closed_session_ids").toString()).contains(otherSid);
        assertThat(outboxPayload(audit).get("current_session_id").asText()).isEqualTo(currentSid);
        
        var emailPayload = outboxPayload(findOutboxEvent(user.getId(), "EMAIL_REMOTE_LOGOUT"));
        assertThat(emailPayload.get("variables").get("firstNames").asText()).isEqualTo(user.getFirstNames());

        mvc.perform(delete("/api/users/auth/sessions/{sessionId}", otherSid)
                        .headers(identity(user, currentSid)))
                .andExpect(status().isNoContent());

        assertThat(countOutboxEvents(user.getId(), "SESSIONS_REMOTELY_CLOSED")).isEqualTo(1);
    }

    @Test
    void closesAllOtherSessionsAndKeepsTheCurrentOne() throws Exception {
        User user = activeUser();
        String currentSid = sid(login(user));
        String otherSid = sid(login(user));
        String thirdSid = sid(login(user));

        mvc.perform(delete("/api/users/auth/sessions")
                        .headers(identity(user, currentSid)))
                .andExpect(status().isNoContent());

        assertThat(store.findSession(user.getId(), currentSid)).isPresent();
        assertThat(store.findSession(user.getId(), otherSid)).isEmpty();
        assertThat(store.findSession(user.getId(), thirdSid)).isEmpty();
        
        var emailPayload = outboxPayload(findOutboxEvent(user.getId(), "EMAIL_REMOTE_LOGOUT"));
        assertThat(emailPayload.get("variables").get("firstNames").asText()).isEqualTo(user.getFirstNames());
    }

    @Test
    void cannotCloseTheCurrentSessionThroughTheRemoteEndpoint() throws Exception {
        User user = activeUser();
        String currentSid = sid(login(user));

        mvc.perform(delete("/api/users/auth/sessions/{sessionId}", currentSid)
                        .headers(identity(user, currentSid)))
                .andExpect(status().isBadRequest());

        assertThat(store.findSession(user.getId(), currentSid)).isPresent();
    }

    private User activeUser() {
        User user = User.createForOrganization(TUP_ID, "Session", "Owner",
                "sessions-" + UUID.randomUUID() + "@frc.utn.edu.ar", encoder.encode(PASSWORD), Role.STUDENT, "v1");
        user.forceStatusForTest(AccountStatus.ACTIVE);
        user.completeOnboarding(true);
        user.clearFirstLogin();
        return users.saveAndFlush(user);
    }

    private TokenResponse login(User user) throws Exception {
        var challenge = auth.login(user.getEmail(), PASSWORD, user.getOrganizationId());
        return auth.verifyTwoFactor(challenge.challengeId(), otpSpy.lastCode(), user.getOrganizationId(),
                ClientContext.NONE);
    }

    private String sid(TokenResponse tokens) throws Exception {
        return SignedJWT.parse(tokens.accessToken()).getJWTClaimsSet().getStringClaim("sid");
    }

    private HttpHeaders identity(User user, String sessionId) {
        HttpHeaders headers = new HttpHeaders();
        headers.add(IdentityHeaders.PRINCIPAL_TYPE, "user");
        headers.add(IdentityHeaders.USER_ID, user.getId().toString());
        headers.add(IdentityHeaders.USER_ROLES, user.getRole().name());
        headers.add(IdentityHeaders.ORGANIZATION_ID, user.getOrganizationId().toString());
        headers.add(IdentityHeaders.SESSION_ID, sessionId);
        return headers;
    }
}
