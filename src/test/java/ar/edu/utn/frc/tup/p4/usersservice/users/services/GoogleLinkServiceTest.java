package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.auth.store.EphemeralTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.config.OtpProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.RateLimitProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.GoogleAccountEvents;
import ar.edu.utn.frc.tup.p4.usersservice.shared.google.GoogleIdentity;
import ar.edu.utn.frc.tup.p4.usersservice.shared.google.GoogleIdentityVerifier;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.EmailType;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.NotificationEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.SecondaryEmailDomainPolicy;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.GoogleLinkResult;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Linking and unlinking a Google account: what is checked when the link is requested, what is
 * checked again when the institutional code arrives, and what the link does to the backup address.
 */
class GoogleLinkServiceTest {

    private static final String GOOGLE = "person@gmail.com";
    private static final String SUB = "google-sub-1";
    private static final Duration WINDOW = Duration.ofMinutes(15);

    private final UserRepository users = mock(UserRepository.class);
    private final EphemeralTokenService tokens = mock(EphemeralTokenService.class);
    private final NotificationEventPublisher mails = mock(NotificationEventPublisher.class);
    private final GoogleAccountEvents events = mock(GoogleAccountEvents.class);
    private final GoogleIdentityVerifier verifier = mock(GoogleIdentityVerifier.class);
    private final SecondaryEmailDomainPolicy policy = mock(SecondaryEmailDomainPolicy.class);
    private final SecondaryEmailService secondary = mock(SecondaryEmailService.class);
    private final ObjectMapper mapper = new ObjectMapper();
    private GoogleLinkService service;
    private final UUID organizationId = UUID.randomUUID();
    private User user;

    @BeforeEach
    void wire() {
        service = new GoogleLinkService(users, tokens, mails, events, verifier, policy, secondary,
                new RateLimitProperties(5, WINDOW, 3, WINDOW, 5, WINDOW, 3, WINDOW, 5, WINDOW, 20, WINDOW),
                new OtpProperties(Duration.ofMinutes(30), Duration.ofMinutes(5), 5), mapper);
        user = User.create("Ana", "Perez", "ana@utn.edu.ar", "$2a$12$h", Role.STUDENT, "v1");
        ReflectionTestUtils.setField(user, "accountStatus", AccountStatus.ACTIVE);
        ReflectionTestUtils.setField(user, "organizationId", organizationId);
        when(users.findByIdAndDeletedAtIsNull(user.getId())).thenReturn(Optional.of(user));
        when(users.saveAndFlush(any(User.class))).thenAnswer(call -> call.getArgument(0));
        when(verifier.verify("credential")).thenReturn(new GoogleIdentity(SUB, GOOGLE, true));
    }

    private static void assertCode(Runnable action, ApiException expected) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(ApiException.class,
                e -> assertThat(e.getCode()).isEqualTo(expected.getCode()));
    }

    private void pendingIntent(boolean replacementAccepted) throws Exception {
        String json = mapper.writeValueAsString(Map.of("sub", SUB, "email", GOOGLE,
                "replacementAccepted", replacementAccepted));
        when(tokens.find("google-link-intent:" + user.getId())).thenReturn(Optional.of(json));
    }

    // ---- requesting ----

    @Test
    void anUnknownAccountIsDenied() {
        assertCode(() -> service.request(UUID.randomUUID(), "credential", false), ApiException.accessDenied());
    }

    @Test
    void anAccountThatNeverActivatedCannotLinkGoogle() {
        ReflectionTestUtils.setField(user, "accountStatus", AccountStatus.PENDING_EMAIL);

        assertCode(() -> service.request(user.getId(), "credential", false),
                ApiException.pendingAccount(AccountStatus.PENDING_EMAIL));
    }

    @Test
    void anAccountThatAlreadyHasGoogleLinkedCannotLinkAnother() {
        user.linkGoogle("other-sub", "other@gmail.com");

        assertCode(() -> service.request(user.getId(), "credential", false), ApiException.googleAlreadyLinked());
    }

    @Test
    void aGoogleAccountLinkedToSomeoneElseIsRefused() {
        when(users.findByOrganizationIdAndGoogleSubAndDeletedAtIsNull(organizationId, SUB)).thenReturn(Optional.of(mock(User.class)));

        assertCode(() -> service.request(user.getId(), "credential", false), ApiException.googleSubjectTaken());
    }

    @Test
    void anAddressOfSomeoneElseIsRefusedAndNothingIsSent() {
        when(users.takenBySomeoneElse(organizationId, GOOGLE, user.getId())).thenReturn(true);

        assertCode(() -> service.request(user.getId(), "credential", false), ApiException.secondaryEmailTaken());

        verify(mails, never()).send(any(), any(UUID.class), anyString(), any());
    }

    @Test
    void replacingAnExistingBackupAddressHasToBeAcceptedFirst() {
        user.replaceSecondaryEmail("backup@example.test");

        assertCode(() -> service.request(user.getId(), "credential", false), ApiException.replacementRequired());
        verify(tokens, never()).generateOneTimeCode(anyString(), any());

        when(tokens.generateOneTimeCode(anyString(), any())).thenReturn("123456");
        assertThat(service.request(user.getId(), "credential", true).result())
                .isEqualTo(GoogleLinkResult.CODE_REQUIRED);
    }

    @Test
    void theQuotaStopsTooManyRequests() {
        when(tokens.checkRateLimit(anyString(), anyString(), any(), anyInt()))
                .thenReturn(Optional.of(Duration.ofSeconds(30)));

        assertCode(() -> service.request(user.getId(), "credential", false),
                ApiException.tooManyAttempts(Duration.ofSeconds(30)));

        verify(mails, never()).send(any(), any(UUID.class), anyString(), any());
    }

    @Test
    void aRequestSendsTheCodeToTheInstitutionalMailboxAndLinksNothingYet() {
        when(tokens.generateOneTimeCode(eq("google-link-code:" + user.getId()), any())).thenReturn("123456");

        var response = service.request(user.getId(), "credential", false);

        assertThat(response.result()).isEqualTo(GoogleLinkResult.CODE_REQUIRED);
        verify(mails).send(eq(EmailType.GOOGLE_LINK_CODE), eq(user.getId()), eq("ana@utn.edu.ar"),
                eq(Map.of("firstNames", "Ana", "code", "123456", "correo", GOOGLE)));
        verify(tokens).save(eq("google-link-intent:" + user.getId()), contains("\"sub\":\"google-sub-1\""), any());
        assertThat(user.isGoogleLinked()).isFalse();
    }

    // ---- confirming ----

    @Test
    void withoutAPendingRequestOrWithAnUnreadableOneTheCodeIsInvalid() {
        assertCode(() -> service.confirm(user.getId(), "123456"), ApiException.invalidCode());

        when(tokens.find("google-link-intent:" + user.getId())).thenReturn(Optional.of("not json"));
        assertCode(() -> service.confirm(user.getId(), "123456"), ApiException.invalidCode());
    }

    @Test
    void everythingTheRequestCheckedIsCheckedAgainBeforeTheCodeIsSpent() throws Exception {
        pendingIntent(true);

        user.linkGoogle("other-sub", "other@gmail.com");
        assertCode(() -> service.confirm(user.getId(), "123456"), ApiException.googleAlreadyLinked());
        user.unlinkGoogle();

        when(users.findByOrganizationIdAndGoogleSubAndDeletedAtIsNull(organizationId, SUB)).thenReturn(Optional.of(mock(User.class)));
        assertCode(() -> service.confirm(user.getId(), "123456"), ApiException.googleSubjectTaken());
        when(users.findByOrganizationIdAndGoogleSubAndDeletedAtIsNull(organizationId, SUB)).thenReturn(Optional.empty());

        when(users.takenBySomeoneElse(organizationId, GOOGLE, user.getId())).thenReturn(true);
        assertCode(() -> service.confirm(user.getId(), "123456"), ApiException.secondaryEmailTaken());
        when(users.takenBySomeoneElse(organizationId, GOOGLE, user.getId())).thenReturn(false);

        verify(tokens, never()).verifyOneTimeCode(anyString(), anyString());
    }

    @Test
    void aBackupAddressAddedAfterTheRequestStillNeedsTheReplacementToBeAccepted() throws Exception {
        pendingIntent(false);
        user.replaceSecondaryEmail("backup@example.test");

        assertCode(() -> service.confirm(user.getId(), "123456"), ApiException.replacementRequired());

        verify(tokens, never()).verifyOneTimeCode(anyString(), anyString());
    }

    @Test
    void aWrongCodeLinksNothing() throws Exception {
        pendingIntent(false);
        doThrow(ApiException.invalidCode()).when(tokens).verifyOneTimeCode(anyString(), anyString());

        assertCode(() -> service.confirm(user.getId(), "000000"), ApiException.invalidCode());

        verify(users, never()).saveAndFlush(any());
        assertThat(user.isGoogleLinked()).isFalse();
    }

    @Test
    void aRightCodeLinksGoogleMakesItTheVerifiedBackupAndSpendsTheRequest() throws Exception {
        pendingIntent(false);

        service.confirm(user.getId(), "123456");

        assertThat(user.isGoogleLinked()).isTrue();
        assertThat(user.getSecondaryEmail()).isEqualTo(GOOGLE);
        assertThat(user.isSecondaryEmailVerified()).isTrue();
        verify(events).linked(user.getId(), SUB, GOOGLE, null);
        verify(secondary).invalidateProofLink(user.getId());
        verify(tokens).consume("google-link-intent:" + user.getId());
    }

    @Test
    void anAcceptedReplacementReportsTheBackupAddressItReleased() throws Exception {
        user.replaceSecondaryEmail("backup@example.test");
        pendingIntent(true);

        service.confirm(user.getId(), "123456");

        verify(events).linked(user.getId(), SUB, GOOGLE, "backup@example.test");
    }

    @Test
    void aConflictOnTheSubjectAndAnyOtherConflictAreToldApart() throws Exception {
        pendingIntent(false);
        when(users.saveAndFlush(any(User.class))).thenThrow(
                new DataIntegrityViolationException("dup", new RuntimeException("violates uq_users_active_google_sub")));
        assertThatThrownBy(() -> service.confirm(user.getId(), "123456")).isInstanceOfSatisfying(ApiException.class,
                e -> assertThat(e.getCode()).isEqualTo(ApiException.googleSubjectTaken().getCode()));

        user.unlinkGoogle();
        when(users.saveAndFlush(any(User.class))).thenThrow(
                new DataIntegrityViolationException("dup", new RuntimeException("violates uq_users_secondary_email")));
        assertThatThrownBy(() -> service.confirm(user.getId(), "123456")).isInstanceOfSatisfying(ApiException.class,
                e -> assertThat(e.getCode()).isEqualTo(ApiException.secondaryEmailTaken().getCode()));

        user.unlinkGoogle();
        when(users.saveAndFlush(any(User.class))).thenThrow(new DataIntegrityViolationException("dup"));
        assertThatThrownBy(() -> service.confirm(user.getId(), "123456")).isInstanceOfSatisfying(ApiException.class,
                e -> assertThat(e.getCode()).isEqualTo(ApiException.secondaryEmailTaken().getCode()));
    }

    // ---- unlinking ----

    @Test
    void unlinkingNeedsALinkedAccount() {
        assertCode(() -> service.unlink(user.getId()), ApiException.googleLinkNotFound());
        assertCode(() -> service.unlink(UUID.randomUUID()), ApiException.accessDenied());

        verify(events, never()).unlinked(any(), anyString(), anyString());
    }

    @Test
    void unlinkingForgetsTheGoogleAccountAndTellsTheOutbox() {
        user.linkGoogle(SUB, GOOGLE);

        service.unlink(user.getId());

        assertThat(user.isGoogleLinked()).isFalse();
        verify(events).unlinked(user.getId(), SUB, GOOGLE);
    }
}
