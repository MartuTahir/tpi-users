package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.OutboxRepository;
import ar.edu.utn.frc.tup.p4.usersservice.shared.parameters.BackofficeParameterClient;
import ar.edu.utn.frc.tup.p4.usersservice.shared.parameters.ParameterValue;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.entities.OutboxEvent;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ErrorTypes;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.SecondaryEmailRequestResult;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.SecondaryEmailService;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.Base64;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

/**
 * Backup email: the institutional code, the proof link, and the cases that
 * must not send mail.
 */
class SecondaryEmailIT extends AbstractIntegrationTest {

    private static final String SUF = UUID.randomUUID().toString();
    private static final String CHANGE = "EMAIL_SECONDARY_EMAIL_CHANGE_CODE";
    private static final String PROOF = "EMAIL_SECONDARY_EMAIL_VERIFICATION";

    @Autowired SecondaryEmailService secondary;
    @Autowired UserRepository users;
    @Autowired OrganizationRepository organizations;
    @Autowired OutboxRepository outbox;
    @Autowired StringRedisTemplate redis;
    @Value("${users.front-url}") String frontendUrl;
    @MockitoBean BackofficeParameterClient backoffice;

    @Test
    void requestingASecondaryEmailPublishesTheChangeCodeOnlyToTheInstitutionalAddress() {
        User user = active("code-" + SUF + "@utn.edu.ar");
        String personal = personal();

        var response = secondary.request(user.getId(), personal);

        assertThat(response.result()).isEqualTo(SecondaryEmailRequestResult.CODE_REQUIRED);
        JsonNode payload = payload(latest(user.getId(), CHANGE));
        assertThat(payload.get("to").asText()).isEqualTo(user.getEmail());
        assertThat(payload.get("variables").get("correo").asText()).isEqualTo(personal);
        assertThat(payload.get("variables").get("code").asText()).hasSize(6);
        assertThat(fresh(user.getId()).getSecondaryEmail()).isNull();
    }

    @Test
    void requestingASecondaryEmailWritesNoGoogleColumnAndPublishesNoGoogleEvent() {
        User user = active("nogoogle-" + SUF + "@utn.edu.ar");
        String personal = personal();

        secondary.request(user.getId(), personal);
        secondary.confirm(user.getId(), personal, codeOf(latest(user.getId(), CHANGE)));

        assertThat(fresh(user.getId()).getGoogleSub()).isNull();
        assertThat(fresh(user.getId()).getGoogleEmail()).isNull();
        assertThat(outbox.findAll())
                .filteredOn(event -> user.getId().equals(event.getAggregateId()))
                .noneMatch(event -> event.getEventType().contains("GOOGLE"));
    }

    @Test
    void aConfirmWithoutAPendingIntentAnswersInvalidCode() {
        User user = active("no-intent-" + SUF + "@utn.edu.ar");

        assertType(() -> secondary.confirm(user.getId(), personal(), "000000"), ErrorTypes.INVALID_CODE);
        assertThat(fresh(user.getId()).getSecondaryEmail()).isNull();
    }

    @Test
    void aWrongCodeDoesNotStoreTheAddress() {
        User user = active("wrong-" + SUF + "@utn.edu.ar");
        String personal = personal();
        secondary.request(user.getId(), personal);

        assertThatThrownBy(() -> secondary.confirm(user.getId(), personal, "000000"))
                .isInstanceOf(ApiException.class)
                .extracting(error -> ((ApiException) error).getType())
                .isEqualTo(ErrorTypes.INVALID_CODE);
        assertThat(fresh(user.getId()).getSecondaryEmail()).isNull();
    }

    @Test
    void exhaustingMaxAttemptsDeletesTheCodeAndANewRequestDoesNotResetTheCounter() {
        User user = active("attempts-" + SUF + "@utn.edu.ar");
        String personal = personal();
        secondary.request(user.getId(), personal);
        for (int attempt = 0; attempt < 5; attempt++) {
            assertThatThrownBy(() -> secondary.confirm(user.getId(), personal, "000000"))
                    .isInstanceOf(ApiException.class);
        }
        assertThat(redis.opsForValue().get(codeKey(user.getId()))).isNull();
        assertThat(redis.opsForValue().get(attemptsKey(user.getId()))).isEqualTo("5");

        secondary.request(user.getId(), personal());
        assertThat(redis.opsForValue().get(attemptsKey(user.getId()))).isEqualTo("5");
    }

    @Test
    void aCorrectCodeStoresTheAddressUnverifiedAndPublishesTheProofMail() {
        User user = active("ok-" + SUF + "@utn.edu.ar");
        String personal = personal();
        secondary.request(user.getId(), personal);
        String code = codeOf(latest(user.getId(), CHANGE));

        secondary.confirm(user.getId(), personal, code);

        User stored = fresh(user.getId());
        assertThat(stored.getSecondaryEmail()).isEqualTo(personal);
        assertThat(stored.isSecondaryEmailVerified()).isFalse();
        JsonNode payload = payload(latest(user.getId(), PROOF));
        assertThat(payload.get("to").asText()).isEqualTo(personal);
        assertThat(payload.get("variables").get("enlace").asText())
                .startsWith(frontendUrl + "/platform/secondary-email?token=");
    }

    @Test
    void secondaryEmailProofLinkUsesTheUsersOrganizationContext() {
        Organization organization = organizations.findBySlugAndStatus("tup", Organization.Status.ACTIVE)
                .orElseThrow();
        User user = activeInOrganization(organization, "org-proof-" + SUF + "@utn.edu.ar");
        String personal = personal();
        secondary.request(user.getId(), personal);
        secondary.confirm(user.getId(), personal, codeOf(latest(user.getId(), CHANGE)));

        String link = payload(latest(user.getId(), PROOF)).get("variables").get("enlace").asText();

        assertThat(link).startsWith(frontendUrl + "/o/" + organization.getSlug()
                + "/secondary-email?token=");
        assertThat(link.substring(link.indexOf("?token=") + "?token=".length()))
                .matches("[A-Za-z0-9_-]{43}");
    }

    @Test
    void aConfirmEmailThatIsNotTheIntentAnswersPendingMismatchAndKeepsTheCode() {
        User user = active("mismatch-" + SUF + "@utn.edu.ar");
        String personal = personal();
        secondary.request(user.getId(), personal);
        String code = codeOf(latest(user.getId(), CHANGE));

        assertThatThrownBy(() -> secondary.confirm(user.getId(), "other-" + personal, code))
                .isInstanceOf(ApiException.class)
                .extracting(error -> ((ApiException) error).getType())
                .isEqualTo(ErrorTypes.PENDING_MISMATCH);
        secondary.confirm(user.getId(), personal, code);
        assertThat(fresh(user.getId()).getSecondaryEmail()).isEqualTo(personal);
    }

    @Test
    void getDoesNotSpendTheTokenAndPostOfAValidTokenMarksItVerified() {
        User user = storedUnverified("link-" + SUF + "@utn.edu.ar");
        String token = tokenOf(latest(user.getId(), PROOF));

        secondary.previewLink(token);
        assertThat(fresh(user.getId()).isSecondaryEmailVerified()).isFalse();
        secondary.confirmLink(token);
        assertThat(fresh(user.getId()).isSecondaryEmailVerified()).isTrue();
    }

    @Test
    void anExpiredUsedOrUnknownTokenAnswersInvalidLink() throws Exception {
        User user = storedUnverified("badlink-" + SUF + "@utn.edu.ar");
        String token = tokenOf(latest(user.getId(), PROOF));
        redis.expire(verifyKey(token), Duration.ofSeconds(1));
        Thread.sleep(1100);
        assertType(() -> secondary.previewLink(token), ErrorTypes.INVALID_LINK);

        User used = storedUnverified("usedlink-" + SUF + "@utn.edu.ar");
        String usedToken = tokenOf(latest(used.getId(), PROOF));
        secondary.confirmLink(usedToken);
        assertType(() -> secondary.confirmLink(usedToken), ErrorTypes.INVALID_LINK);
        assertThat(fresh(used.getId()).isSecondaryEmailVerified()).isTrue();

        assertType(() -> secondary.confirmLink("a".repeat(43)), ErrorTypes.INVALID_LINK);
    }

    @Test
    void resendInvalidatesThePreviousLink() {
        User user = storedUnverified("resend-" + SUF + "@utn.edu.ar");
        String first = tokenOf(latest(user.getId(), PROOF));

        secondary.resend(user.getId());

        assertType(() -> secondary.confirmLink(first), ErrorTypes.INVALID_LINK);
        secondary.confirmLink(tokenOf(latest(user.getId(), PROOF)));
        assertThat(fresh(user.getId()).isSecondaryEmailVerified()).isTrue();
    }

    @Test
    void resendOfAVerifiedAddressAnswersSecondaryAlreadyVerified() {
        User user = storedVerified("verified-resend-" + SUF + "@utn.edu.ar", personal());
        assertType(() -> secondary.resend(user.getId()), ErrorTypes.SECONDARY_ALREADY_VERIFIED);
    }

    @Test
    void resendWithoutASecondaryAddressAnswersSecondaryNotFound() {
        User user = active("empty-resend-" + SUF + "@utn.edu.ar");
        assertType(() -> secondary.resend(user.getId()), ErrorTypes.SECONDARY_NOT_FOUND);
    }

    @Test
    void theSameVerifiedAddressAnswersUnchangedAndSendsNoMail() {
        String personal = personal();
        User user = storedVerified("unchanged-" + SUF + "@utn.edu.ar", personal);
        long before = count(user.getId(), CHANGE) + count(user.getId(), PROOF);

        var response = secondary.request(user.getId(), personal.toUpperCase());

        assertThat(response.result()).isEqualTo(SecondaryEmailRequestResult.UNCHANGED);
        assertThat(count(user.getId(), CHANGE) + count(user.getId(), PROOF)).isEqualTo(before);
    }

    @Test
    void theSameUnverifiedAddressResendsTheLinkAndDoesNotAskForAnotherCode() {
        User user = storedUnverified("same-" + SUF + "@utn.edu.ar");
        long codes = count(user.getId(), CHANGE);

        var response = secondary.request(user.getId(), fresh(user.getId()).getSecondaryEmail());

        assertThat(response.result()).isEqualTo(SecondaryEmailRequestResult.VERIFICATION_RESENT);
        assertThat(count(user.getId(), CHANGE)).isEqualTo(codes);
        assertThat(count(user.getId(), PROOF)).isGreaterThan(1);
    }

    @Test
    void removeClearsTheAddressAndALaterConfirmStoresNothing() {
        User user = storedUnverified("remove-" + SUF + "@utn.edu.ar");
        String token = tokenOf(latest(user.getId(), PROOF));
        String next = personal();
        secondary.request(user.getId(), next);
        String code = codeOf(latest(user.getId(), CHANGE));

        secondary.remove(user.getId());

        assertThat(fresh(user.getId()).getSecondaryEmail()).isNull();
        assertThat(redis.opsForValue().get(codeKey(user.getId()))).isNull();
        assertThat(redis.opsForValue().get("secondary-intent:" + user.getId())).isNull();
        assertType(() -> secondary.confirmLink(token), ErrorTypes.INVALID_LINK);
        assertThatThrownBy(() -> secondary.confirm(user.getId(), next, code))
                .isInstanceOf(ApiException.class);
        assertThat(fresh(user.getId()).getSecondaryEmail()).isNull();
    }

    @Test
    void institutionalSubdomainAccountAndForeignAddressesAreRejectedBeforeMail() {
        User user = active("policy-" + SUF + "@utn.edu.ar");
        User other = storedUnverified("foreign-" + SUF + "@utn.edu.ar");
        User professor = active("manuel-" + SUF + "@gmail.com");
        String foreign = fresh(other.getId()).getSecondaryEmail();
        long before = totalOutboxEvents();

        assertType(() -> secondary.request(user.getId(), "other-" + SUF + "@utn.edu.ar"),
                ErrorTypes.INSTITUTIONAL_EMAIL);
        assertType(() -> secondary.request(user.getId(), "student." + SUF + "@dept.utn.edu.ar"),
                ErrorTypes.INSTITUTIONAL_EMAIL);
        assertType(() -> secondary.request(user.getId(), user.getEmail()), ErrorTypes.INSTITUTIONAL_EMAIL);
        assertType(() -> secondary.request(user.getId(), foreign), ErrorTypes.SECONDARY_EMAIL_TAKEN);
        assertType(() -> secondary.request(user.getId(), professor.getEmail()), ErrorTypes.SECONDARY_EMAIL_TAKEN);
        assertThat(totalOutboxEvents()).isEqualTo(before);
    }

    @Test
    void secondary_email_keeps_personal_address_rules_with_organization_domains() {
        Organization organization = Organization.create("org-" + UUID.randomUUID().toString().substring(0, 8),
                "Test organization");
        organizations.saveAndFlush(organization);
        when(backoffice.fetchDomainParameter(organization.getId()))
                .thenReturn(Optional.of(new ParameterValue(List.of("uba.edu.ar"), 1)));

        User user = User.createForOrganization(organization.getId(), "Ana", "Perez",
                "primary-" + SUF + "@uba.edu.ar", "$2a$12$h", Role.STUDENT, "v1");
        user.forceStatusForTest(AccountStatus.ACTIVE);
        users.saveAndFlush(user);

        assertType(() -> secondary.request(user.getId(), "another-" + SUF + "@uba.edu.ar"),
                ErrorTypes.INSTITUTIONAL_EMAIL);
        var response = secondary.request(user.getId(), "personal-" + SUF + "@gmail.com");
        assertThat(response.result()).isEqualTo(SecondaryEmailRequestResult.CODE_REQUIRED);
    }

    @Test
    void aNewRequestReplacesThePreviousIntent() {
        User user = active("replace-" + SUF + "@utn.edu.ar");
        String first = personal();
        String second = personal();
        secondary.request(user.getId(), first);
        secondary.request(user.getId(), second);
        String code = codeOf(latest(user.getId(), CHANGE));

        assertType(() -> secondary.confirm(user.getId(), first, code), ErrorTypes.PENDING_MISMATCH);
        secondary.confirm(user.getId(), second, code);
        assertThat(fresh(user.getId()).getSecondaryEmail()).isEqualTo(second);
    }

    @Test
    void theSecondaryActivationQuotaAnswers429() {
        User user = active("quota-" + SUF + "@utn.edu.ar");
        secondary.request(user.getId(), personal());
        secondary.request(user.getId(), personal());
        secondary.request(user.getId(), personal());

        assertThatThrownBy(() -> secondary.request(user.getId(), personal()))
                .isInstanceOf(ApiException.class)
                .satisfies(error -> {
                    ApiException api = (ApiException) error;
                    assertThat(api.getStatus()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
                    assertThat(api.getType()).isEqualTo(ErrorTypes.TOO_MANY_ATTEMPTS);
                });
    }

    @Test
    void aUniqueCollisionOnConfirmAnswers409AndTheCodeCanBeUsedAgain() {
        User first = active("race-a-" + SUF + "@utn.edu.ar");
        User second = active("race-b-" + SUF + "@utn.edu.ar");
        String personal = personal();
        secondary.request(first.getId(), personal);
        String code = codeOf(latest(first.getId(), CHANGE));
        second.replaceSecondaryEmail(personal);
        users.saveAndFlush(second);

        assertType(() -> secondary.confirm(first.getId(), personal, code), ErrorTypes.SECONDARY_EMAIL_TAKEN);
        assertThat(fresh(first.getId()).getSecondaryEmail()).isNull();

        User owner = fresh(second.getId());
        owner.clearSecondaryEmail();
        users.saveAndFlush(owner);
        secondary.confirm(first.getId(), personal, code);
        assertThat(fresh(first.getId()).getSecondaryEmail()).isEqualTo(personal);
    }

    private User storedUnverified(String email) {
        User user = active(email);
        String personal = personal();
        secondary.request(user.getId(), personal);
        secondary.confirm(user.getId(), personal, codeOf(latest(user.getId(), CHANGE)));
        return fresh(user.getId());
    }

    private User storedVerified(String email, String personal) {
        User user = active(email);
        user.replaceSecondaryEmail(personal);
        user.markSecondaryEmailVerified();
        return users.saveAndFlush(user);
    }

    private User active(String email) {
        User user = User.create("Ana", "Perez", email, "hash", Role.STUDENT, "v1");
        user.forceStatusForTest(AccountStatus.ACTIVE);
        return users.saveAndFlush(user);
    }

    private User activeInOrganization(Organization organization, String email) {
        User user = User.createForOrganization(organization.getId(), "Ana", "Perez", email,
                "hash", Role.STUDENT, "v1");
        user.forceStatusForTest(AccountStatus.ACTIVE);
        return users.saveAndFlush(user);
    }

    private User fresh(UUID id) {
        return users.findById(id).orElseThrow();
    }

    private String personal() {
        return "box-" + UUID.randomUUID() + "@gmail.com";
    }

    private void assertType(Runnable call, java.net.URI type) {
        assertThatThrownBy(call::run)
                .isInstanceOf(ApiException.class)
                .extracting(error -> ((ApiException) error).getType())
                .isEqualTo(type);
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

    private String tokenOf(OutboxEvent event) {
        String link = payload(event).get("variables").get("enlace").asText();
        return link.substring(link.indexOf("token=") + "token=".length());
    }

    private static String codeKey(UUID userId) {
        return "secondary-change:" + userId;
    }

    private static String attemptsKey(UUID userId) {
        return codeKey(userId) + ":intentos";
    }

    private static String verifyKey(String token) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(token.getBytes(StandardCharsets.UTF_8));
            return "secondary-verify:" + Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
