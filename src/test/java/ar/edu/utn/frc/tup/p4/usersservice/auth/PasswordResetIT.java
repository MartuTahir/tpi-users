package ar.edu.utn.frc.tup.p4.usersservice.auth;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.PasswordService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.TokenStore;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.SessionAdmissionController;
import ar.edu.utn.frc.tup.p4.usersservice.shared.tx.RollbackWrapper;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.CredentialService;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Import;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** DEC-16 - two endpoints, not one. The flow manifest section 06 drew them as the same POST. */
@Import({TestResetSpy.Config.class, RollbackWrapper.Config.class})   // Step 4's spy, only for this test
class PasswordResetIT extends AbstractIntegrationTest {

    /**
     * MySQL and Redis are shared singletons with NO cleanup between classes
     * (AbstractIntegrationTest). With fixed addresses, any other batch that
     * uses one of them, or a repeated run in the same JVM, causes a duplicate
     * key 409 in the fixture INSERT that looks like a failure in the code under
     * test.
     */
    private static final String SUF = "-" + UUID.randomUUID() + "@utn.edu.ar";

    @Autowired PasswordService passwords;
    @Autowired CredentialService credentials;
    @Autowired UserRepository repo;
    @Autowired OrganizationRepository organizations;
    @Autowired PasswordEncoder encoder;
    @Autowired TokenStore store;
    @Autowired SessionAdmissionController admission;
    @Autowired TestResetSpy spy;      // captures the token, like TestOtpSpy
                                      // (RESET_PASSWORD only; see Step 4)
    @Autowired RollbackWrapper wrapper;
    @Value("${users.front-url}") String frontendUrl;

    private User createUser(String email) {
        User user = User.create("Ana", "P", email, encoder.encode("validpassword1"), Role.STUDENT, "v1");
        user.forceStatusForTest(AccountStatus.ACTIVE);
        return repo.saveAndFlush(user);
    }

    @Test
    void organizationResetLinkUsesTheConfiguredFrontendAndSlug() {
        Organization organization = organizations.findBySlugAndStatus("tup", Organization.Status.ACTIVE)
                .orElseThrow();
        String email = "org-reset-" + UUID.randomUUID() + "@frc.utn.edu.ar";
        User user = User.createForOrganization(organization.getId(), "Ana", "P", email,
                encoder.encode("validpassword1"), Role.STUDENT, "v1");
        user.forceStatusForTest(AccountStatus.ACTIVE);
        repo.saveAndFlush(user);
        store.saveSession(user.getId(), "org-reset-session", Duration.ofMinutes(10));

        CredentialService.OrganizationContext context =
                new CredentialService.OrganizationContext(organization.getId(), organization.getSlug());
        passwords.requestReset(email, context);

        JsonNode mail = outboxPayload(findOutboxEvent(user.getId(), "EMAIL_RESET_PASSWORD"));
        String link = mail.path("variables").path("enlace").asText();
        assertThat(link).startsWith(frontendUrl + "/o/" + organization.getSlug() + "/reset?token=");
        assertThat(link.substring(link.indexOf("?token=") + "?token=".length()))
                .matches("[A-Za-z0-9_-]{43}");

        passwords.confirmReset(spy.lastToken(), "newvalidpassword1", context);
        assertThat(credentials.verifyCredentials(email, "newvalidpassword1", organization.getId())).isNotNull();
        assertThat(credentials.verifyCredentials(email, "validpassword1", organization.getId())).isNull();
        assertRevoked(user.getId(), "org-reset-session");
    }

    @Test
    void organizationPasswordChangeKeepsTheAccountNamespaceAndClosesItsSessions() {
        Organization organization = organizations.findBySlugAndStatus("tup", Organization.Status.ACTIVE)
                .orElseThrow();
        String email = "org-change-" + UUID.randomUUID() + "@frc.utn.edu.ar";
        User user = User.createForOrganization(organization.getId(), "Ana", "P", email,
                encoder.encode("validpassword1"), Role.STUDENT, "v1");
        user.forceStatusForTest(AccountStatus.ACTIVE);
        repo.saveAndFlush(user);
        store.saveSession(user.getId(), "org-change-session", Duration.ofMinutes(10));

        passwords.change(user.getId(), "validpassword1", "newvalidpassword1");

        assertThat(credentials.verifyCredentials(email, "newvalidpassword1", organization.getId())).isNotNull();
        assertThat(credentials.verifyCredentials(email, "validpassword1", organization.getId())).isNull();
        assertRevoked(user.getId(), "org-change-session");
    }

    @Test
    void requestResetReturnsTheSameResponseWhetherTheEmailExistsOrNot() {
        createUser("res1" + SUF);
        // Anti-enumeration: an attacker cannot discover which e-mails exist.
        assertThat(passwords.requestReset("res1" + SUF))
                .isEqualTo(passwords.requestReset("nobody" + SUF));
    }

    @Test
    void confirmResetChangesThePasswordAndRevokesSessions() {
        User user = createUser("res2" + SUF);
        store.saveSession(user.getId(), "old-sid", java.time.Duration.ofMinutes(10));

        passwords.requestReset("res2" + SUF);
        passwords.confirmReset(spy.lastToken(), "newvalidpassword1");

        assertThat(credentials.verifyCredentials("res2" + SUF, "newvalidpassword1", null)).isNotNull();
        assertThat(credentials.verifyCredentials("res2" + SUF, "validpassword1", null)).isNull();
        // A changed password has to close the old sessions.
        assertRevoked(user.getId(), "old-sid");
    }

    private void assertRevoked(UUID userId, String sid) {
        // Security is immediate even with the cleanup poller disabled in this fixture.
        assertThat(admission.admit(userId, sid).active()).isFalse();
        assertThatThrownBy(() -> store.requireAuthority(userId, sid, 0L)).isInstanceOf(ApiException.class);
        assertThat(countOutboxEvents(userId, "SessionAuthorityRevoked.v1")).isEqualTo(1);
    }

    @Test
    void resetTokenCanOnlyBeUsedOnce() {
        createUser("res3" + SUF);
        passwords.requestReset("res3" + SUF);
        String token = spy.lastToken();

        passwords.confirmReset(token, "newvalidpassword1");
        // The frontend reset page branches on invalid-code; an unknown or used link must not differ.
        assertThatThrownBy(() -> passwords.confirmReset(token, "anothervalidpassword2"))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getType().toString()).endsWith("invalid-code"));
    }

    @Test
    void resetHonorsThePasswordPolicy() {
        createUser("res4" + SUF);
        passwords.requestReset("res4" + SUF);
        assertThatThrownBy(() -> passwords.confirmReset(spy.lastToken(), "short"))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void confirmReset_does_not_burn_the_token_when_the_transaction_rolls_back() {
        createUser("fix2" + SUF);
        passwords.requestReset("fix2" + SUF);
        String token = spy.lastToken();

        assertThatThrownBy(() -> wrapper.runAndRollback(
                () -> passwords.confirmReset(token, "newvalidpassword1")))
                .isInstanceOf(RuntimeException.class);

        // The password did NOT change AND the same token is still valid. This
        // is the bug DEC-47 fixes.
        assertThat(credentials.verifyCredentials("fix2" + SUF, "validpassword1", null)).isNotNull();
        passwords.confirmReset(token, "newvalidpassword1");
        assertThat(credentials.verifyCredentials("fix2" + SUF, "newvalidpassword1", null)).isNotNull();
    }

    @Test
    void voluntaryChangeRequiresTheCurrentPassword() {
        User user = createUser("res5" + SUF);
        assertThatThrownBy(() -> passwords.change(user.getId(), "wrongpassword12", "newvalidpassword1"))
                .isInstanceOf(ApiException.class);
        passwords.change(user.getId(), "validpassword1", "newvalidpassword1");
        assertThat(credentials.verifyCredentials("res5" + SUF, "newvalidpassword1", null)).isNotNull();
    }

    @Test
    void fourthResetRequestForTheSameEmailReturns429() {
        createUser("res6" + SUF);
        for (int i = 0; i < 3; i++) {
            assertThat(passwords.requestReset("res6" + SUF)).isNotBlank();
        }
        assertThatThrownBy(() -> passwords.requestReset("res6" + SUF))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getStatus().value()).isEqualTo(429);
    }

    @Test
    void resetLimitDoesNotRevealWhetherTheAccountExists() {
        // Count attempts for the SUBMITTED email whether it exists or not. If
        // only existing accounts counted, the 429 would become an existence oracle.
        String unknownEmail = "ghost" + SUF;
        for (int i = 0; i < 3; i++) {
            assertThat(passwords.requestReset(unknownEmail)).isNotBlank();
        }
        assertThatThrownBy(() -> passwords.requestReset(unknownEmail))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getStatus().value()).isEqualTo(429);
    }

    @Test
    void voluntaryChangePublishesPasswordChangedWithUserChangeTrigger() {
        User user = createUser("evt1" + SUF);
        passwords.change(user.getId(), "validpassword1", "newvalidpassword1");

        JsonNode payload = outboxPayload(findOutboxEvent(user.getId(), "PASSWORD_CHANGED", USERS_TOPIC));
        assertThat(payload.get("user_id").asText()).isEqualTo(user.getId().toString());
        assertThat(payload.get("trigger").asText()).isEqualTo("USER_CHANGE");
        assertThat(Instant.parse(payload.get("changed_at").asText())).isNotNull();
        // Exact field set: nothing credential-shaped can ride along.
        assertThat(payload.fieldNames()).toIterable()
                .containsExactlyInAnyOrder("user_id", "changed_at", "trigger");
        // The same fact is also written for the audit trail, with the same content.
        assertThat(outboxPayload(findOutboxEvent(user.getId(), "PASSWORD_CHANGED", AUDIT_TOPIC)))
                .isEqualTo(payload);

        JsonNode emailPayload = outboxPayload(findOutboxEvent(user.getId(), "EMAIL_PASSWORD_CHANGED"));
        assertThat(emailPayload.get("variables").get("firstNames").asText()).isEqualTo(user.getFirstNames());
    }

    @Test
    void confirmedResetPublishesPasswordChangedWithResetTrigger() {
        User user = createUser("evt2" + SUF);
        passwords.requestReset("evt2" + SUF);
        passwords.confirmReset(spy.lastToken(), "newvalidpassword1");

        JsonNode payload = outboxPayload(findOutboxEvent(user.getId(), "PASSWORD_CHANGED", USERS_TOPIC));
        assertThat(payload.get("trigger").asText()).isEqualTo("PASSWORD_RESET");
        assertThat(outboxPayload(findOutboxEvent(user.getId(), "PASSWORD_CHANGED", AUDIT_TOPIC)))
                .isEqualTo(payload);
        
        JsonNode emailPayload = outboxPayload(findOutboxEvent(user.getId(), "EMAIL_PASSWORD_CHANGED"));
        assertThat(emailPayload.get("variables").get("firstNames").asText()).isEqualTo(user.getFirstNames());
    }

    @Test
    void failedChangesPublishNoPasswordChanged() {
        User user = createUser("evt3" + SUF);
        assertThatThrownBy(() -> passwords.change(user.getId(), "wrongpassword12", "newvalidpassword1"))
                .isInstanceOf(ApiException.class);
        passwords.requestReset("evt3" + SUF);
        assertThatThrownBy(() -> passwords.confirmReset(spy.lastToken(), "short"))
                .isInstanceOf(ApiException.class);

        assertThat(countOutboxEvents(user.getId(), "PASSWORD_CHANGED")).isZero();
    }

    // Unlike the failures above, this one throws AFTER the event is written:
    // only publishing inside the reset's own transaction keeps it out.
    @Test
    void rolledBackResetPublishesNoPasswordChanged() {
        User user = createUser("evt4" + SUF);
        passwords.requestReset("evt4" + SUF);
        String token = spy.lastToken();

        assertThatThrownBy(() -> wrapper.runAndRollback(
                () -> passwords.confirmReset(token, "newvalidpassword1")))
                .isInstanceOf(RuntimeException.class);
        assertThat(countOutboxEvents(user.getId(), "PASSWORD_CHANGED")).isZero();

        passwords.confirmReset(token, "newvalidpassword1");
        assertThat(countOutboxEvents(user.getId(), "PASSWORD_CHANGED", USERS_TOPIC)).isEqualTo(1);
        assertThat(countOutboxEvents(user.getId(), "PASSWORD_CHANGED", AUDIT_TOPIC)).isEqualTo(1);
    }
}
