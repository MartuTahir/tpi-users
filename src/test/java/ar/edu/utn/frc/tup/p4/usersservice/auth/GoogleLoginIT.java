package ar.edu.utn.frc.tup.p4.usersservice.auth;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.DeliveryChannel;
import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.LoginResponse;
import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.LoginResult;
import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.SecondFactorMethod;
import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.TokenResponse;
import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.VerifyResult;
import ar.edu.utn.frc.tup.p4.usersservice.auth.entities.UserTotp;
import ar.edu.utn.frc.tup.p4.usersservice.auth.repositories.UserTotpRepository;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.AuthService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.TotpService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.TrustedDeviceCookieService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.TrustedDeviceTransport;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.DeviceHistoryStore;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.TokenStore;
import ar.edu.utn.frc.tup.p4.usersservice.config.CookieProperties;
import jakarta.servlet.http.Cookie;
import ar.edu.utn.frc.tup.p4.usersservice.auth.twofactor.SecretCipher;
import ar.edu.utn.frc.tup.p4.usersservice.auth.twofactor.TotpGenerator;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.OutboxRepository;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.entities.OutboxEvent;
import ar.edu.utn.frc.tup.p4.usersservice.shared.parameters.IntegerParameterValue;
import ar.edu.utn.frc.tup.p4.usersservice.shared.parameters.TrustedDeviceLimitProvider;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ClientContext;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ErrorTypes;
import ar.edu.utn.frc.tup.p4.usersservice.support.FakeBackoffice;
import ar.edu.utn.frc.tup.p4.usersservice.support.FakeGoogleVerifier;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.GoogleLinkService;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.SecondaryEmailService;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.net.URI;
import java.time.Instant;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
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
 * creates one, and asks the second factor like after a password: a challenge,
 * unless the browser is a trusted device of the account.
 */
@Import({FakeGoogleVerifier.Config.class, TestOtpSpy.Config.class, FakeBackoffice.Config.class})
class GoogleLoginIT extends AbstractIntegrationTest {

    private static final String SUF = UUID.randomUUID().toString();
    private static final String LINK = "EMAIL_GOOGLE_LINK_CODE";
    private static final String TWO_FA = "EMAIL_2FA";
    private static final String UPDATED = "GOOGLE_ACCOUNT_EMAIL_UPDATED";

    @Autowired AuthService auth;
    @Autowired PasswordEncoder encoder;
    @Autowired GoogleLinkService google;
    @Autowired SecondaryEmailService secondary;
    @Autowired UserRepository users;
    @Autowired OrganizationRepository organizations;
    @Autowired OutboxRepository outbox;
    @Autowired WebApplicationContext context;
    @Autowired TotpService totp;
    @Autowired UserTotpRepository totps;
    @Autowired SecretCipher cipher;
    @Autowired DeviceHistoryStore devices;
    @Autowired TokenStore sessions;
    @Autowired CookieProperties cookieProperties;
    @Autowired TestOtpSpy otpSpy;
    @Autowired TrustedDeviceLimitProvider trustedLimit;

    private static final String BROWSER = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
            + "Chrome/126.0 Safari/537.36";
    private static final ClientContext CLIENT = new ClientContext("10.0.0.1", BROWSER);
    private static int limitVersion = 2000;

    @BeforeEach
    void trustedDevicesAreOn() {
        trustedLimit.reconcile(new IntegerParameterValue(5, ++limitVersion));
    }

    @Test
    void aLinkedAccountOnAnUntrustedBrowserIsAskedForTheEmailCode() {
        String sub = sub();
        User user = linked("gl-ok-" + SUF + "@utn.edu.ar", sub, gmail());
        long mailsBefore = count(user.getId(), TWO_FA);

        LoginResponse challenge = challengeOf(signIn(FakeGoogleVerifier.credential(sub, gmailOf(user))));

        assertThat(challenge.secondFactor()).isEqualTo(SecondFactorMethod.EMAIL);
        assertThat(challenge.challengeId()).isNotBlank();
        assertThat(challenge.maskedEmail()).isNotBlank();
        assertThat(challenge.rememberDeviceAllowed()).isTrue();
        assertThat(count(user.getId(), TWO_FA)).isEqualTo(mailsBefore + 1);
        assertThat(sessions.findSessions(user.getId())).as("no session before the code").isEmpty();
    }

    @Test
    void aGoogleChallengeNeitherOffersNorSendsTheCodeToTheGmailThatSignedIn() {
        String sub = sub();
        User user = linked("gl-alt-" + SUF + "@utn.edu.ar", sub, gmail());
        long mailsBefore = count(user.getId(), TWO_FA);
        LoginResponse challenge = challengeOf(signIn(FakeGoogleVerifier.credential(sub, gmailOf(user))));

        assertThat(challenge.alternateAvailable()).as("the Gmail is not offered").isFalse();
        assertThatThrownBy(() -> auth.sendAlternateCode(challenge.challengeId(), DeliveryChannel.SECONDARY, null))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getCode()).isEqualTo(ApiException.invalidCode().getCode()));
        assertThat(count(user.getId(), TWO_FA)).as("only the first code was mailed").isEqualTo(mailsBefore + 1);

        // The institutional mailbox is still where a new code can be asked for.
        var again = auth.sendAlternateCode(challenge.challengeId(), DeliveryChannel.INSTITUTIONAL, null);

        assertThat(again.channel()).isEqualTo(DeliveryChannel.INSTITUTIONAL);
        assertThat(count(user.getId(), TWO_FA)).isEqualTo(mailsBefore + 2);
    }

    @Test
    void thePasswordChallengeStillOffersTheGmailAsTheOtherMailbox() {
        User user = User.create("Ana", "Perez", "gl-pw-" + SUF + "@utn.edu.ar", encoder.encode("validpassword1"),
                Role.STUDENT, "v1");
        user.forceStatusForTest(AccountStatus.ACTIVE);
        user = users.saveAndFlush(user);
        google.request(user.getId(), FakeGoogleVerifier.credential(sub(), gmail()), false);
        google.confirm(user.getId(), codeOf(latest(user.getId(), LINK)));

        assertThat(auth.login(user.getEmail(), "validpassword1").alternateAvailable()).isTrue();
    }

    @Test
    void theEmailedCodeOfTheGoogleChallengeOpensTheSession() {
        String sub = sub();
        User user = linked("gl-code-" + SUF + "@utn.edu.ar", sub, gmail());
        LoginResponse challenge = challengeOf(signIn(FakeGoogleVerifier.credential(sub, gmailOf(user))));

        VerifyResult verified = auth.verifyTwoFactor(challenge.challengeId(), otpSpy.lastCode(), null, CLIENT,
                false, new Jar());

        assertThat(verified.tokens().accessToken()).isNotBlank();
        assertThat(verified.tokens().refreshToken()).isNotBlank();
        assertThat(verified.trustedDevice()).isFalse();
    }

    @Test
    void aTrustedBrowserSkipsTheCodeWithGoogleAndNoMailIsSent() {
        String sub = sub();
        User user = linked("gl-trusted-" + SUF + "@utn.edu.ar", sub, gmail());
        Jar browser = trustedBrowser(user, sub);
        long mailsBefore = count(user.getId(), TWO_FA);

        LoginResult result = signIn(FakeGoogleVerifier.credential(sub, gmailOf(user)), browser);

        assertThat(result).isInstanceOf(LoginResult.Session.class);
        TokenResponse tokens = ((LoginResult.Session) result).tokens();
        assertThat(tokens.accessToken()).isNotBlank();
        assertThat(tokens.refreshToken()).isNotBlank();
        assertThat(count(user.getId(), TWO_FA)).isEqualTo(mailsBefore);
    }

    @Test
    void aBrowserThatDidNotAskToBeRememberedIsAskedForTheCodeAgain() {
        String sub = sub();
        User user = linked("gl-forget-" + SUF + "@utn.edu.ar", sub, gmail());
        String credential = FakeGoogleVerifier.credential(sub, gmailOf(user));
        Jar browser = new Jar();
        LoginResponse first = challengeOf(signIn(credential, browser));
        auth.verifyTwoFactor(first.challengeId(), otpSpy.lastCode(), null, CLIENT, false, browser);

        LoginResponse second = challengeOf(signIn(credential, browser));

        assertThat(second.secondFactor()).isEqualTo(SecondFactorMethod.EMAIL);
        assertThat(browser.token(user.getId())).as("nothing was remembered").isNull();
    }

    @Test
    void theHttpRouteAnswersTheChallengeAndOpensNoSessionOnAnUntrustedBrowser() throws Exception {
        String sub = sub();
        User user = linked("gl-http-c-" + SUF + "@utn.edu.ar", sub, gmail());
        MockMvc http = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();

        var response = http.perform(post("/api/users/public/platform/google")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"credential\":\"" + FakeGoogleVerifier.credential(sub, gmailOf(user)) + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.challenge_id").isNotEmpty())
                .andExpect(jsonPath("$.second_factor").value("EMAIL"))
                .andExpect(jsonPath("$.remember_device_allowed").value(true))
                .andReturn().getResponse();

        assertThat(response.getHeaders("Set-Cookie"))
                .noneMatch(cookie -> cookie.startsWith("fu_pat=") || cookie.startsWith("fu_prt="));
        assertThat(response.getContentAsString()).doesNotContain("access_token", "refresh_token", "expires_in");
        assertThat(sessions.findSessions(user.getId())).isEmpty();
    }

    @Test
    void theHttpRouteSetsTheSessionCookiesWhenATrustedBrowserSkipsTheCode() throws Exception {
        String sub = sub();
        User user = linked("gl-http-" + SUF + "@utn.edu.ar", sub, gmail());
        Jar browser = trustedBrowser(user, sub);
        int sessionsBefore = sessions.findSessions(user.getId()).size();
        String device = UUID.randomUUID().toString();
        MockMvc http = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();

        var response = http.perform(post("/api/users/public/platform/google")
                        .cookie(new Cookie("fu_did", device))
                        .cookie(new Cookie(TrustedDeviceCookieService.nameFor(user.getId()), browser.token(user.getId())))
                        .header("User-Agent", BROWSER)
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
        assertThat(response.getContentAsString()).contains("expires_in", "trusted_device")
                .doesNotContain("access_token", "refresh_token");
        assertThat(devices.devicesOf(user.getId(), Instant.now())).containsKey(device);
        assertThat(sessions.findSessions(user.getId())).hasSize(sessionsBefore + 1);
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

        assertType(() -> signIn(FakeGoogleVerifier.credential(sub(), gmail)),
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

        assertType(() -> signIn(FakeGoogleVerifier.credential(sub(), gmail)),
                ErrorTypes.GOOGLE_NOT_LINKED);

        assertThat(users.findById(owner.getId()).orElseThrow().isGoogleLinked()).isFalse();
    }

    @Test
    void anAccountPendingActivationGetsNoSession() {
        String sub = sub();
        User user = linked("gl-pend-" + SUF + "@utn.edu.ar", sub, gmail());
        user.forceStatusForTest(AccountStatus.PENDING_EMAIL);
        users.saveAndFlush(user);

        assertType(() -> signIn(FakeGoogleVerifier.credential(sub, gmailOf(user))), ErrorTypes.PENDING_ACCOUNT);
    }

    @Test
    void aSuspendedAccountIsNamedAndItsRetriesNeverHitTheAttemptLimit() {
        String sub = sub();
        User user = linked("gl-susp-" + SUF + "@utn.edu.ar", sub, gmail());
        user.forceStatusForTest(AccountStatus.SUSPENDED);
        users.saveAndFlush(user);
        String credential = FakeGoogleVerifier.credential(sub, gmailOf(user));

        // One more than the failure budget: the proven Google identity clears the count
        // every time, so the answer stays the suspension and never turns into a lock.
        for (int attempt = 0; attempt <= 5; attempt++) {
            assertType(() -> signIn(credential), ErrorTypes.ACCOUNT_SUSPENDED);
        }
    }

    @Test
    void aDeactivatedAccountGetsNoSessionAndAnotherAccountCanTakeTheSub() {
        String sub = sub();
        User user = linked("gl-gone-" + SUF + "@utn.edu.ar", sub, gmail());
        String gmail = gmailOf(user);
        User toDeactivate = users.findById(user.getId()).orElseThrow();
        toDeactivate.deactivate();
        users.saveAndFlush(toDeactivate);

        assertType(() -> signIn(FakeGoogleVerifier.credential(sub, gmail)),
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

        assertThat(signIn(FakeGoogleVerifier.credential(sub, newGmail))).isInstanceOf(LoginResult.Challenge.class);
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

        signIn(FakeGoogleVerifier.credential(sub, gmail));

        assertThat(count(user.getId(), UPDATED)).isZero();
    }

    @Test
    void withoutABackupTheSignInOnlyUpdatesTheGoogleAddress() {
        String sub = sub();
        User user = linked("gl-empty-" + SUF + "@utn.edu.ar", sub, gmail());
        secondary.remove(user.getId());
        String newGmail = gmail();

        signIn(FakeGoogleVerifier.credential(sub, newGmail));

        User stored = users.findById(user.getId()).orElseThrow();
        assertThat(stored.getGoogleEmail()).isEqualTo(newGmail);
        assertThat(stored.getSecondaryEmail()).as("no backup is created").isNull();
        assertThat(count(user.getId(), UPDATED)).isEqualTo(1);
    }

    // Any domain can follow Google now; what cannot is an address another account of the organization
    // already uses, as its main or its backup e-mail.
    @Test
    void anAddressThatCannotBeUsedRefusesTheSignInKeepsTheLinkAndPublishesNothing() {
        Organization organization = organization();
        UUID organizationId = organization.getId();
        String sub = sub();
        String gmail = gmail();
        User user = linkedIn(organization, "gl-unusable-" + SUF + "@" + FakeBackoffice.DOMAIN, sub, gmail);
        String taken = gmail();
        User owner = activeIn(organization, "gl-unusable-b-" + SUF + "@" + FakeBackoffice.DOMAIN);
        owner.replaceSecondaryEmail(taken);
        owner.markSecondaryEmailVerified();
        users.saveAndFlush(owner);

        assertType(() -> signIn(FakeGoogleVerifier.credential(sub, owner.getEmail()), organizationId),
                ErrorTypes.GOOGLE_EMAIL_UNUSABLE);
        assertType(() -> signIn(FakeGoogleVerifier.credential(sub, taken), organizationId),
                ErrorTypes.GOOGLE_EMAIL_UNUSABLE);

        User stored = users.findById(user.getId()).orElseThrow();
        assertThat(stored.getGoogleSub()).isEqualTo(sub);
        assertThat(stored.getGoogleEmail()).isEqualTo(gmail);
        assertThat(stored.getSecondaryEmail()).isEqualTo(gmail);
        assertThat(count(user.getId(), UPDATED)).isZero();
    }

    @Test
    void withoutABackupAnUnusableAddressKeepsTheLinkAndCreatesNoBackup() {
        Organization organization = organization();
        String sub = sub();
        User user = linkedIn(organization, "gl-unusable-e-" + SUF + "@" + FakeBackoffice.DOMAIN, sub, gmail());
        secondary.remove(user.getId());
        String before = users.findById(user.getId()).orElseThrow().getGoogleEmail();
        String colleague = activeIn(organization, "gl-unusable-f-" + SUF + "@" + FakeBackoffice.DOMAIN).getEmail();

        assertType(() -> signIn(FakeGoogleVerifier.credential(sub, colleague), organization.getId()),
                ErrorTypes.GOOGLE_EMAIL_UNUSABLE);

        User stored = users.findById(user.getId()).orElseThrow();
        assertThat(stored.getGoogleSub()).isEqualTo(sub);
        assertThat(stored.getGoogleEmail()).isEqualTo(before);
        assertThat(stored.getSecondaryEmail()).isNull();
    }

    @Test
    void anInvalidCredentialIsRejectedWithoutCountingAgainstAnyone() {
        for (int attempt = 0; attempt < 8; attempt++) {
            assertType(() -> signIn("garbage"),
                    ErrorTypes.INVALID_GOOGLE_CREDENTIAL);
        }
    }

    @Test
    void attemptsThatDoNotSignInKeepCountingPerGoogleAccount() {
        String sub = sub();
        for (int attempt = 0; attempt < 5; attempt++) {
            assertType(() -> signIn(FakeGoogleVerifier.credential(sub, gmail())),
                    ErrorTypes.GOOGLE_NOT_LINKED);
        }

        assertType(() -> signIn(FakeGoogleVerifier.credential(sub, gmail())),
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
            assertType(() -> signIn(FakeGoogleVerifier.credential(sub, gmail)),
                    ErrorTypes.PENDING_ACCOUNT);
        }
        User ready = users.findById(user.getId()).orElseThrow();
        ready.forceStatusForTest(AccountStatus.ACTIVE);
        users.saveAndFlush(ready);
        signIn(FakeGoogleVerifier.credential(sub, gmail));

        ready = users.findById(user.getId()).orElseThrow();
        ready.forceStatusForTest(AccountStatus.PENDING_EMAIL);
        users.saveAndFlush(ready);
        for (int attempt = 0; attempt < 4; attempt++) {
            assertType(() -> signIn(FakeGoogleVerifier.credential(sub, gmail)),
                    ErrorTypes.PENDING_ACCOUNT);
        }
    }

    // ---- helpers ---------------------------------------------------------------------------

    /** The trusted-device cookie jar of one browser: what a response wrote, the next request reads. */
    private static final class Jar implements TrustedDeviceTransport {
        private final Map<UUID, String> tokens = new HashMap<>();

        @Override
        public String read(UUID userId) {
            return tokens.get(userId);
        }

        @Override
        public void write(UUID userId, String token) {
            tokens.put(userId, token);
        }

        @Override
        public void clear(UUID userId) {
            tokens.remove(userId);
        }

        String token(UUID userId) {
            return tokens.get(userId);
        }
    }

    private LoginResult signIn(String credential) {
        return signIn(credential, new Jar());
    }

    private LoginResult signIn(String credential, TrustedDeviceTransport browser) {
        return auth.loginWithGoogle(credential, CLIENT, null, browser);
    }

    private LoginResult signIn(String credential, UUID organizationId) {
        return auth.loginWithGoogle(credential, CLIENT, organizationId, new Jar());
    }

    private Organization organization() {
        return organizations.saveAndFlush(
                Organization.create("gl-" + UUID.randomUUID().toString().substring(0, 8), "Google IT"));
    }

    private User activeIn(Organization organization, String email) {
        User user = User.createForOrganization(organization.getId(), "Ana", "Perez", email, "hash", Role.STUDENT, "v1");
        user.forceStatusForTest(AccountStatus.ACTIVE);
        return users.saveAndFlush(user);
    }

    private User linkedIn(Organization organization, String email, String sub, String gmail) {
        User user = activeIn(organization, email);
        google.request(user.getId(), FakeGoogleVerifier.credential(sub, gmail), false);
        google.confirm(user.getId(), codeOf(latest(user.getId(), LINK)));
        return users.findById(user.getId()).orElseThrow();
    }

    private static LoginResponse challengeOf(LoginResult result) {
        assertThat(result).isInstanceOf(LoginResult.Challenge.class);
        return ((LoginResult.Challenge) result).response();
    }

    /** A browser that passed the code once and asked to be remembered, as a person does. */
    private Jar trustedBrowser(User user, String sub) {
        Jar browser = new Jar();
        LoginResponse challenge = challengeOf(signIn(FakeGoogleVerifier.credential(sub, gmailOf(user)), browser));
        VerifyResult verified = auth.verifyTwoFactor(challenge.challengeId(), otpSpy.lastCode(), null, CLIENT,
                true, browser);
        assertThat(verified.trustedDevice()).as("the browser was remembered").isTrue();
        return browser;
    }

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
     * Google replaces the password, not the second factor: an account with TOTP active is asked
     * for the code of its authenticator app, and no email is sent.
     */
    @Test
    void anAccountWithTotpActiveIsAskedForTheAppCodeWithGoogle() {
        String sub = sub();
        User user = linked("gl-totp-" + SUF + "@utn.edu.ar", sub, gmail());
        UserTotp enrolment = UserTotp.pending(user.getId(),
                cipher.encrypt(user.getId(), TotpGenerator.generateSecret()), Instant.now());
        enrolment.activate(Instant.now());
        totps.saveAndFlush(enrolment);
        assertThat(totp.isActive(user.getId())).as("the account really has TOTP on").isTrue();
        long mailsBefore = count(user.getId(), TWO_FA);

        LoginResponse challenge = challengeOf(signIn(FakeGoogleVerifier.credential(sub, gmailOf(user))));

        assertThat(challenge.secondFactor()).isEqualTo(SecondFactorMethod.TOTP);
        assertThat(challenge.maskedEmail()).isNull();
        assertThat(count(user.getId(), TWO_FA)).isEqualTo(mailsBefore);
        assertThat(sessions.findSessions(user.getId())).isEmpty();
    }
}
