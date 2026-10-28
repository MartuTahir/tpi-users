package ar.edu.utn.frc.tup.p4.usersservice.auth;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.TokenResponse;
import ar.edu.utn.frc.tup.p4.usersservice.auth.entities.UserTotp;
import ar.edu.utn.frc.tup.p4.usersservice.auth.repositories.UserTotpRepository;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.AuthService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.TotpService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.DeviceHistoryStore;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.TokenStore;
import ar.edu.utn.frc.tup.p4.usersservice.config.CookieProperties;
import jakarta.servlet.http.Cookie;
import ar.edu.utn.frc.tup.p4.usersservice.auth.twofactor.SecretCipher;
import ar.edu.utn.frc.tup.p4.usersservice.auth.twofactor.TotpGenerator;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.OutboxRepository;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.entities.OutboxEvent;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ClientContext;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ErrorTypes;
import ar.edu.utn.frc.tup.p4.usersservice.support.FakeGoogleVerifier;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.GoogleLinkService;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.SecondaryEmailService;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.net.URI;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Signing in with Google: it finds the account by Google's id only, never
 * creates one, never sends a code, and issues the same session as a correct
 * second-factor code.
 */
@Import(FakeGoogleVerifier.Config.class)
class GoogleLoginIT extends AbstractIntegrationTest {

    private static final String SUF = UUID.randomUUID().toString();
    private static final String LINK = "EMAIL_GOOGLE_LINK_CODE";
    private static final String TWO_FA = "EMAIL_2FA";
    private static final String UPDATED = "GOOGLE_ACCOUNT_EMAIL_UPDATED";

    @Autowired AuthService auth;
    @Autowired GoogleLinkService google;
    @Autowired SecondaryEmailService secondary;
    @Autowired UserRepository users;
    @Autowired OutboxRepository outbox;
    @Autowired WebApplicationContext context;
    @Autowired TotpService totp;
    @Autowired UserTotpRepository totps;
    @Autowired SecretCipher cipher;
    @Autowired DeviceHistoryStore devices;
    @Autowired TokenStore sessions;
    @Autowired CookieProperties cookieProperties;

    @Test
    void aLinkedAccountSignsInWithTheSameSessionAndNoMailIsSent() {
        String sub = sub();
        User user = linked("gl-ok-" + SUF + "@utn.edu.ar", sub, gmail());
        long mailsBefore = count(user.getId(), TWO_FA);

        TokenResponse tokens = auth.loginWithGoogle(FakeGoogleVerifier.credential(sub, gmailOf(user)),
                ClientContext.NONE);

        assertThat(tokens.accessToken()).isNotBlank();
        assertThat(tokens.refreshToken()).isNotBlank();
        assertThat(count(user.getId(), TWO_FA)).isEqualTo(mailsBefore);
    }

    @Test
    void theHttpRouteSetsTheSameCookiesAsTheSecondFactor() throws Exception {
        String sub = sub();
        User user = linked("gl-http-" + SUF + "@utn.edu.ar", sub, gmail());
        String device = UUID.randomUUID().toString();
        MockMvc http = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();

        var response = http.perform(post("/api/users/public/platform/google")
                        .cookie(new Cookie("fu_did", device))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"credential\":\"" + FakeGoogleVerifier.credential(sub, gmailOf(user)) + "\"}"))
                .andExpect(status().isOk())
                .andExpect(header().stringValues("Set-Cookie",
                        org.hamcrest.Matchers.hasItems(
                                 org.hamcrest.Matchers.startsWith("fu_pat="),
                                 org.hamcrest.Matchers.startsWith("fu_prt="),
                                 org.hamcrest.Matchers.startsWith("fu_did=" + device + ";"))))
                .andReturn().getResponse();
        assertThat(response.getCookie("fu_did")).isNotNull().satisfies(cookie -> {
            assertThat(cookie.isHttpOnly()).isTrue();
            assertThat(cookie.getSecure()).isEqualTo(cookieProperties.secure());
            assertThat(cookie.getPath()).isEqualTo("/api/");
            assertThat(cookie.getAttribute("SameSite")).isEqualTo("Strict");
        });
        assertThat(response.getContentAsString()).contains("expires_in").doesNotContain("access_token", "refresh_token");
        assertThat(devices.devicesOf(user.getId(), Instant.now())).containsOnlyKeys(device);
        assertThat(sessions.findSessions(user.getId())).hasSize(1);
    }

    @Test
    void theHttpRouteAnswersTheTypesTheFrontendBranchesOn() throws Exception {
        MockMvc http = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();

        http.perform(post("/api/users/public/platform/google")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"credential\":\"" + FakeGoogleVerifier.credential(sub(), gmail()) + "\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.type").value("https://tpi.utn.frc/errors/google-not-linked"));
        http.perform(post("/api/users/public/platform/google")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"credential\":\"nope\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("https://tpi.utn.frc/errors/invalid-google-credential"));
    }

    @Test
    void aGoogleThatIsNotLinkedDoesNotCreateAnAccountNorLinkAnything() {
        long before = users.count();
        String gmail = gmail();

        assertType(() -> auth.loginWithGoogle(FakeGoogleVerifier.credential(sub(), gmail), ClientContext.NONE),
                ErrorTypes.GOOGLE_NOT_LINKED);

        assertThat(users.count()).isEqualTo(before);
        assertThat(users.findByOrganizationIdAndSecondaryEmailAndDeletedAtIsNull(null, gmail)).isEmpty();
    }

    @Test
    void anAddressThatIsSomeonesVerifiedBackupDoesNotSignInAndDoesNotLink() {
        String gmail = gmail();
        User owner = active("gl-backup-" + SUF + "@utn.edu.ar");
        owner.replaceSecondaryEmail(gmail);
        owner.markSecondaryEmailVerified();
        users.saveAndFlush(owner);

        assertType(() -> auth.loginWithGoogle(FakeGoogleVerifier.credential(sub(), gmail), ClientContext.NONE),
                ErrorTypes.GOOGLE_NOT_LINKED);

        assertThat(users.findById(owner.getId()).orElseThrow().isGoogleLinked()).isFalse();
    }

    @Test
    void anAccountPendingActivationGetsNoSession() {
        String sub = sub();
        User user = linked("gl-pend-" + SUF + "@utn.edu.ar", sub, gmail());
        user.forceStatusForTest(AccountStatus.PENDING_EMAIL);
        users.saveAndFlush(user);

        assertType(() -> auth.loginWithGoogle(FakeGoogleVerifier.credential(sub, gmailOf(user)),
                ClientContext.NONE), ErrorTypes.PENDING_ACCOUNT);
    }

    @Test
    void aDeactivatedAccountGetsNoSessionAndAnotherAccountCanTakeTheSub() {
        String sub = sub();
        User user = linked("gl-gone-" + SUF + "@utn.edu.ar", sub, gmail());
        String gmail = gmailOf(user);
        User toDeactivate = users.findById(user.getId()).orElseThrow();
        toDeactivate.deactivate();
        users.saveAndFlush(toDeactivate);

        assertType(() -> auth.loginWithGoogle(FakeGoogleVerifier.credential(sub, gmail), ClientContext.NONE),
                ErrorTypes.GOOGLE_NOT_LINKED);

        User other = active("gl-gone-b-" + SUF + "@utn.edu.ar");
        google.request(other.getId(), FakeGoogleVerifier.credential(sub, gmail()), false);
        google.confirm(other.getId(), codeOf(latest(other.getId(), LINK)));
        assertThat(users.findById(other.getId()).orElseThrow().getGoogleSub()).isEqualTo(sub);
    }

    @Test
    void aNewAddressForTheSameSubMovesTheMirroredBackupAndPublishesTheEvent() {
        String sub = sub();
        String oldGmail = gmail();
        User user = linked("gl-move-" + SUF + "@utn.edu.ar", sub, oldGmail);
        String newGmail = gmail();

        TokenResponse tokens = auth.loginWithGoogle(FakeGoogleVerifier.credential(sub, newGmail), ClientContext.NONE);

        assertThat(tokens.accessToken()).isNotBlank();
        User stored = users.findById(user.getId()).orElseThrow();
        assertThat(stored.getGoogleEmail()).isEqualTo(newGmail);
        assertThat(stored.getSecondaryEmail()).isEqualTo(newGmail);
        assertThat(stored.isSecondaryEmailVerified()).isTrue();
        JsonNode event = payload(latest(user.getId(), UPDATED));
        assertThat(event.get("google_sub").asText()).isEqualTo(sub);
        assertThat(event.get("previous_email").asText()).isEqualTo(oldGmail);
        assertThat(event.get("email").asText()).isEqualTo(newGmail);
    }

    @Test
    void theSameAddressPublishesNoUpdateEvent() {
        String sub = sub();
        String gmail = gmail();
        User user = linked("gl-same-" + SUF + "@utn.edu.ar", sub, gmail);

        auth.loginWithGoogle(FakeGoogleVerifier.credential(sub, gmail), ClientContext.NONE);

        assertThat(count(user.getId(), UPDATED)).isZero();
    }

    @Test
    void withoutABackupTheSignInOnlyUpdatesTheGoogleAddress() {
        String sub = sub();
        User user = linked("gl-empty-" + SUF + "@utn.edu.ar", sub, gmail());
        secondary.remove(user.getId());
        String newGmail = gmail();

        auth.loginWithGoogle(FakeGoogleVerifier.credential(sub, newGmail), ClientContext.NONE);

        User stored = users.findById(user.getId()).orElseThrow();
        assertThat(stored.getGoogleEmail()).isEqualTo(newGmail);
        assertThat(stored.getSecondaryEmail()).as("no backup is created").isNull();
        assertThat(count(user.getId(), UPDATED)).isEqualTo(1);
    }

    @Test
    void anAddressThatCannotBeUsedRefusesTheSignInKeepsTheLinkAndPublishesNothing() {
        String sub = sub();
        String gmail = gmail();
        User user = linked("gl-unusable-" + SUF + "@utn.edu.ar", sub, gmail);
        String taken = gmail();
        User owner = active("gl-unusable-b-" + SUF + "@utn.edu.ar");
        owner.replaceSecondaryEmail(taken);
        owner.markSecondaryEmailVerified();
        users.saveAndFlush(owner);

        assertType(() -> auth.loginWithGoogle(
                FakeGoogleVerifier.credential(sub, "me-" + SUF + "@utn.edu.ar"), ClientContext.NONE),
                ErrorTypes.GOOGLE_EMAIL_UNUSABLE);
        assertType(() -> auth.loginWithGoogle(FakeGoogleVerifier.credential(sub, taken), ClientContext.NONE),
                ErrorTypes.GOOGLE_EMAIL_UNUSABLE);

        User stored = users.findById(user.getId()).orElseThrow();
        assertThat(stored.getGoogleSub()).isEqualTo(sub);
        assertThat(stored.getGoogleEmail()).isEqualTo(gmail);
        assertThat(stored.getSecondaryEmail()).isEqualTo(gmail);
        assertThat(count(user.getId(), UPDATED)).isZero();
    }

    @Test
    void withoutABackupAnUnusableAddressKeepsTheLinkAndCreatesNoBackup() {
        String sub = sub();
        User user = linked("gl-unusable-e-" + SUF + "@utn.edu.ar", sub, gmail());
        secondary.remove(user.getId());
        String before = users.findById(user.getId()).orElseThrow().getGoogleEmail();

        assertType(() -> auth.loginWithGoogle(
                FakeGoogleVerifier.credential(sub, "me-" + SUF + "@utn.edu.ar"), ClientContext.NONE),
                ErrorTypes.GOOGLE_EMAIL_UNUSABLE);

        User stored = users.findById(user.getId()).orElseThrow();
        assertThat(stored.getGoogleSub()).isEqualTo(sub);
        assertThat(stored.getGoogleEmail()).isEqualTo(before);
        assertThat(stored.getSecondaryEmail()).isNull();
    }

    @Test
    void anInvalidCredentialIsRejectedWithoutCountingAgainstAnyone() {
        for (int attempt = 0; attempt < 8; attempt++) {
            assertType(() -> auth.loginWithGoogle("garbage", ClientContext.NONE),
                    ErrorTypes.INVALID_GOOGLE_CREDENTIAL);
        }
    }

    @Test
    void attemptsThatDoNotSignInKeepCountingPerGoogleAccount() {
        String sub = sub();
        for (int attempt = 0; attempt < 5; attempt++) {
            assertType(() -> auth.loginWithGoogle(FakeGoogleVerifier.credential(sub, gmail()), ClientContext.NONE),
                    ErrorTypes.GOOGLE_NOT_LINKED);
        }

        assertType(() -> auth.loginWithGoogle(FakeGoogleVerifier.credential(sub, gmail()), ClientContext.NONE),
                ErrorTypes.TOO_MANY_ATTEMPTS);
    }

    @Test
    void aSuccessfulSignInClearsTheBudget() {
        String sub = sub();
        User user = linked("gl-clear-" + SUF + "@utn.edu.ar", sub, gmail());
        String gmail = gmailOf(user);
        user.forceStatusForTest(AccountStatus.PENDING_EMAIL);
        users.saveAndFlush(user);
        for (int attempt = 0; attempt < 4; attempt++) {
            assertType(() -> auth.loginWithGoogle(FakeGoogleVerifier.credential(sub, gmail), ClientContext.NONE),
                    ErrorTypes.PENDING_ACCOUNT);
        }
        User ready = users.findById(user.getId()).orElseThrow();
        ready.forceStatusForTest(AccountStatus.ACTIVE);
        users.saveAndFlush(ready);
        auth.loginWithGoogle(FakeGoogleVerifier.credential(sub, gmail), ClientContext.NONE);

        ready = users.findById(user.getId()).orElseThrow();
        ready.forceStatusForTest(AccountStatus.PENDING_EMAIL);
        users.saveAndFlush(ready);
        for (int attempt = 0; attempt < 4; attempt++) {
            assertType(() -> auth.loginWithGoogle(FakeGoogleVerifier.credential(sub, gmail), ClientContext.NONE),
                    ErrorTypes.PENDING_ACCOUNT);
        }
    }

    // ---- helpers ---------------------------------------------------------------------------

    private User linked(String email, String sub, String gmail) {
        User user = active(email);
        google.request(user.getId(), FakeGoogleVerifier.credential(sub, gmail), false);
        google.confirm(user.getId(), codeOf(latest(user.getId(), LINK)));
        return users.findById(user.getId()).orElseThrow();
    }

    private User active(String email) {
        User user = User.create("Ana", "Perez", email, "hash", Role.STUDENT, "v1");
        user.forceStatusForTest(AccountStatus.ACTIVE);
        return users.saveAndFlush(user);
    }

    private static String gmail() {
        return "box-" + UUID.randomUUID() + "@gmail.com";
    }

    private static String gmailOf(User user) {
        return user.getGoogleEmail();
    }

    private static String sub() {
        return "sub-" + UUID.randomUUID();
    }

    private OutboxEvent latest(UUID userId, String eventType) {
        List<OutboxEvent> matches = outbox.findAll().stream()
                .filter(event -> userId.equals(event.getAggregateId()))
                .filter(event -> eventType.equals(event.getEventType()))
                .sorted(Comparator.comparing(OutboxEvent::getCreatedAt)
                        .thenComparing(OutboxEvent::getOutboxId))
                .toList();
        assertThat(matches).isNotEmpty();
        return matches.get(matches.size() - 1);
    }

    private long count(UUID userId, String eventType) {
        return outbox.findAll().stream()
                .filter(event -> userId.equals(event.getAggregateId()))
                .filter(event -> eventType.equals(event.getEventType()))
                .count();
    }

    private JsonNode payload(OutboxEvent event) {
        return outboxPayload(event);
    }

    private String codeOf(OutboxEvent event) {
        return payload(event).get("variables").get("code").asText();
    }

    private void assertType(Runnable call, URI type) {
        assertThatThrownBy(call::run)
                .isInstanceOf(ApiException.class)
                .extracting(error -> ((ApiException) error).getType())
                .isEqualTo(type);
    }

    /**
     * A product decision, pinned here on purpose: signing in with Google is its own factor, so
     * an account with TOTP active still gets its session. If the product wants TOTP enforced on
     * this route, this test is the one to change, deliberately (see SPEC-totp-second-factor.md).
     */
    @Test
    void anAccountWithTotpActiveStillSignsInWithGoogleByDecision() {
        String sub = sub();
        User user = linked("gl-totp-" + SUF + "@utn.edu.ar", sub, gmail());
        UserTotp enrolment = UserTotp.pending(user.getId(),
                cipher.encrypt(user.getId(), TotpGenerator.generateSecret()), Instant.now());
        enrolment.activate(Instant.now());
        totps.saveAndFlush(enrolment);
        assertThat(totp.isActive(user.getId())).as("the account really has TOTP on").isTrue();

        TokenResponse tokens = auth.loginWithGoogle(FakeGoogleVerifier.credential(sub, gmailOf(user)),
                ClientContext.NONE);

        assertThat(tokens.accessToken()).isNotBlank();
        assertThat(tokens.refreshToken()).isNotBlank();
    }
}
