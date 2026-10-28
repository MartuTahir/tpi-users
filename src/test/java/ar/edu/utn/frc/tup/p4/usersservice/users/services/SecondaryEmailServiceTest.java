package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.auth.store.EphemeralTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.config.OtpProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.RateLimitProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.GoogleAccountEvents;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.EmailType;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.NotificationEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.SecondaryEmailDomainPolicy;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.SecondaryEmailRequestResult;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The backup address: asking for one, confirming it with the institutional code, proving the
 * mailbox with a link, resending, removing, and what Google linking changes in all of that.
 */
class SecondaryEmailServiceTest {

    private static final String BACKUP = "backup@example.test";
    private static final String GOOGLE = "person@gmail.com";
    private static final Duration WINDOW = Duration.ofMinutes(15);

    private final UserRepository users = mock(UserRepository.class);
    private final OrganizationRepository organizations = mock(OrganizationRepository.class);
    private final UUID organizationId = UUID.randomUUID();
    private final EphemeralTokenService tokens = mock(EphemeralTokenService.class);
    private final NotificationEventPublisher mails = mock(NotificationEventPublisher.class);
    private final GoogleAccountEvents events = mock(GoogleAccountEvents.class);
    private final SecondaryEmailDomainPolicy policy = mock(SecondaryEmailDomainPolicy.class);
    private final ObjectMapper mapper = new ObjectMapper();
    private SecondaryEmailService service;
    private User user;

    @BeforeEach
    void wire() {
        service = new SecondaryEmailService(users, organizations, tokens, mails, events, policy,
                new RateLimitProperties(5, WINDOW, 3, WINDOW, 5, WINDOW, 3, WINDOW, 5, WINDOW, 20, WINDOW),
                new OtpProperties(Duration.ofMinutes(30), Duration.ofMinutes(5), 5), mapper,
                "https://app.example");
        user = User.create("Ana", "Perez", "ana@utn.edu.ar", "$2a$12$h", Role.STUDENT, "v1");
        ReflectionTestUtils.setField(user, "organizationId", organizationId);
        Organization organization = mock(Organization.class);
        when(organization.getSlug()).thenReturn("utn");
        when(organizations.findById(organizationId)).thenReturn(Optional.of(organization));
        when(users.findByIdAndDeletedAtIsNull(user.getId())).thenReturn(Optional.of(user));
        when(users.saveAndFlush(any(User.class))).thenAnswer(call -> call.getArgument(0));
    }

    private static void assertCode(Runnable action, ApiException expected) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(ApiException.class,
                e -> assertThat(e.getCode()).isEqualTo(expected.getCode()));
    }

    private static String digest(String token) throws Exception {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(
                MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
    }

    private void pendingIntent(String email, boolean unlinkGoogle) throws Exception {
        String json = mapper.writeValueAsString(Map.of("email", email, "unlinkGoogle", unlinkGoogle));
        when(tokens.find("secondary-intent:" + user.getId())).thenReturn(Optional.of(json));
    }

    // ---- asking for an address ----

    @Test
    void aBlankAddressIsRequiredAndAnUnknownAccountIsDenied() {
        assertCode(() -> service.request(user.getId(), "   "), ApiException.required("email is required", "email"));
        assertCode(() -> service.request(user.getId(), null), ApiException.required("email is required", "email"));
        assertCode(() -> service.request(UUID.randomUUID(), BACKUP), ApiException.accessDenied());
    }

    @Test
    void anAddressThatBelongsToSomeoneElseIsRefused() {
        when(users.takenBySomeoneElse(organizationId, BACKUP, user.getId())).thenReturn(true);

        assertCode(() -> service.request(user.getId(), BACKUP), ApiException.secondaryEmailTaken());

        verify(mails, never()).send(any(), any(UUID.class), anyString(), any());
    }

    @Test
    void theDomainPolicyHasTheFirstWord() {
        doThrow(ApiException.secondaryEmailTaken()).when(policy).reject(anyString(), anyString(), eq(organizationId));

        assertThatThrownBy(() -> service.request(user.getId(), BACKUP)).isInstanceOf(ApiException.class);

        verify(tokens, never()).generateOneTimeCode(anyString(), any());
    }

    @Test
    void aNewAddressSendsTheCodeToTheInstitutionalMailboxAndSavesNothingYet() {
        when(tokens.generateOneTimeCode(eq("secondary-change:" + user.getId()), any())).thenReturn("123456");

        var response = service.request(user.getId(), "  Backup@Example.Test ");

        assertThat(response.result()).isEqualTo(SecondaryEmailRequestResult.CODE_REQUIRED);
        verify(mails).send(eq(EmailType.SECONDARY_EMAIL_CHANGE_CODE), eq(user.getId()), eq("ana@utn.edu.ar"),
                eq(Map.of("firstNames", "Ana", "code", "123456", "correo", BACKUP)));
        verify(tokens).save(eq("secondary-intent:" + user.getId()),
                org.mockito.ArgumentMatchers.contains("\"email\":\"backup@example.test\""), any());
        assertThat(user.getSecondaryEmail()).isNull();
    }

    @Test
    void theSameVerifiedAddressChangesNothingAndSpendsNoQuota() {
        user.replaceSecondaryEmail(BACKUP);
        user.markSecondaryEmailVerified();

        var response = service.request(user.getId(), BACKUP);

        assertThat(response.result()).isEqualTo(SecondaryEmailRequestResult.UNCHANGED);
        verify(tokens, never()).checkRateLimit(anyString(), anyString(), any(), anyInt());
        verify(mails, never()).send(any(), any(UUID.class), anyString(), any());
    }

    @Test
    void theSameUnverifiedAddressResendsTheProofLink() {
        user.replaceSecondaryEmail(BACKUP);

        var response = service.request(user.getId(), BACKUP);

        assertThat(response.result()).isEqualTo(SecondaryEmailRequestResult.VERIFICATION_RESENT);
        verify(mails).send(eq(EmailType.SECONDARY_EMAIL_VERIFICATION), eq(user.getId()), eq(BACKUP), any());
    }

    @Test
    void theQuotaStopsTooManyRequests() {
        when(tokens.checkRateLimit(anyString(), anyString(), any(), anyInt()))
                .thenReturn(Optional.of(Duration.ofSeconds(30)));

        assertCode(() -> service.request(user.getId(), BACKUP), ApiException.tooManyAttempts(Duration.ofSeconds(30)));

        verify(mails, never()).send(any(), any(UUID.class), anyString(), any());
    }

    @Test
    void aGoogleAccountMustBeUnlinkedOnPurposeToUseAnotherAddress() {
        user.linkGoogle("sub-1", GOOGLE);
        when(tokens.generateOneTimeCode(anyString(), any())).thenReturn("654321");

        assertCode(() -> service.request(user.getId(), BACKUP), ApiException.googleUnlinkRequired());
        verify(mails, never()).send(any(), any(UUID.class), anyString(), any());

        var accepted = service.request(user.getId(), BACKUP, true);
        assertThat(accepted.result()).isEqualTo(SecondaryEmailRequestResult.CODE_REQUIRED);
        verify(tokens).save(eq("secondary-intent:" + user.getId()),
                org.mockito.ArgumentMatchers.contains("\"unlinkGoogle\":true"), any());
    }

    @Test
    void googlesOwnAddressNeverAsksToUnlink() {
        user.linkGoogle("sub-1", GOOGLE);

        var response = service.request(user.getId(), GOOGLE);

        assertThat(response.result()).isEqualTo(SecondaryEmailRequestResult.UNCHANGED);
    }

    // ---- confirming with the code ----

    @Test
    void withoutAPendingRequestOrWithAnUnreadableOneTheCodeIsInvalid() {
        assertCode(() -> service.confirm(user.getId(), BACKUP, "123456"), ApiException.invalidCode());

        when(tokens.find("secondary-intent:" + user.getId())).thenReturn(Optional.of("not json"));
        assertCode(() -> service.confirm(user.getId(), BACKUP, "123456"), ApiException.invalidCode());
    }

    @Test
    void anotherAddressThanTheRequestedOneIsAMismatchAndDoesNotSpendTheCode() throws Exception {
        pendingIntent(BACKUP, false);

        assertCode(() -> service.confirm(user.getId(), "other@example.test", "123456"),
                ApiException.pendingMismatch());

        verify(tokens, never()).verifyOneTimeCode(anyString(), anyString());
    }

    @Test
    void anAddressTakenInTheMeantimeIsRefused() throws Exception {
        pendingIntent(BACKUP, false);
        when(users.takenBySomeoneElse(organizationId, BACKUP, user.getId())).thenReturn(true);

        assertCode(() -> service.confirm(user.getId(), BACKUP, "123456"), ApiException.secondaryEmailTaken());

        verify(tokens, never()).verifyOneTimeCode(anyString(), anyString());
    }

    @Test
    void googleLinkedAfterTheRequestStillNeedsTheUnlinkToBeAccepted() throws Exception {
        pendingIntent(BACKUP, false);
        user.linkGoogle("sub-1", GOOGLE);

        assertCode(() -> service.confirm(user.getId(), BACKUP, "123456"), ApiException.googleUnlinkRequired());

        verify(tokens, never()).verifyOneTimeCode(anyString(), anyString());
    }

    @Test
    void aWrongCodeStoresNothing() throws Exception {
        pendingIntent(BACKUP, false);
        doThrow(ApiException.invalidCode()).when(tokens).verifyOneTimeCode(anyString(), anyString());

        assertCode(() -> service.confirm(user.getId(), BACKUP, "000000"), ApiException.invalidCode());

        verify(users, never()).saveAndFlush(any());
        assertThat(user.getSecondaryEmail()).isNull();
    }

    @Test
    void aRightCodeStoresTheAddressUnverifiedSendsTheProofLinkAndSpendsTheRequest() throws Exception {
        pendingIntent(BACKUP, false);
        when(tokens.find("secondary-intent:" + user.getId()))
                .thenReturn(Optional.of(mapper.writeValueAsString(Map.of("email", BACKUP, "unlinkGoogle", false))));

        service.confirm(user.getId(), BACKUP, "123456");

        assertThat(user.getSecondaryEmail()).isEqualTo(BACKUP);
        assertThat(user.isSecondaryEmailVerified()).isFalse();
        verify(mails).send(eq(EmailType.SECONDARY_EMAIL_VERIFICATION), eq(user.getId()), eq(BACKUP), any());
        verify(tokens).consume("secondary-intent:" + user.getId());
    }

    @Test
    void aRightCodeThatAcceptedTheUnlinkUnlinksGoogleAndTellsTheOutbox() throws Exception {
        user.linkGoogle("sub-1", GOOGLE);
        pendingIntent(BACKUP, true);

        service.confirm(user.getId(), BACKUP, "123456");

        assertThat(user.isGoogleLinked()).isFalse();
        assertThat(user.getSecondaryEmail()).isEqualTo(BACKUP);
        verify(events).unlinked(user.getId(), "sub-1", GOOGLE);
    }

    @Test
    void aConflictWhileSavingIsReportedAsTakenWithItsCause() throws Exception {
        pendingIntent(BACKUP, false);
        DataIntegrityViolationException conflict = new DataIntegrityViolationException("duplicate");
        when(users.saveAndFlush(any(User.class))).thenThrow(conflict);

        assertThatThrownBy(() -> service.confirm(user.getId(), BACKUP, "123456"))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getCode()).isEqualTo(ApiException.secondaryEmailTaken().getCode());
                    assertThat(e.getCause()).isSameAs(conflict);
                });
    }

    // ---- removing and resending ----

    @Test
    void removingClearsTheAddressAndEverythingPendingForIt() {
        user.replaceSecondaryEmail(BACKUP);
        when(tokens.find("secondary-verify-user:" + user.getId())).thenReturn(Optional.of("digest-1"));

        service.remove(user.getId());

        assertThat(user.getSecondaryEmail()).isNull();
        verify(tokens).consume("secondary-change:" + user.getId());
        verify(tokens).consume("secondary-intent:" + user.getId());
        verify(tokens).consume("secondary-verify:digest-1");
        verify(tokens).consume("secondary-verify-user:" + user.getId());
        verify(mails, never()).send(any(), any(UUID.class), anyString(), any());
    }

    @Test
    void removingWithoutAProofLinkTouchesOnlyTheCodeAndTheRequest() {
        service.remove(user.getId());

        verify(tokens, never()).consume("secondary-verify-user:" + user.getId());
    }

    @Test
    void resendingNeedsAnUnverifiedAddress() {
        assertCode(() -> service.resend(user.getId()), ApiException.secondaryNotFound());

        user.replaceSecondaryEmail(BACKUP);
        user.markSecondaryEmailVerified();
        assertCode(() -> service.resend(user.getId()), ApiException.secondaryAlreadyVerified());

        verify(mails, never()).send(any(), any(UUID.class), anyString(), any());
    }

    @Test
    void resendingSendsANewLinkAndReplacesTheOldOne() {
        user.replaceSecondaryEmail(BACKUP);
        when(tokens.consume("secondary-verify-user:" + user.getId())).thenReturn(Optional.of("old-digest"));

        service.resend(user.getId());

        verify(tokens).consume("secondary-verify:old-digest");
        verify(mails).send(eq(EmailType.SECONDARY_EMAIL_VERIFICATION), eq(user.getId()), eq(BACKUP),
                org.mockito.ArgumentMatchers.argThat(vars ->
                        String.valueOf(vars.get("enlace")).startsWith("https://app.example/o/utn/secondary-email?token=")));
    }

    @Test
    void resendingFromAPlatformAccountLinksUnderThePlatformEntry() {
        ReflectionTestUtils.setField(user, "organizationId", null);
        user.replaceSecondaryEmail(BACKUP);

        service.resend(user.getId());

        verify(mails).send(eq(EmailType.SECONDARY_EMAIL_VERIFICATION), eq(user.getId()), eq(BACKUP),
                org.mockito.ArgumentMatchers.argThat(vars ->
                        String.valueOf(vars.get("enlace")).startsWith("https://app.example/platform/secondary-email?token=")));
    }

    // ---- the proof link ----

    @Test
    void previewingAnUnknownLinkIsInvalidAndAKnownOneIsNotSpent() throws Exception {
        assertCode(() -> service.previewLink("nope"), ApiException.invalidLink());

        when(tokens.find("secondary-verify:" + digest("good"))).thenReturn(Optional.of(user.getId().toString()));
        service.previewLink("good");

        verify(tokens, never()).consume(anyString());
    }

    @Test
    void confirmingAnUnknownOrOrphanLinkIsInvalid() throws Exception {
        assertCode(() -> service.confirmLink("nope"), ApiException.invalidLink());

        when(tokens.consume("secondary-verify:" + digest("orphan"))).thenReturn(Optional.of(UUID.randomUUID().toString()));
        assertCode(() -> service.confirmLink("orphan"), ApiException.invalidLink());

        when(tokens.consume("secondary-verify:" + digest("bare"))).thenReturn(Optional.of(user.getId().toString()));
        assertCode(() -> service.confirmLink("bare"), ApiException.invalidLink());
    }

    @Test
    void confirmingTheLinkMarksTheAddressVerified() throws Exception {
        user.replaceSecondaryEmail(BACKUP);
        when(tokens.consume("secondary-verify:" + digest("good"))).thenReturn(Optional.of(user.getId().toString()));

        service.confirmLink("good");

        assertThat(user.isSecondaryEmailVerified()).isTrue();
    }

    @Test
    void aConflictWhileConfirmingTheLinkIsReportedAsTaken() throws Exception {
        user.replaceSecondaryEmail(BACKUP);
        when(tokens.consume("secondary-verify:" + digest("good"))).thenReturn(Optional.of(user.getId().toString()));
        when(users.saveAndFlush(any(User.class))).thenThrow(new DataIntegrityViolationException("duplicate"));

        assertCode(() -> service.confirmLink("good"), ApiException.secondaryEmailTaken());
    }

    @Test
    void invalidatingTheProofLinkRemovesItOnlyWhenThereIsOne() {
        service.invalidateProofLink(user.getId());
        verify(tokens, never()).consume(startsWithVerify());

        when(tokens.consume("secondary-verify-user:" + user.getId())).thenReturn(Optional.of("digest-9"));
        service.invalidateProofLink(user.getId());

        verify(tokens).consume("secondary-verify:digest-9");
    }

    private static String startsWithVerify() {
        return org.mockito.ArgumentMatchers.startsWith("secondary-verify:");
    }
}
