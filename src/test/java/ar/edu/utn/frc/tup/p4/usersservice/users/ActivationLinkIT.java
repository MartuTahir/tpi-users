package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.support.FakeBackoffice;
import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.EphemeralTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.shared.tx.RollbackWrapper;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.TokenHashing;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ErrorTypes;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.EmailWhitelist;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.TermsVersionStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.EmailWhitelistRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.TermsVersionRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.RegistrationService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.util.UUID;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * RF-USR-04 - step 2: proving possession of the e-mail is a single-use LINK,
 * single use. This IT covers release criterion #26.
 */
@Import({TestActivationSpy.Config.class, RollbackWrapper.Config.class, TestRosterStub.Config.class, FakeBackoffice.Config.class})
class ActivationLinkIT extends AbstractIntegrationTest {

    private static final UUID TUP_ID = UUID.fromString("00000000-0000-4000-8000-000000000001");

    @Autowired RegistrationService registration;
    @Autowired EphemeralTokenService ephemeralTokens;
    @Autowired UserRepository repo;
    @Autowired EmailWhitelistRepository whitelist;
    @Autowired TestActivationSpy mailSpy;
    @Autowired StringRedisTemplate redis;
    @Autowired RollbackWrapper wrapper;
    @Autowired TestRosterStub roster;
    @Autowired TermsVersionRepository terms;

    @BeforeEach
    void resetRosterStub() {
        roster.reset();
    }

    /** Reads the live version dynamically; see RegistrationIT for why. */
    private String currentTermsVersion() {
        return terms.findByStatusAndDeletedAtIsNull(TermsVersionStatus.ACTIVE).orElseThrow().getVersionCode();
    }

    private void registerStudent(String email) {
        roster.answer(ar.edu.utn.frc.tup.p4.usersservice.users.courses.RosterMembership.MEMBER);
        registration.registerStudent("Ana", "Perez", uniqueLegajo(), email,
                "validpassword1", "PROG4-2026-A1", currentTermsVersion(), TUP_ID);
    }

    private void activateStudent(String token) {
        roster.answer(ar.edu.utn.frc.tup.p4.usersservice.users.courses.RosterMembership.UNAVAILABLE);
        registration.activate(token, TUP_ID);
    }

    private static String uniqueLegajo() {
        return "L" + java.util.UUID.randomUUID().toString().substring(0, 12);
    }

    private AccountStatus statusOf(String email) {
        return repo.findByOrganizationIdAndEmailAndDeletedAtIsNull(TUP_ID, email).orElseThrow().getAccountStatus();
    }

    private AccountStatus platformStatus(String email) {
        return repo.findByOrganizationIdAndEmailAndDeletedAtIsNull(null, email).orElseThrow().getAccountStatus();
    }

    /**
     * /resend-activation is PUBLIC and sends mail, exactly like
     * /password/reset — and only the second one had a budget. The gateway's
     * per-IP bucket is not a substitute: it protects the SERVICE from a flood,
     * not a MAILBOX from being targeted, because the attacker changes IP and
     * keeps going against the same address. Every request also appends a row
     * to outbox_events.
     *
     * Counted per e-mail, over ATTEMPTS: there is no successful outcome that
     * could clear the budget, since the response is constant by design.
     */
    @Test
    void resend_activation_is_capped_per_email() {
        String email = "resend-" + java.util.UUID.randomUUID() + "@frc.utn.edu.ar";
        registerStudent(email);

        // activation-max-requests = 3 in the test profile.
        for (int i = 0; i < 3; i++) {
            registration.resendActivation(email, TUP_ID);
        }

        assertThatThrownBy(() -> registration.resendActivation(email, TUP_ID))
                .isInstanceOf(ApiException.class)
                .hasFieldOrPropertyWithValue("type", ErrorTypes.TOO_MANY_ATTEMPTS);
    }

    /**
     * The budget is counted against the address AS GIVEN, so an unknown one
     * burns it too. Otherwise only registered addresses would ever hit the
     * limit, and hitting it would answer the question the constant response
     * exists to refuse.
     */
    @Test
    void the_cap_also_applies_to_an_address_that_does_not_exist() {
        String unknown = "nobody-" + java.util.UUID.randomUUID() + "@frc.utn.edu.ar";

        for (int i = 0; i < 3; i++) {
            assertThat(registration.resendActivation(unknown, TUP_ID)).isNotBlank();
        }

        assertThatThrownBy(() -> registration.resendActivation(unknown, TUP_ID))
                .isInstanceOf(ApiException.class)
                .hasFieldOrPropertyWithValue("type", ErrorTypes.TOO_MANY_ATTEMPTS);
    }

    @Test
    void the_correct_link_activates_the_account() {
        registerStudent("act1@frc.utn.edu.ar");
        assertThat(statusOf("act1@frc.utn.edu.ar")).isEqualTo(AccountStatus.PENDING_EMAIL);

        activateStudent(mailSpy.latestActivationToken());

        // STUDENT -> PENDING_COURSE, not ACTIVE: Courses still has to validate the legajo.
        assertThat(statusOf("act1@frc.utn.edu.ar")).isEqualTo(AccountStatus.PENDING_COURSE);
    }

    @Test
    void pending_staff_can_resend_the_old_activation_link() {
        String email = "legacy-resend-" + UUID.randomUUID() + "@frc.utn.edu.ar";
        whitelist.saveAndFlush(EmailWhitelist.create(email, Role.PROFESSOR, UUID.randomUUID()));
        repo.saveAndFlush(User.create("First", "Last", email, "hash", Role.PROFESSOR, "v1"));

        registration.resendActivation(email, null);

        registration.activate(mailSpy.latestActivationToken(), null);
        assertThat(platformStatus(email)).isEqualTo(AccountStatus.ACTIVE);
    }

    @Test
    void legacy_staff_activation_fails_after_whitelist_removal() {
        String email = "legacy-activate-" + UUID.randomUUID() + "@frc.utn.edu.ar";
        EmailWhitelist entry = whitelist.saveAndFlush(EmailWhitelist.create(email, Role.PROFESSOR, UUID.randomUUID()));
        User pending = repo.saveAndFlush(User.create("First", "Last", email, "hash", Role.PROFESSOR, "v1"));
        String activationToken = UUID.randomUUID().toString();
        ephemeralTokens.save("activacion:platform:" + TokenHashing.sha256Base64Url(activationToken),
                pending.getId().toString(), Duration.ofHours(24));
        entry.remove();
        whitelist.saveAndFlush(entry);

        assertThatThrownBy(() -> registration.activate(activationToken, null))
                .isInstanceOf(ApiException.class)
                .hasFieldOrPropertyWithValue("type", ErrorTypes.INVALID_LINK);
        assertThat(repo.findByIdAndDeletedAtIsNull(pending.getId()).orElseThrow().getAccountStatus())
                .isEqualTo(AccountStatus.PENDING_EMAIL);
    }

    @Test
    void a_whitelisted_admin_activates_through_the_legacy_link() {
        String email = "legacy-admin-" + UUID.randomUUID() + "@frc.utn.edu.ar";
        whitelist.saveAndFlush(EmailWhitelist.create(email, Role.ADMIN, UUID.randomUUID()));
        User pending = repo.saveAndFlush(User.create("First", "Last", email, "hash", Role.ADMIN, "v1"));
        String activationToken = UUID.randomUUID().toString();
        ephemeralTokens.save("activacion:platform:" + TokenHashing.sha256Base64Url(activationToken),
                pending.getId().toString(), Duration.ofHours(24));

        registration.activate(activationToken, null);

        assertThat(platformStatus(email)).isEqualTo(AccountStatus.ACTIVE);
    }

    @Test
    void an_admin_without_a_whitelist_entry_cannot_activate_through_the_legacy_link() {
        String email = "legacy-admin-unlisted-" + UUID.randomUUID() + "@frc.utn.edu.ar";
        EmailWhitelist entry = whitelist.saveAndFlush(EmailWhitelist.create(email, Role.ADMIN, UUID.randomUUID()));
        User pending = repo.saveAndFlush(User.create("First", "Last", email, "hash", Role.ADMIN, "v1"));
        String activationToken = UUID.randomUUID().toString();
        ephemeralTokens.save("activacion:platform:" + TokenHashing.sha256Base64Url(activationToken),
                pending.getId().toString(), Duration.ofHours(24));
        entry.remove();
        whitelist.saveAndFlush(entry);

        assertThatThrownBy(() -> registration.activate(activationToken, null))
                .isInstanceOf(ApiException.class)
                .hasFieldOrPropertyWithValue("type", ErrorTypes.INVALID_LINK);
        assertThat(platformStatus(email)).isEqualTo(AccountStatus.PENDING_EMAIL);
    }

    @Test
    void the_link_can_be_used_only_ONCE() {
        // The second click can neither reactivate nor leak that the account exists.
        registerStudent("act2@frc.utn.edu.ar");
        String token = mailSpy.latestActivationToken();

        activateStudent(token);
        assertThatThrownBy(() -> activateStudent(token)).isInstanceOf(ApiException.class);
    }

    @Test
    void used_and_nonexistent_links_return_THE_SAME_response() {
        // Anti-enumeration: the detail does not distinguish expired, used, or fabricated links.
        registerStudent("act3@frc.utn.edu.ar");
        String token = mailSpy.latestActivationToken();
        activateStudent(token);

        String used = capture(() -> activateStudent(token));
        String fabricated = capture(() -> activateStudent("nonexistent-token-with-sufficient-length"));
        assertThat(used).isEqualTo(fabricated);
    }

    @Test
    void resending_generates_a_new_link_and_invalidates_the_previous_one() {
        // Without the per-e-mail index the old link would stay alive in parallel.
        registerStudent("act4@frc.utn.edu.ar");
        String oldToken = mailSpy.latestActivationToken();

        registration.resendActivation("act4@frc.utn.edu.ar", TUP_ID);
        String newToken = mailSpy.latestActivationToken();

        assertThat(newToken).isNotEqualTo(oldToken);
        assertThatThrownBy(() -> activateStudent(oldToken)).isInstanceOf(ApiException.class);

        activateStudent(newToken);
        assertThat(statusOf("act4@frc.utn.edu.ar")).isEqualTo(AccountStatus.PENDING_COURSE);
    }

    @Test
    void resending_to_an_unknown_email_returns_the_same_response_as_a_real_one() {
        registerStudent("act5@frc.utn.edu.ar");
        assertThat(registration.resendActivation("nobody@frc.utn.edu.ar", TUP_ID))
                .isEqualTo(registration.resendActivation("act5@frc.utn.edu.ar", TUP_ID));
    }

    @Test
    void the_token_is_not_stored_in_plaintext() {
        // Whoever can read Redis must not be able to activate other people's accounts.
        registerStudent("act6@frc.utn.edu.ar");
        String token = mailSpy.latestActivationToken();

        String hashedKey = "activacion:" + TUP_ID + ":" + TokenHashing.sha256Base64Url(token);
        assertThat(redis.hasKey(hashedKey)).isTrue();
        assertThat(redis.hasKey("activacion:" + TUP_ID + ":" + token)).isFalse();
        activateStudent(token);   // The token from the email still works.
        assertThat(statusOf("act6@frc.utn.edu.ar")).isEqualTo(AccountStatus.PENDING_COURSE);
    }

    @Test
    void missingInvitationCodeReturnsAControlledError() {
        String email = "act7@frc.utn.edu.ar";
        registerStudent(email);
        String token = mailSpy.latestActivationToken();
        redis.delete("invitacion:00000000-0000-4000-8000-000000000001:" + email);

        assertThatThrownBy(() -> activateStudent(token))
                .isInstanceOf(ApiException.class)
                .isNotInstanceOf(NullPointerException.class);
        assertThat(statusOf(email)).isEqualTo(AccountStatus.PENDING_EMAIL);
    }

    @Test
    void activate_does_not_burn_the_token_when_the_transaction_rolls_back() {
        String email = "fix1-" + UUID.randomUUID() + "@frc.utn.edu.ar";
        registerStudent(email);
        String token = mailSpy.latestActivationToken();

        assertThatThrownBy(() -> wrapper.runAndRollback(() -> activateStudent(token)))
                .isInstanceOf(RuntimeException.class);

        // The account did not activate AND the link is back in Redis: the SAME
        // link still works. This is the bug DEC-47 fixes.
        assertThat(statusOf(email)).isEqualTo(AccountStatus.PENDING_EMAIL);
        activateStudent(token);
        assertThat(statusOf(email)).isEqualTo(AccountStatus.PENDING_COURSE);
    }

    @Test
    void activate_restores_the_link_when_the_business_work_fails() {
        String email = "fix2-" + UUID.randomUUID() + "@frc.utn.edu.ar";
        registerStudent(email);
        String token = mailSpy.latestActivationToken();
        // The REQUEST_PENDING mail inside activate() fails IN the transaction
        // (@Transactional(MANDATORY) on the spy's send), forcing a real rollback.
        mailSpy.failNextSendOnce();

        assertThatThrownBy(() -> activateStudent(token)).isInstanceOf(RuntimeException.class);

        assertThat(statusOf(email)).isEqualTo(AccountStatus.PENDING_EMAIL);
        activateStudent(token);   // Without the switch: the link still serves.
        assertThat(statusOf(email)).isEqualTo(AccountStatus.PENDING_COURSE);
    }

    private String capture(Runnable action) {
        try { action.run(); return "did-not-fail"; } catch (ApiException e) { return e.getMessage(); }
    }
}
