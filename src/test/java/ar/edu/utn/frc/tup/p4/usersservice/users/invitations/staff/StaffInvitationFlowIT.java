package ar.edu.utn.frc.tup.p4.usersservice.users.invitations.staff;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.support.FakeBackoffice;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.EmailWhitelist;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.TermsVersionStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.EmailWhitelistRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.TermsAcceptanceRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.TermsVersionRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.EphemeralTokenService;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Import;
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

@Import(FakeBackoffice.Config.class)
class StaffInvitationFlowIT extends AbstractIntegrationTest {
    @Autowired StaffInvitationTokenService tokens;
    @Autowired EphemeralTokenService ephemeral;
    @Autowired UserRepository users;
    @Autowired EmailWhitelistRepository whitelist;
    @Autowired OrganizationRepository organizations;
    @Autowired WebApplicationContext context;
    @Autowired TermsVersionRepository terms;
    @Autowired TermsAcceptanceRepository acceptances;

    /** Reads the live version dynamically; see RegistrationIT for why. */
    private String currentTermsVersion() {
        return terms.findByStatusAndDeletedAtIsNull(TermsVersionStatus.ACTIVE).orElseThrow().getVersionCode();
    }

    private Organization tup() {
        return organizations.findBySlugAndStatus("tup", Organization.Status.ACTIVE).orElseThrow();
    }

    private static String scopedToken(String token) {
        return "{\"token\":\"" + token + "\",\"organization_slug\":\"tup\"}";
    }

    private static String scopedCode(String token, String code) {
        return "{\"token\":\"" + token + "\",\"code\":\"" + code
                + "\",\"organization_slug\":\"tup\"}";
    }

    @Test
    void publicFlowDoesNotCreateSessionAndRejectsUniformly() throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        UUID inviterId = UUID.randomUUID();
        StaffInvitationTokenService.Issued issued = tokens.issue(EmailWhitelist.createForOrganization(tup().getId(),
                "staff-flow-" + UUID.randomUUID() + "@frc.utn.edu.ar", Role.PROFESSOR, inviterId),
                inviterId, null, null);
        var valid = mvc.perform(post("/api/users/public/staff-invitations/peek")
                        .contentType("application/json").content(scopedToken(issued.rawToken())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("PROFESSOR"))
                .andExpect(jsonPath("$.next_step").value("register"))
                .andReturn();
        assertThat(valid.getResponse().getHeader("Set-Cookie")).isNull();

        mvc.perform(post("/api/users/public/staff-invitations/peek")
                        .contentType("application/json").content(scopedToken("not-valid")))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.type").value(org.hamcrest.Matchers.endsWith("invalid-invitation")));
        mvc.perform(post("/api/users/public/staff-invitations/resend-otp")
                        .contentType("application/json").content(scopedToken("not-valid")))
                .andExpect(status().isAccepted())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content().string(""));
        mvc.perform(post("/api/users/public/staff-invitations/resend-otp")
                        .contentType("application/json")
                        .content(scopedToken(issued.rawToken())))
                .andExpect(status().isAccepted());
        mvc.perform(post("/api/users/public/staff-invitations/peek")
                        .contentType("application/json")
                        .content(scopedToken(issued.rawToken())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.next_step").value("register"));
    }

    @Test
    void peekRejectsADeactivatedAccount() throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        String email = "staff-deactivated-" + UUID.randomUUID() + "@frc.utn.edu.ar";
        UUID inviterId = UUID.randomUUID();
        User account = User.createForOrganization(tup().getId(), "Ana", "Diaz", email, "hash", Role.PROFESSOR, "v1");
        account.deactivate();
        users.saveAndFlush(account);
        StaffInvitationTokenService.Issued issued = tokens.issue(
                EmailWhitelist.createForOrganization(tup().getId(), email, Role.PROFESSOR, inviterId), inviterId, null, null);

        mvc.perform(post("/api/users/public/staff-invitations/peek")
                        .contentType("application/json").content(scopedToken(issued.rawToken())))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.type").value(org.hamcrest.Matchers.endsWith("invalid-invitation")));
    }

    @Test
    void registrationAndMailboxProofActivateAndOpenASession() throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        String email = "staff-register-" + UUID.randomUUID() + "@frc.utn.edu.ar";
        UUID inviterId = UUID.randomUUID();
        StaffInvitationTokenService.Issued issued = tokens.issue(
                EmailWhitelist.createForOrganization(tup().getId(), email, Role.GESTOR, inviterId), inviterId, null, null);
        var register = mvc.perform(post("/api/users/public/staff-invitations/register")
                        .contentType("application/json")
                        .content("""
                                {"token":"%s","first_names":"Ana","last_names":"Diaz",
                                 "password":"ValidPassphrase-123!","password_confirmation":"ValidPassphrase-123!",
                                 "terms_version":"%s","organization_slug":"tup"}
                                """.formatted(issued.rawToken(), currentTermsVersion())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.next_step").value("verify_email"))
                .andReturn();
        assertThat(register.getResponse().getHeader("Set-Cookie")).isNull();
        String code = ephemeral.find("invit:staff:otp:" + tup().getId() + ":" + issued.invitation().getWhitelistEntryId()).orElseThrow();

        var verified = mvc.perform(post("/api/users/public/staff-invitations/verify-otp")
                        .contentType("application/json")
                        .content(scopedCode(issued.rawToken(), code)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.next_step").value("sign_in"))
                .andExpect(jsonPath("$.expires_in").doesNotExist())
                .andReturn();
        // The invitee signs in next: no session is opened here, so none is left orphaned.
        assertThat(verified.getResponse().getHeaders("Set-Cookie")).isEmpty();

        // The acceptance that let the person in is in their own terms log (DEC-T13).
        User created = users.findByOrganizationIdAndEmailAndDeletedAtIsNull(tup().getId(), email).orElseThrow();
        var log = acceptances.findByUserIdAndDeletedAtIsNullOrderByOccurredAtDesc(
                created.getId(), org.springframework.data.domain.PageRequest.of(0, 10)).getContent();
        assertThat(log).hasSize(1);
        assertThat(log.get(0).getVersionCode()).isEqualTo(currentTermsVersion());
        assertThat(log.get(0).getEventType().name()).isEqualTo("ACCEPTED");
    }

    @Test
    void registrationRejectsAPasswordConfirmationThatDoesNotMatch() throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        UUID inviterId = UUID.randomUUID();
        StaffInvitationTokenService.Issued issued = tokens.issue(EmailWhitelist.createForOrganization(tup().getId(),
                "staff-mismatch-" + UUID.randomUUID() + "@frc.utn.edu.ar", Role.PROFESSOR, inviterId),
                inviterId, null, null);
        mvc.perform(post("/api/users/public/staff-invitations/register")
                        .contentType("application/json")
                        .content("""
                                {"token":"%s","first_names":"Ana","last_names":"Diaz",
                                 "password":"ValidPassphrase-123!","password_confirmation":"OtherPassphrase-123!",
                                 "terms_version":"%s","organization_slug":"tup"}
                                """.formatted(issued.rawToken(), currentTermsVersion())))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value(org.hamcrest.Matchers.endsWith("validation")))
                .andExpect(jsonPath("$.detail").value("The password confirmation does not match."));
    }

    @Test
    void anAdminInvitationRegistersVerifiesAndSendsTheAdminToSignIn() throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        String email = "staff-admin-flow-" + UUID.randomUUID() + "@frc.utn.edu.ar";
        StaffInvitationTokenService.Issued issued = issueAdminInvitation(email);

        mvc.perform(post("/api/users/public/staff-invitations/peek")
                        .contentType("application/json").content(scopedToken(issued.rawToken())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("ADMIN"))
                .andExpect(jsonPath("$.next_step").value("register"));
        register(mvc, issued).andExpect(status().isOk())
                .andExpect(jsonPath("$.next_step").value("verify_email"));

        var verified = verifyOtp(mvc, issued)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.next_step").value("sign_in"))
                .andReturn();

        assertThat(verified.getResponse().getHeaders("Set-Cookie")).isEmpty();
        User account = users.findByOrganizationIdAndEmailIn(tup().getId(), java.util.List.of(email)).get(0);
        assertThat(account.getRole()).isEqualTo(Role.ADMIN);
        assertThat(account.getAccountStatus()).isEqualTo(AccountStatus.ACTIVE);
    }

    @Test
    void anAdminInvitationPromotesAnAccountThatIsStillPendingEmail() throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        String email = "staff-admin-pending-" + UUID.randomUUID() + "@frc.utn.edu.ar";
        users.saveAndFlush(User.createForOrganization(tup().getId(), "Ana", "Diaz", email, "hash", Role.PROFESSOR, "v1"));
        StaffInvitationTokenService.Issued issued = issueAdminInvitation(email);

        register(mvc, issued).andExpect(status().isOk());
        verifyOtp(mvc, issued).andExpect(status().isOk())
                .andExpect(jsonPath("$.next_step").value("sign_in"));

        User account = users.findByOrganizationIdAndEmailIn(tup().getId(), java.util.List.of(email)).get(0);
        assertThat(account.getRole()).isEqualTo(Role.ADMIN);
        assertThat(account.getAccountStatus()).isEqualTo(AccountStatus.ACTIVE);
    }

    @Test
    void anAdminInvitationRejectsANonInstitutionalAddressAtRegistration() throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        StaffInvitationTokenService.Issued issued =
                issueAdminInvitation("staff-admin-external-" + UUID.randomUUID() + "@example.test");

        register(mvc, issued).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.type").value(org.hamcrest.Matchers.endsWith("email-not-whitelisted")));
    }

    private StaffInvitationTokenService.Issued issueAdminInvitation(String email) {
        UUID inviterId = UUID.randomUUID();
        EmailWhitelist entry = whitelist.saveAndFlush(EmailWhitelist.createForOrganization(tup().getId(), email, Role.ADMIN, inviterId));
        return tokens.issue(entry, inviterId, null, null);
    }

    private org.springframework.test.web.servlet.ResultActions register(
            MockMvc mvc, StaffInvitationTokenService.Issued issued) throws Exception {
        return mvc.perform(post("/api/users/public/staff-invitations/register")
                .contentType("application/json")
                .content("""
                        {"token":"%s","first_names":"Ana","last_names":"Diaz",
                         "password":"ValidPassphrase-123!","password_confirmation":"ValidPassphrase-123!",
                                 "terms_version":"%s","organization_slug":"tup"}
                                """.formatted(issued.rawToken(), currentTermsVersion())));
    }

    private org.springframework.test.web.servlet.ResultActions verifyOtp(
            MockMvc mvc, StaffInvitationTokenService.Issued issued) throws Exception {
        String code = ephemeral.find("invit:staff:otp:" + tup().getId() + ":" + issued.invitation().getWhitelistEntryId()).orElseThrow();
        return mvc.perform(post("/api/users/public/staff-invitations/verify-otp")
                .contentType("application/json")
                .content(scopedCode(issued.rawToken(), code)));
    }
}
