package ar.edu.utn.frc.tup.p4.usersservice.auth;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.repositories.UserTotpRepository;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.TokenStore;
import ar.edu.utn.frc.tup.p4.usersservice.auth.twofactor.SecretCipher;
import ar.edu.utn.frc.tup.p4.usersservice.auth.twofactor.TotpGenerator;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ErrorTypes;
import ar.edu.utn.frc.tup.p4.usersservice.support.MutableClock;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The /me/totp endpoints end to end: gateway headers in, problem+json out. */
@Import(TotpEndpointsIT.TestClock.class)
class TotpEndpointsIT extends AbstractIntegrationTest {

    private static final String BASE = "/api/users/me/totp";
    private static final String PASSWORD = "validpassword1";
    private static final Instant START = Instant.parse("2026-01-01T00:00:00Z");
    private static final ObjectMapper JSON = new ObjectMapper();

    /** Replaces the system clock for this test class only. */
    @TestConfiguration
    static class TestClock {
        @Bean
        @Primary
        MutableClock testClock() {
            return new MutableClock(START);
        }
    }

    @Autowired WebApplicationContext context;
    @Autowired UserRepository users;
    @Autowired PasswordEncoder encoder;
    @Autowired UserTotpRepository totps;
    @Autowired SecretCipher cipher;
    @Autowired MutableClock clock;
    @Autowired TokenStore store;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        clock.set(START);
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    private User newUser() {
        User user = User.create("Ana", "Perez", "ep" + UUID.randomUUID() + "@utn.edu.ar",
                encoder.encode(PASSWORD), Role.STUDENT, "v1");
        user.forceStatusForTest(AccountStatus.ACTIVE);
        user.completeOnboarding(true);
        user.clearFirstLogin();
        return users.saveAndFlush(user);
    }

    private static MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder builder, User user) {
        return builder.header("X-Principal-Type", "user")
                .header("X-User-Id", user.getId().toString())
                .header("X-User-Roles", "STUDENT");
    }

    private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder builder, String body) {
        return builder.contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private String codeNow(User user) {
        byte[] secret = cipher.decrypt(user.getId(),
                totps.findByUserIdAndDisabledAtIsNull(user.getId()).orElseThrow().sealed());
        return TotpGenerator.code(secret, TotpGenerator.step(clock.instant()));
    }

    private void nextStep() {
        clock.advance(Duration.ofSeconds(TotpGenerator.PERIOD_SECONDS));
    }

    private void setup(User user) throws Exception {
        mvc.perform(json(as(post(BASE + "/setup"), user), "{\"password\":\"" + PASSWORD + "\"}")).andExpect(status().isOk());
    }

    /** Sets up and confirms; returns the recovery codes. */
    private JsonNode activate(User user) throws Exception {
        setup(user);
        MvcResult result = mvc.perform(json(as(post(BASE + "/confirm"), user),
                        "{\"code\":\"" + codeNow(user) + "\"}"))
                .andExpect(status().isOk()).andReturn();
        nextStep();
        return JSON.readTree(result.getResponse().getContentAsString()).get("recovery_codes");
    }

    @Test
    void aFreshUserHasNothingEnabled() throws Exception {
        mvc.perform(as(get(BASE), newUser()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(false))
                .andExpect(jsonPath("$.pending").value(false))
                .andExpect(jsonPath("$.recovery_codes_remaining").value(0));
    }

    @Test
    void aServicePrincipalIsRefused() throws Exception {
        mvc.perform(get(BASE).header("X-Principal-Type", "service").header("X-Service-Id", "svc"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.type").value(ErrorTypes.ACCESS_DENIED.toString()));
    }

    @Test
    void aRequestWithoutIdentityIsRefused() throws Exception {
        mvc.perform(get(BASE)).andExpect(status().isUnauthorized());
    }

    @Test
    void setupReturnsTheSecretAndTheUriAndIsNotCached() throws Exception {
        User user = newUser();

        mvc.perform(json(as(post(BASE + "/setup"), user), "{\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(jsonPath("$.secret").value(org.hamcrest.Matchers.matchesPattern("[A-Z2-7]{32}")))
                .andExpect(jsonPath("$.otpauth_uri").value(containsString("otpauth://totp/UTN%20FRC%20TUP:")));

        mvc.perform(as(get(BASE), user))
                .andExpect(jsonPath("$.enabled").value(false))
                .andExpect(jsonPath("$.pending").value(true));
    }

    @Test
    void confirmWithAWrongCodeIsRejectedAndNothingTurnsOn() throws Exception {
        User user = newUser();
        setup(user);

        mvc.perform(json(as(post(BASE + "/confirm"), user), "{\"code\":\"000000\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value(ErrorTypes.INVALID_CODE.toString()));

        mvc.perform(as(get(BASE), user)).andExpect(jsonPath("$.enabled").value(false));
    }

    @Test
    void confirmWithABadlyShapedCodeFailsValidation() throws Exception {
        User user = newUser();
        setup(user);

        mvc.perform(json(as(post(BASE + "/confirm"), user), "{\"code\":\"abc\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value(ErrorTypes.VALIDATION.toString()));
    }

    @Test
    void confirmWithoutASetupIsAConflict() throws Exception {
        mvc.perform(json(as(post(BASE + "/confirm"), newUser()), "{\"code\":\"123456\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.type").value(ErrorTypes.TOTP_SETUP_REQUIRED.toString()));
    }

    @Test
    void confirmTurnsTotpOnAndReturnsTenRecoveryCodesWithoutCaching() throws Exception {
        User user = newUser();
        setup(user);

        mvc.perform(json(as(post(BASE + "/confirm"), user), "{\"code\":\"" + codeNow(user) + "\"}"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(jsonPath("$.recovery_codes.length()").value(10));

        mvc.perform(as(get(BASE), user))
                .andExpect(jsonPath("$.enabled").value(true))
                .andExpect(jsonPath("$.pending").value(false))
                .andExpect(jsonPath("$.recovery_codes_remaining").value(10));
    }

    @Test
    void setupWhileActiveIsAConflict() throws Exception {
        User user = newUser();
        activate(user);

        mvc.perform(json(as(post(BASE + "/setup"), user), "{\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.type").value(ErrorTypes.TOTP_ALREADY_ACTIVE.toString()));
    }

    @Test
    void regeneratingWithAnAppCodeReturnsANewSet() throws Exception {
        User user = newUser();
        JsonNode old = activate(user);

        MvcResult result = mvc.perform(json(as(post(BASE + "/recovery-codes"), user),
                        "{\"code\":\"" + codeNow(user) + "\"}"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(jsonPath("$.recovery_codes.length()").value(10))
                .andReturn();

        JsonNode fresh = JSON.readTree(result.getResponse().getContentAsString()).get("recovery_codes");
        assertThat(fresh.get(0).asText()).isNotEqualTo(old.get(0).asText());
    }

    @Test
    void regeneratingWithARecoveryCodeIsRejected() throws Exception {
        User user = newUser();
        JsonNode codes = activate(user);

        mvc.perform(json(as(post(BASE + "/recovery-codes"), user),
                        "{\"code\":\"" + codes.get(0).asText() + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value(ErrorTypes.VALIDATION.toString()));
    }

    @Test
    void regeneratingWithoutTotpIsAConflict() throws Exception {
        mvc.perform(json(as(post(BASE + "/recovery-codes"), newUser()), "{\"code\":\"123456\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.type").value(ErrorTypes.TOTP_NOT_ACTIVE.toString()));
    }

    @Test
    void disablingWithoutABodyFailsValidation() throws Exception {
        User user = newUser();
        activate(user);

        mvc.perform(as(delete(BASE), user).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value(ErrorTypes.VALIDATION.toString()));
    }

    @Test
    void disablingWithAWrongPasswordIsRefusedAndTotpStaysOn() throws Exception {
        User user = newUser();
        activate(user);

        mvc.perform(json(as(delete(BASE), user),
                        "{\"password\":\"wrong-password\",\"code\":\"" + codeNow(user) + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value(ErrorTypes.INVALID_PASSWORD.toString()));

        mvc.perform(as(get(BASE), user)).andExpect(jsonPath("$.enabled").value(true));
    }

    @Test
    void disablingWithAWrongCodeIsRejected() throws Exception {
        User user = newUser();
        activate(user);

        mvc.perform(json(as(delete(BASE), user), "{\"password\":\"" + PASSWORD + "\",\"code\":\"000000\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value(ErrorTypes.INVALID_CODE.toString()));

        mvc.perform(as(get(BASE), user)).andExpect(jsonPath("$.enabled").value(true));
    }

    @Test
    void disablingWithThePasswordAndACodeTurnsItOff() throws Exception {
        User user = newUser();
        activate(user);

        mvc.perform(json(as(delete(BASE), user),
                        "{\"password\":\"" + PASSWORD + "\",\"code\":\"" + codeNow(user) + "\"}"))
                .andExpect(status().isNoContent());

        mvc.perform(as(get(BASE), user))
                .andExpect(jsonPath("$.enabled").value(false))
                .andExpect(jsonPath("$.recovery_codes_remaining").value(0));
        mvc.perform(json(as(delete(BASE), user), "{\"password\":\"" + PASSWORD + "\",\"code\":\"123456\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.type").value(ErrorTypes.TOTP_NOT_ACTIVE.toString()));
    }

    @Test
    void aRecoveryCodeCanDisableToo() throws Exception {
        User user = newUser();
        JsonNode codes = activate(user);

        mvc.perform(json(as(delete(BASE), user),
                        "{\"password\":\"" + PASSWORD + "\",\"code\":\"" + codes.get(0).asText() + "\"}"))
                .andExpect(status().isNoContent());
    }

    @Test
    void setupWithoutAPasswordFailsValidation() throws Exception {
        mvc.perform(json(as(post(BASE + "/setup"), newUser()), "{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value(ErrorTypes.VALIDATION.toString()));
    }

    @Test
    void setupWithAWrongPasswordIsRefusedAndIsNotAnAuthenticationError() throws Exception {
        User user = newUser();

        mvc.perform(json(as(post(BASE + "/setup"), user), "{\"password\":\"wrong-password\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value(ErrorTypes.INVALID_PASSWORD.toString()));

        mvc.perform(as(get(BASE), user)).andExpect(jsonPath("$.pending").value(false));
    }

    @Test
    void confirmClosesTheOtherSessionsAndKeepsTheCurrentOne() throws Exception {
        User user = newUser();
        store.saveSession(user.getId(), "other-sid", Duration.ofMinutes(10));
        store.saveSession(user.getId(), "current-sid", Duration.ofMinutes(10));
        setup(user);

        mvc.perform(json(as(post(BASE + "/confirm"), user).header("X-Session-Id", "current-sid"),
                        "{\"code\":\"" + codeNow(user) + "\"}"))
                .andExpect(status().isOk());

        assertThat(store.findSessions(user.getId())).extracting(TokenStore.SessionData::sid)
                .containsExactly("current-sid");
    }

    @Test
    void aFailedConfirmLeavesTheOtherSessionsAlone() throws Exception {
        User user = newUser();
        store.saveSession(user.getId(), "other-sid", Duration.ofMinutes(10));
        setup(user);

        mvc.perform(json(as(post(BASE + "/confirm"), user).header("X-Session-Id", "current-sid"),
                        "{\"code\":\"000000\"}"))
                .andExpect(status().isBadRequest());

        assertThat(store.findSessions(user.getId())).extracting(TokenStore.SessionData::sid)
                .contains("other-sid");
    }

    @Test
    void codesPastedAsTheAppShowsThemAreRead() throws Exception {
        User user = newUser();
        setup(user);
        String code = codeNow(user);

        mvc.perform(json(as(post(BASE + "/confirm"), user),
                        "{\"code\":\" " + code.substring(0, 3) + " " + code.substring(3) + "\\n\"}"))
                .andExpect(status().isOk());

        nextStep();
        String next = codeNow(user);
        mvc.perform(json(as(post(BASE + "/recovery-codes"), user),
                        "{\"code\":\"" + next.substring(0, 3) + " " + next.substring(3) + " \"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.recovery_codes.length()").value(10));
    }
}
