package ar.edu.utn.frc.tup.p4.usersservice.auth;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.DeliveryChannel;
import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.SecondaryResetResponse;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.AuthService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.PasswordService;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.OutboxRepository;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.entities.OutboxEvent;
import ar.edu.utn.frc.tup.p4.usersservice.shared.mail.EmailMask;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ErrorTypes;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.SecondaryEmailService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Login code delivery and password reset when a backup mailbox exists.
 */
class SecondaryEmailAuthIT extends AbstractIntegrationTest {

    private static final String SUF = UUID.randomUUID().toString();
    private static final String PASSWORD = "validpassword1";
    private static final String TWO_FA = "EMAIL_2FA";
    private static final String RESET = "EMAIL_RESET_PASSWORD";

    @Autowired AuthService auth;
    @Autowired PasswordService passwords;
    @Autowired SecondaryEmailService secondary;
    @Autowired UserRepository users;
    @Autowired PasswordEncoder encoder;
    @Autowired OutboxRepository outbox;
    @Autowired StringRedisTemplate redis;
    @Autowired WebApplicationContext context;
    @Autowired ObjectMapper mapper;

    @Test
    void aSecondaryCodeDoesNotInvalidateALiveLoginCodeOrTheOtherWayAround() {
        User first = active("both-a-" + SUF + "@utn.edu.ar");
        var firstChallenge = auth.login(first.getEmail(), PASSWORD);
        String loginCode = codeOf(latest(first.getId(), TWO_FA));
        String personal = personal();
        secondary.request(first.getId(), personal);
        String backupCode = codeOf(latest(first.getId(), "EMAIL_SECONDARY_EMAIL_CHANGE_CODE"));
        secondary.confirm(first.getId(), personal, backupCode);
        assertThat(auth.verifyTwoFactor(firstChallenge.challengeId(), loginCode).accessToken()).isNotBlank();

        User second = active("both-b-" + SUF + "@utn.edu.ar");
        var challenge = auth.login(second.getEmail(), PASSWORD);
        String otherLogin = codeOf(latest(second.getId(), TWO_FA));
        String otherPersonal = personal();
        secondary.request(second.getId(), otherPersonal);
        String otherBackup = codeOf(latest(second.getId(), "EMAIL_SECONDARY_EMAIL_CHANGE_CODE"));
        auth.verifyTwoFactor(challenge.challengeId(), otherLogin);
        secondary.confirm(second.getId(), otherPersonal, otherBackup);
        assertThat(users.findById(second.getId()).orElseThrow().getSecondaryEmail()).isEqualTo(otherPersonal);
    }

    @Test
    void loginWithAVerifiedBackupSendsTheFirstCodeToTheInstitutionalMailbox() {
        String personal = personal();
        User user = verified("login-" + SUF + "@utn.edu.ar", personal);

        var response = auth.login(user.getEmail(), PASSWORD);

        assertThat(response.channel()).isEqualTo(DeliveryChannel.INSTITUTIONAL);
        assertThat(response.alternateAvailable()).isTrue();
        assertThat(response.maskedEmail()).isEqualTo(EmailMask.of(user.getEmail()));
        assertThat(to(latest(user.getId(), TWO_FA))).isEqualTo(user.getEmail());
    }

    @Test
    void askingForSecondaryWithoutAVerifiedAddressSendsNothingAndDoesNotSpendTheTwoFactorQuota() {
        User user = active("nosecondary-" + SUF + "@utn.edu.ar");
        var challenge = auth.login(user.getEmail(), PASSWORD);
        String counter = redis.opsForValue().get("ratelimit:2fa:" + user.getEmail());
        long mails = count(user.getId(), TWO_FA);

        assertThatThrownBy(() -> auth.sendAlternateCode(challenge.challengeId(), DeliveryChannel.SECONDARY))
                .isInstanceOf(ApiException.class)
                .extracting(error -> ((ApiException) error).getType())
                .isEqualTo(ErrorTypes.SECONDARY_NOT_VERIFIED);
        assertThat(redis.opsForValue().get("ratelimit:2fa:" + user.getEmail())).isEqualTo(counter);
        assertThat(count(user.getId(), TWO_FA)).isEqualTo(mails);
    }

    @Test
    void secondaryStaysOnTheBackupAndInstitutionalComesBack() {
        String personal = personal();
        User user = verified("switch-" + SUF + "@utn.edu.ar", personal);
        var challenge = auth.login(user.getEmail(), PASSWORD);

        var toBackup = auth.sendAlternateCode(challenge.challengeId(), DeliveryChannel.SECONDARY);
        assertThat(toBackup.channel()).isEqualTo(DeliveryChannel.SECONDARY);
        assertThat(toBackup.maskedEmail()).isEqualTo(EmailMask.of(personal));
        assertThat(to(latest(user.getId(), TWO_FA))).isEqualTo(personal);

        var again = auth.sendAlternateCode(challenge.challengeId(), DeliveryChannel.SECONDARY);
        assertThat(again.channel()).isEqualTo(DeliveryChannel.SECONDARY);
        assertThat(to(latest(user.getId(), TWO_FA))).isEqualTo(personal);

        var back = auth.sendAlternateCode(challenge.challengeId(), DeliveryChannel.INSTITUTIONAL);
        assertThat(back.channel()).isEqualTo(DeliveryChannel.INSTITUTIONAL);
        assertThat(to(latest(user.getId(), TWO_FA))).isEqualTo(user.getEmail());
    }

    @Test
    void challengeIdIsTheJsonKeyOfLoginVerifyAndAlternate() throws Exception {
        String personal = personal();
        User user = verified("json-" + SUF + "@utn.edu.ar", personal);
        MockMvc http = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();

        String login = http.perform(post("/api/users/public/platform/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + user.getEmail() + "\",\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.challenge_id").isNotEmpty())
                .andExpect(jsonPath("$.challengeId").doesNotExist())
                .andExpect(jsonPath("$.channel").value("INSTITUTIONAL"))
                .andExpect(jsonPath("$.alternate_available").value(true))
                .andReturn().getResponse().getContentAsString();
        String challengeId = objectChallengeId(login);

        http.perform(post("/api/users/public/platform/2fa/alternate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"challenge_id\":\"" + challengeId + "\",\"channel\":\"SECONDARY\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.channel").value("SECONDARY"));

        http.perform(post("/api/users/public/platform/2fa/verify")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"challenge_id\":\"" + challengeId + "\",\"code\":\"000000\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value(ErrorTypes.INVALID_CODE.toString()));
    }

    @Test
    void theNormalResetAnswersTheSameWhetherTheAccountExistsOrNot() {
        User user = active("reset-same-" + SUF + "@utn.edu.ar");
        assertThat(passwords.requestReset(user.getEmail()))
                .isEqualTo(passwords.requestReset("missing-" + SUF + "@utn.edu.ar"));
    }

    @Test
    void aResetToAVerifiedBackupAnswersSentAndMailsOnlyThatMailbox() {
        String personal = personal();
        User user = verified("reset-ok-" + SUF + "@utn.edu.ar", personal);

        var response = passwords.requestSecondaryReset(user.getEmail());

        assertThat(response.message()).isEqualTo(SecondaryResetResponse.ACKNOWLEDGEMENT);
        assertThat(to(latest(user.getId(), RESET))).isEqualTo(personal);
    }

    @Test
    void publicSecondaryResetBodiesAreIdenticalForExistingMissingAndUnverifiedAccounts() throws Exception {
        MockMvc http = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        String personal = personal();
        User existing = verified("reset-public-" + SUF + "@utn.edu.ar", personal);
        User withoutBackup = active("reset-public-no-backup-" + SUF + "@utn.edu.ar");
        String missingEmail = "reset-public-missing-" + SUF + "@utn.edu.ar";

        String existingBody = http.perform(post("/api/users/public/platform/password/reset/secondary")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + existing.getEmail() + "\"}"))
                .andReturn().getResponse().getContentAsString();
        String unverifiedBody = http.perform(post("/api/users/public/platform/password/reset/secondary")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + withoutBackup.getEmail() + "\"}"))
                .andReturn().getResponse().getContentAsString();
        String missingBody = http.perform(post("/api/users/public/platform/password/reset/secondary")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + missingEmail + "\"}"))
                .andReturn().getResponse().getContentAsString();

        assertThat(existingBody).isEqualTo(unverifiedBody).isEqualTo(missingBody);
        JsonNode response = mapper.readTree(existingBody);
        assertThat(response.has("sent")).isFalse();
        assertThat(response.has("masked_email")).isFalse();
        assertThat(to(latest(existing.getId(), RESET))).isEqualTo(personal);
    }

    @Test
    void aResetWithoutAVerifiedBackupOrAnUnknownAccountAnswersSentFalseAndSendsNothing() {
        User user = active("reset-no-" + SUF + "@utn.edu.ar");
        long before = totalOutboxEvents();

        var unverified = passwords.requestSecondaryReset(user.getEmail());
        var missing = passwords.requestSecondaryReset("missing-reset-" + SUF + "@utn.edu.ar");

        assertThat(unverified).isEqualTo(missing);
        assertThat(totalOutboxEvents()).isEqualTo(before);
    }

    @Test
    void writingThePersonalAddressFindsNoAccountOnEitherReset() {
        String personal = personal();
        User user = verified("reset-personal-" + SUF + "@utn.edu.ar", personal);
        long before = count(user.getId(), RESET);

        assertThat(passwords.requestReset(personal)).isEqualTo(passwords.requestReset("nobody-" + SUF + "@utn.edu.ar"));
        var secondaryReset = passwords.requestSecondaryReset(personal);

        assertThat(secondaryReset.message()).isEqualTo(SecondaryResetResponse.ACKNOWLEDGEMENT);
        assertThat(count(user.getId(), RESET)).isEqualTo(before);
    }

    @Test
    void sendingToTheBackupInvalidatesAnUnusedInstitutionalLink() {
        String personal = personal();
        User user = verified("reset-invalidate-" + SUF + "@utn.edu.ar", personal);
        passwords.requestReset(user.getEmail());
        String token = tokenOf(latest(user.getId(), RESET));

        passwords.requestSecondaryReset(user.getEmail());

        assertThatThrownBy(() -> passwords.confirmReset(token, "Zz9-secondary-reset"))
                .isInstanceOf(ApiException.class)
                .extracting(error -> ((ApiException) error).getType())
                .isEqualTo(ErrorTypes.INVALID_CODE);
    }

    private User verified(String email, String personal) {
        User user = active(email);
        user.replaceSecondaryEmail(personal);
        user.markSecondaryEmailVerified();
        return users.saveAndFlush(user);
    }

    private User active(String email) {
        User user = User.create("Ana", "Perez", email, encoder.encode(PASSWORD), Role.STUDENT, "v1");
        user.forceStatusForTest(AccountStatus.ACTIVE);
        return users.saveAndFlush(user);
    }

    private String personal() {
        return "box-" + UUID.randomUUID() + "@gmail.com";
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

    private String to(OutboxEvent event) {
        return outboxPayload(event).get("to").asText();
    }

    private String codeOf(OutboxEvent event) {
        return outboxPayload(event).get("variables").get("code").asText();
    }

    private String tokenOf(OutboxEvent event) {
        JsonNode link = outboxPayload(event).get("variables").get("enlace");
        String value = link.asText();
        return value.substring(value.indexOf("token=") + "token=".length());
    }

    private String objectChallengeId(String json) throws Exception {
        return mapper.readTree(json).get("challenge_id").asText();
    }
}
