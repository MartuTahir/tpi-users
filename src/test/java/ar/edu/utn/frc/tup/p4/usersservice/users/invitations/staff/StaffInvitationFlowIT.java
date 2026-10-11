package ar.edu.utn.frc.tup.p4.usersservice.users.invitations.staff;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.EmailWhitelist;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.EphemeralTokenService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class StaffInvitationFlowIT extends AbstractIntegrationTest {
    @Autowired StaffInvitationTokenService tokens;
    @Autowired EphemeralTokenService ephemeral;
    @Autowired UserRepository users;
    @Autowired WebApplicationContext context;

    @Test
    void publicFlowDoesNotCreateSessionAndRejectsUniformly() throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        UUID inviterId = UUID.randomUUID();
        StaffInvitationTokenService.Issued issued = tokens.issue(EmailWhitelist.create(
                "staff-flow-" + UUID.randomUUID() + "@utn.edu.ar", Role.PROFESSOR, inviterId),
                inviterId, null, null);
        var valid = mvc.perform(post("/api/users/public/staff-invitations/peek")
                        .contentType("application/json").content("{\"token\":\"" + issued.rawToken() + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("PROFESSOR"))
                .andExpect(jsonPath("$.next_step").value("register"))
                .andReturn();
        assertThat(valid.getResponse().getHeader("Set-Cookie")).isNull();

        mvc.perform(post("/api/users/public/staff-invitations/peek")
                        .contentType("application/json").content("{\"token\":\"not-valid\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.type").value(org.hamcrest.Matchers.endsWith("invalid-invitation")));
        mvc.perform(post("/api/users/public/staff-invitations/resend-otp")
                        .contentType("application/json").content("{\"token\":\"not-valid\"}"))
                .andExpect(status().isAccepted())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content().string(""));
        mvc.perform(post("/api/users/public/staff-invitations/resend-otp")
                        .contentType("application/json")
                        .content("{\"token\":\"" + issued.rawToken() + "\"}"))
                .andExpect(status().isAccepted());
        mvc.perform(post("/api/users/public/staff-invitations/peek")
                        .contentType("application/json")
                        .content("{\"token\":\"" + issued.rawToken() + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.next_step").value("register"));
    }

    @Test
    void peekRejectsADeactivatedAccount() throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        String email = "staff-deactivated-" + UUID.randomUUID() + "@utn.edu.ar";
        UUID inviterId = UUID.randomUUID();
        User account = User.create("Ana", "Diaz", email, "hash", Role.PROFESSOR, "v1");
        account.deactivate();
        users.saveAndFlush(account);
        StaffInvitationTokenService.Issued issued = tokens.issue(
                EmailWhitelist.create(email, Role.PROFESSOR, inviterId), inviterId, null, null);

        mvc.perform(post("/api/users/public/staff-invitations/peek")
                        .contentType("application/json").content("{\"token\":\"" + issued.rawToken() + "\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.type").value(org.hamcrest.Matchers.endsWith("invalid-invitation")));
    }

    @Test
    void registrationAndMailboxProofActivateAndOpenASession() throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        String email = "staff-register-" + UUID.randomUUID() + "@utn.edu.ar";
        UUID inviterId = UUID.randomUUID();
        StaffInvitationTokenService.Issued issued = tokens.issue(
                EmailWhitelist.create(email, Role.GESTOR, inviterId), inviterId, null, null);
        var register = mvc.perform(post("/api/users/public/staff-invitations/register")
                        .contentType("application/json")
                        .content("""
                                {"token":"%s","first_names":"Ana","last_names":"Diaz",
                                 "password":"ValidPassphrase-123!","password_confirmation":"ValidPassphrase-123!",
                                 "terms_version":"v1"}
                                """.formatted(issued.rawToken())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.next_step").value("verify_email"))
                .andReturn();
        assertThat(register.getResponse().getHeader("Set-Cookie")).isNull();
        String code = ephemeral.find("invit:staff:otp:" + issued.invitation().getWhitelistEntryId()).orElseThrow();

        var verified = mvc.perform(post("/api/users/public/staff-invitations/verify-otp")
                        .contentType("application/json")
                        .content("{\"token\":\"" + issued.rawToken() + "\",\"code\":\"" + code + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.next_step").value("portal"))
                .andExpect(jsonPath("$.expires_in").isNumber())
                .andReturn();
        assertThat(verified.getResponse().getHeaders("Set-Cookie"))
                .anyMatch(header -> header.startsWith("fu_at="));
    }

    @Test
    void registrationRejectsAPasswordConfirmationThatDoesNotMatch() throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        UUID inviterId = UUID.randomUUID();
        StaffInvitationTokenService.Issued issued = tokens.issue(EmailWhitelist.create(
                "staff-mismatch-" + UUID.randomUUID() + "@utn.edu.ar", Role.PROFESSOR, inviterId),
                inviterId, null, null);
        mvc.perform(post("/api/users/public/staff-invitations/register")
                        .contentType("application/json")
                        .content("""
                                {"token":"%s","first_names":"Ana","last_names":"Diaz",
                                 "password":"ValidPassphrase-123!","password_confirmation":"OtherPassphrase-123!",
                                 "terms_version":"v1"}
                                """.formatted(issued.rawToken())))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value(org.hamcrest.Matchers.endsWith("validation")))
                .andExpect(jsonPath("$.detail").value("The password confirmation does not match."));
    }
}
