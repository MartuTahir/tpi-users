package ar.edu.utn.frc.tup.p4.usersservice.users.invitations.staff;

import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.EmailType;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.NotificationEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.TokenHashing;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.InstitutionalEmailPolicy;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.StaffInvitationRegisterRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.EmailWhitelist;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.StaffInvitation;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.StaffInvitationPack;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.TermsVersion;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.EffectivePermissionService;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.FactoryPack;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.InitialPackAssignment;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.PermissionAdministration;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.PermissionRuleException;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.StaffInvitationPackRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.UserEmailScopeGuard;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.AvatarService;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.TermsAcceptanceRecorder;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.TermsVersionService;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.UserUpsertedPublisher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * A staff invitation from the link to the account: looking at it, filling the form, proving the
 * mailbox with the code and asking for the code again. Whoever already has a live account is sent
 * to sign in, and a closed account is never brought back.
 */
class StaffInvitationHandlerTest {

    private static final UUID ORGANIZATION_ID = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final String EMAIL = "ana@frc.utn.edu.ar";
    private static final String TOKEN = "raw-token";
    private static final String PASSWORD = "A-valid-password-1";

    private final StaffInvitationTokenService tokens = mock(StaffInvitationTokenService.class);
    private final UserRepository users = mock(UserRepository.class);
    private final InstitutionalEmailPolicy emailPolicy = mock(InstitutionalEmailPolicy.class);
    private final PasswordEncoder encoder = mock(PasswordEncoder.class);
    private final NotificationEventPublisher mails = mock(NotificationEventPublisher.class);
    private final TermsVersionService terms = mock(TermsVersionService.class);
    private final TermsAcceptanceRecorder termsLog = mock(TermsAcceptanceRecorder.class);
    private final AvatarService avatars = mock(AvatarService.class);
    private final StaffInvitationHandler handler = new StaffInvitationHandler(tokens, users, emailPolicy,
            encoder, mails, terms, termsLog, mock(UserUpsertedPublisher.class), avatars);
    private final UserEmailScopeGuard emailScopeGuard = mock(UserEmailScopeGuard.class);
    private final InitialPackAssignment initialPacks = mock(InitialPackAssignment.class);
    private final OrganizationRepository organizations = mock(OrganizationRepository.class);
    private StaffInvitation invitation;

    @BeforeEach
    void anInvitationIsLive() {
        ReflectionTestUtils.setField(handler, "emailScopeGuard", emailScopeGuard);
        ReflectionTestUtils.setField(handler, "initialPacks", initialPacks);
        ReflectionTestUtils.setField(handler, "organizations", organizations);
        ReflectionTestUtils.setField(handler, "invitationPacks", mock(StaffInvitationPackRepository.class));
        invitation = StaffInvitation.create(
                EmailWhitelist.createForOrganization(ORGANIZATION_ID, EMAIL, Role.PROFESSOR, UUID.randomUUID()),
                UUID.randomUUID(), "a".repeat(43), Instant.parse("2030-01-01T00:00:00Z"));
        when(tokens.peek(TOKEN, ORGANIZATION_ID)).thenReturn(invitation);
        // The platform flow (no organization) peeks the same invitation by token alone.
        when(tokens.peek(TOKEN)).thenReturn(invitation);
        when(encoder.encode(PASSWORD)).thenReturn("hashed");
        TermsVersion active = mock(TermsVersion.class);
        when(active.getVersionCode()).thenReturn("v7");
        when(terms.getActiveVersion()).thenReturn(Optional.of(active));
    }

    // The no-organization calls are the platform flow, so they work on an invitation without one.
    private void platformInvitation() {
        invitation = StaffInvitation.create(
                EmailWhitelist.createForOrganization(null, EMAIL, Role.PROFESSOR, UUID.randomUUID()),
                UUID.randomUUID(), "a".repeat(43), Instant.parse("2030-01-01T00:00:00Z"));
        when(tokens.peek(TOKEN)).thenReturn(invitation);
    }

    private User existing(AccountStatus status, boolean deleted) {
        User user = User.createForOrganization(ORGANIZATION_ID, "Ana", "Perez", EMAIL, "$2a$12$h", Role.PROFESSOR, "v1");
        ReflectionTestUtils.setField(user, "accountStatus", status);
        if (deleted) {
            ReflectionTestUtils.setField(user, "deletedAt", Instant.now());
        }
        when(users.findByOrganizationIdAndEmailIn(ORGANIZATION_ID, List.of(EMAIL))).thenReturn(List.of(user));
        return user;
    }

    private static StaffInvitationRegisterRequest form(String password, String confirmation, String terms) {
        return new StaffInvitationRegisterRequest(TOKEN, "Ana", "Perez", password, confirmation, terms, null);
    }

    private static void assertInvalid(Runnable action) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(ApiException.class,
                e -> assertThat(e.getCode()).isEqualTo(ApiException.invalidInvitation().getCode()));
    }

    // ---- looking at the invitation ----

    @Test
    void aNewPersonIsSentToRegisterAndTheLinkCountsAsAPeek() {
        var response = handler.peek(TOKEN, ORGANIZATION_ID);

        assertThat(response.nextStep()).isEqualTo("register");
        assertThat(response.role()).isEqualTo(Role.PROFESSOR);
        verify(tokens).enforceRateLimit(eq("peek"), eq(TOKEN), any(), eq(120), eq(ORGANIZATION_ID));
    }

    @Test
    void anActiveAccountIsSentToSignIn() {
        existing(AccountStatus.ACTIVE, false);

        assertThat(handler.peek(TOKEN, ORGANIZATION_ID).nextStep()).isEqualTo("sign_in");
    }

    @Test
    void aDeletedOrDeactivatedAccountIsNeverInvitedBack() {
        existing(AccountStatus.ACTIVE, true);
        assertInvalid(() -> handler.peek(TOKEN, ORGANIZATION_ID));

        existing(AccountStatus.DEACTIVATED, false);
        assertInvalid(() -> handler.peek(TOKEN, ORGANIZATION_ID));
    }

    // ---- filling the form ----

    @Test
    void anActiveAccountThatRegistersAgainIsSentToSignIn() {
        existing(AccountStatus.ACTIVE, false);

        assertThat(handler.register(form(PASSWORD, PASSWORD, "v7"), ORGANIZATION_ID).nextStep()).isEqualTo("sign_in");

        verify(tokens, never()).stageRegistration(any(), any(), any(), any(), any());
    }

    @Test
    void aDeletedOrDeactivatedAccountCannotRegisterAgain() {
        existing(AccountStatus.ACTIVE, true);
        assertInvalid(() -> handler.register(form(PASSWORD, PASSWORD, "v7"), ORGANIZATION_ID));

        existing(AccountStatus.DEACTIVATED, false);
        assertInvalid(() -> handler.register(form(PASSWORD, PASSWORD, "v7"), ORGANIZATION_ID));
    }

    @Test
    void anAddressOutsideTheInstitutionIsRefusedForStaff() {
        doThrow(ApiException.accessDenied()).when(emailPolicy).validate(EMAIL, ORGANIZATION_ID);

        assertThatThrownBy(() -> handler.register(form(PASSWORD, PASSWORD, "v7"), ORGANIZATION_ID)).isInstanceOf(ApiException.class);

        verify(tokens, never()).stageRegistration(any(), any(), any(), any(), any());
    }

    @Test
    void theTermsHaveToBeTheOnesInForceNow() {
        assertThatThrownBy(() -> handler.register(form(PASSWORD, PASSWORD, "v6"), ORGANIZATION_ID))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getCode())
                        .isEqualTo(ApiException.termsVersionOutdated("x", "v7").getCode()));

        when(terms.getActiveVersion()).thenReturn(Optional.empty());
        assertThatThrownBy(() -> handler.register(form(PASSWORD, PASSWORD, "v7"), ORGANIZATION_ID))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void aPasswordThatDoesNotMatchItsConfirmationOrIsTooWeakIsRefused() {
        assertThatThrownBy(() -> handler.register(form(PASSWORD, "something-else", "v7"), ORGANIZATION_ID))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getCode())
                        .isEqualTo(ApiException.passwordMismatch("x").getCode()));
        assertThatThrownBy(() -> handler.register(form("weak", "weak", "v7"), ORGANIZATION_ID)).isInstanceOf(ApiException.class);

        verify(encoder, never()).encode(anyString());
        verify(tokens, never()).stageRegistration(any(), any(), any(), any(), any());
    }

    @Test
    void aValidFormStagesTheRegistrationWithTheHashAndMailsTheCode() {
        StaffInvitationTokenService.Challenge challenge =
                new StaffInvitationTokenService.Challenge(invitation, "654321");
        when(tokens.stageRegistration(eq(TOKEN), any(), eq("hashed"), eq(null), eq(ORGANIZATION_ID))).thenReturn(challenge);

        assertThat(handler.register(form(PASSWORD, PASSWORD, "v7"), ORGANIZATION_ID).nextStep()).isEqualTo("verify_email");

        verify(mails).send(eq(EmailType.TWO_FACTOR_CODE), eq("staff-invitation"), eq(invitation.getId()), eq(ORGANIZATION_ID), eq(EMAIL),
                eq(Map.of("firstNames", "Ana", "code", "654321")));
    }

    @Test
    void aPendingAccountKeepsItsIdWhenTheRegistrationIsStaged() {
        User pending = existing(AccountStatus.PENDING_EMAIL, false);
        when(tokens.stageRegistration(any(), any(), any(), eq(pending.getId()), eq(ORGANIZATION_ID)))
                .thenReturn(new StaffInvitationTokenService.Challenge(invitation, "111111"));

        handler.register(form(PASSWORD, PASSWORD, "v7"), ORGANIZATION_ID);

        verify(tokens).stageRegistration(eq(TOKEN), any(), eq("hashed"), eq(pending.getId()), eq(ORGANIZATION_ID));
    }

    // ---- the photo ----

    private static final String TOKEN_HASH = TokenHashing.sha256Base64Url(TOKEN);
    private static final String PENDING_KEY =
            "pending/invitation/" + TOKEN_HASH + "/" + UUID.randomUUID() + ".png";

    private static StaffInvitationRegisterRequest formWithPhoto(String avatarKey) {
        return new StaffInvitationRegisterRequest(TOKEN, "Ana", "Perez", PASSWORD, PASSWORD, "v7", avatarKey);
    }

    @Test
    void thePeekCarriesTheInvitedEmailForTheReadOnlyField() {
        platformInvitation();
        assertThat(handler.peek(TOKEN).email()).isEqualTo(EMAIL);
    }

    @Test
    void aPhotoOfThisInvitationIsStagedWithTheRegistration() {
        platformInvitation();
        when(tokens.stageRegistration(any(), any(), any(), any()))
                .thenReturn(new StaffInvitationTokenService.Challenge(invitation, "111111"));

        handler.register(formWithPhoto(PENDING_KEY));

        verify(avatars).checkInvitationUpload(TOKEN_HASH, PENDING_KEY);
        verify(tokens).stageRegistration(eq(TOKEN), any(), eq("hashed"), any());
    }

    @Test
    void aPhotoThatDoesNotPassTheCheckIsRefusedOnTheFormBeforeAnythingIsStaged() {
        platformInvitation();
        doThrow(ApiException.invalidAvatar("The uploaded file is not an allowed image type."))
                .when(avatars).checkInvitationUpload(TOKEN_HASH, PENDING_KEY);

        assertThatThrownBy(() -> handler.register(formWithPhoto(PENDING_KEY)))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getCode()).isEqualTo(ApiException.invalidAvatar("x").getCode()));

        verify(tokens, never()).stageRegistration(any(), any(), any(), any());
        verify(mails, never()).send(any(), anyString(), any(), any(), anyString(), any());
    }

    @Test
    void withoutAPhotoNothingIsChecked() {
        platformInvitation();
        when(tokens.stageRegistration(any(), any(), any(), any()))
                .thenReturn(new StaffInvitationTokenService.Challenge(invitation, "111111"));

        handler.register(form(PASSWORD, PASSWORD, "v7"));

        verify(avatars, never()).checkInvitationUpload(any(), any());
    }

    @Test
    void aBlankPhotoKeyIsNoPhotoAndDoesNotStopTheRegistration() {
        platformInvitation();
        when(tokens.stageRegistration(any(), any(), any(), any()))
                .thenReturn(new StaffInvitationTokenService.Challenge(invitation, "111111"));

        handler.register(formWithPhoto(""));

        verify(avatars, never()).checkInvitationUpload(any(), any());
        verify(tokens).stageRegistration(eq(TOKEN), any(), eq("hashed"), any());
    }

    @Test
    void aBlankStagedKeyPromotesNothing() {
        platformInvitation();
        when(tokens.consumeAfterOtp(TOKEN, "123456")).thenReturn(invitation);
        when(tokens.consumeRegistration(invitation.getId())).thenReturn(
                new StaffInvitationTokenService.StageRegistration("Ana", "Perez", "hashed", "v7", " "));

        handler.verifyOtp(TOKEN, "123456");

        verify(avatars, never()).promoteInvitation(any(), any(), any());
    }

    @Test
    void aPhotoThatIsGoneAtTheCodeStepDoesNotCostTheAccount() {
        platformInvitation();
        when(tokens.consumeAfterOtp(TOKEN, "123456")).thenReturn(invitation);
        when(tokens.consumeRegistration(invitation.getId())).thenReturn(
                new StaffInvitationTokenService.StageRegistration("Ana", "Perez", "hashed", "v7", PENDING_KEY));
        when(avatars.promoteInvitation(eq(TOKEN_HASH), eq(PENDING_KEY), any()))
                .thenThrow(ApiException.avatarNotUploaded());

        UUID id = handler.verifyOtp(TOKEN, "123456");

        ArgumentCaptor<User> saved = ArgumentCaptor.forClass(User.class);
        verify(users).saveAndFlush(saved.capture());
        assertThat(saved.getValue().getId()).isEqualTo(id);
        assertThat(saved.getValue().getAccountStatus()).isEqualTo(AccountStatus.ACTIVE);
        assertThat(saved.getValue().getAvatarRef()).isNull();
    }

    @Test
    void thePhotoUploadOfAnAccountThatCannotRegisterAnyMoreIsRefused() {
        existing(AccountStatus.ACTIVE, false);

        assertInvalid(() -> handler.avatarUpload(
                new ar.edu.utn.frc.tup.p4.usersservice.users.dto.InvitationAvatarUploadRequest(
                        TOKEN, "image/png", 1024L)));

        verify(avatars, never()).requestInvitationUpload(any(), any(), anyLong());
    }

    @Test
    void thePhotoUploadOfAPendingAccountIsAllowed() {
        existing(AccountStatus.PENDING_EMAIL, false);
        var presigned = new ar.edu.utn.frc.tup.p4.usersservice.users.dto.AvatarUploadResponse(
                "https://storage/put", PENDING_KEY, Instant.parse("2030-01-01T00:00:00Z"));
        when(avatars.requestInvitationUpload(TOKEN_HASH, "image/png", 1024L)).thenReturn(presigned);

        var response = handler.avatarUpload(
                new ar.edu.utn.frc.tup.p4.usersservice.users.dto.InvitationAvatarUploadRequest(
                        TOKEN, "image/png", 1024L));

        assertThat(response.key()).isEqualTo(PENDING_KEY);
    }

    @Test
    void theStagedPhotoBecomesTheAvatarOfTheNewAccount() {
        platformInvitation();
        when(tokens.consumeAfterOtp(TOKEN, "123456")).thenReturn(invitation);
        when(tokens.consumeRegistration(invitation.getId())).thenReturn(
                new StaffInvitationTokenService.StageRegistration("Ana", "Perez", "hashed", "v7", PENDING_KEY));
        when(avatars.promoteInvitation(eq(TOKEN_HASH), eq(PENDING_KEY), any())).thenReturn("avatars/final.png");

        handler.verifyOtp(TOKEN, "123456");

        ArgumentCaptor<User> saved = ArgumentCaptor.forClass(User.class);
        verify(users).saveAndFlush(saved.capture());
        assertThat(saved.getValue().getAvatarRef()).isEqualTo("avatars/final.png");
    }

    @Test
    void withoutAPhotoNothingIsPromoted() {
        platformInvitation();
        codeIsRight();

        handler.verifyOtp(TOKEN, "123456");

        verify(avatars, never()).promoteInvitation(any(), any(), any());
    }

    @Test
    void thePhotoUploadIsBoundToTheTokenAndNeedsALiveInvitation() {
        var presigned = new ar.edu.utn.frc.tup.p4.usersservice.users.dto.AvatarUploadResponse(
                "https://storage/put", PENDING_KEY, Instant.parse("2030-01-01T00:00:00Z"));
        when(avatars.requestInvitationUpload(TOKEN_HASH, "image/png", 1024L)).thenReturn(presigned);

        var response = handler.avatarUpload(
                new ar.edu.utn.frc.tup.p4.usersservice.users.dto.InvitationAvatarUploadRequest(
                        TOKEN, "image/png", 1024L));

        assertThat(response.key()).isEqualTo(PENDING_KEY);
        assertThat(response.url()).isEqualTo("https://storage/put");
    }

    @Test
    void thePhotoUploadOfAnInvalidInvitationIsRefused() {
        when(tokens.peek("dead")).thenThrow(ApiException.invalidInvitation());

        assertInvalid(() -> handler.avatarUpload(
                new ar.edu.utn.frc.tup.p4.usersservice.users.dto.InvitationAvatarUploadRequest(
                        "dead", "image/png", 1024L)));

        verify(avatars, never()).requestInvitationUpload(any(), any(), anyLong());
    }

    // ---- proving the mailbox ----

    private void codeIsRight() {
        when(tokens.consumeAfterOtp(TOKEN, "123456")).thenReturn(invitation);
        when(tokens.consumeAfterOtp(TOKEN, "123456", ORGANIZATION_ID)).thenReturn(invitation);
        when(tokens.consumeRegistration(invitation.getId())).thenReturn(
                new StaffInvitationTokenService.StageRegistration("Ana", "Perez", "hashed", "v7", null));
    }

    @Test
    void aNewPersonGetsAnActiveAccountAndTheirTermsAreLogged() {
        codeIsRight();

        UUID id = handler.verifyOtp(TOKEN, "123456", ORGANIZATION_ID);

        ArgumentCaptor<User> saved = ArgumentCaptor.forClass(User.class);
        verify(users).saveAndFlush(saved.capture());
        assertThat(saved.getValue().getId()).isEqualTo(id);
        assertThat(saved.getValue().getRole()).isEqualTo(Role.PROFESSOR);
        assertThat(saved.getValue().getAccountStatus()).isEqualTo(AccountStatus.ACTIVE);
        assertThat(saved.getValue().getEmail()).isEqualTo(EMAIL);
        verify(termsLog).recordSignUp(saved.getValue());
        assertThat(saved.getValue().getOrganizationId()).isEqualTo(ORGANIZATION_ID);
        verify(initialPacks).forNewAccount(id, ORGANIZATION_ID, Role.PROFESSOR);
        verify(tokens).enforceRateLimit(eq("verify-otp"), eq(TOKEN), any(), eq(10), eq(ORGANIZATION_ID));
    }

    @Test
    void anAccountThatWasWaitingOnItsMailIsResumedWithTheRoleOfTheInvitation() {
        codeIsRight();
        User pending = existing(AccountStatus.PENDING_EMAIL, false);

        UUID id = handler.verifyOtp(TOKEN, "123456", ORGANIZATION_ID);

        assertThat(id).isEqualTo(pending.getId());
        assertThat(pending.getAccountStatus()).isEqualTo(AccountStatus.ACTIVE);
        assertThat(pending.getRole()).isEqualTo(Role.PROFESSOR);
        verify(users).saveAndFlush(pending);
        verify(termsLog, never()).recordSignUp(any());
    }

    @Test
    void anAccountThatIsAlreadyActiveGetsNothingNew() {
        codeIsRight();
        existing(AccountStatus.ACTIVE, false);

        assertThat(handler.verifyOtp(TOKEN, "123456", ORGANIZATION_ID)).isNull();

        verify(users, never()).saveAndFlush(any());
    }

    @Test
    void aDeletedOrOtherwiseClosedAccountCannotBeActivated() {
        codeIsRight();
        existing(AccountStatus.PENDING_EMAIL, true);
        assertInvalid(() -> handler.verifyOtp(TOKEN, "123456", ORGANIZATION_ID));

        existing(AccountStatus.DEACTIVATED, false);
        assertInvalid(() -> handler.verifyOtp(TOKEN, "123456", ORGANIZATION_ID));

        verify(users, never()).saveAndFlush(any());
    }

    // ---- asking for the code again ----

    @Test
    void resendingMailsANewCodeWithTheStagedFirstName() {
        when(tokens.resend(TOKEN, ORGANIZATION_ID)).thenReturn(invitation);
        when(tokens.peekRegistration(invitation.getId())).thenReturn(
                new StaffInvitationTokenService.StageRegistration("Ana", "Perez", "hashed", "v7", null));
        when(tokens.issueOtp(invitation)).thenReturn("999999");

        handler.resendOtp(TOKEN, ORGANIZATION_ID);

        verify(mails).send(eq(EmailType.TWO_FACTOR_CODE), eq("staff-invitation"), eq(invitation.getId()), eq(ORGANIZATION_ID), eq(EMAIL),
                eq(Map.of("firstNames", "Ana", "code", "999999")));
        verify(tokens).enforceRateLimit(eq("resend-otp"), eq(TOKEN), any(), eq(3), eq(ORGANIZATION_ID));
    }

    @Test
    void anInvalidInvitationIsAnsweredLikeAnythingElseAndMailsNothing() {
        when(tokens.resend(TOKEN, ORGANIZATION_ID)).thenThrow(ApiException.invalidInvitation());

        handler.resendOtp(TOKEN, ORGANIZATION_ID);

        verify(mails, never()).send(any(), anyString(), any(), any(), anyString(), any());
    }

    @Test
    void anyOtherFailureWhileResendingIsNotHidden() {
        when(tokens.resend(TOKEN, ORGANIZATION_ID)).thenThrow(ApiException.invitationLocked());

        assertThatThrownBy(() -> handler.resendOtp(TOKEN, ORGANIZATION_ID)).isInstanceOfSatisfying(ApiException.class,
                e -> assertThat(e.getCode()).isEqualTo(ApiException.invitationLocked().getCode()));
    }

    // ---- invitations of the platform ----


    private static final UUID PACK_ID = UUID.fromString("00000000-0000-4000-8000-0000000000aa");

    private void inviterHolds(String... permissions) {
        EffectivePermissionService calculator = mock(EffectivePermissionService.class);
        when(calculator.snapshot(invitation.getInviterId())).thenReturn(Optional.of(
                new EffectivePermissionService.Snapshot(invitation.getInviterId(), null, 1L, Set.of(permissions))));
        ReflectionTestUtils.setField(handler, "effectivePermissions", calculator);
    }

    private PermissionAdministration invitedWithPack() {
        PermissionAdministration administration = mock(PermissionAdministration.class);
        StaffInvitationPackRepository carried = mock(StaffInvitationPackRepository.class);
        when(carried.findByInvitationId(invitation.getId()))
                .thenReturn(List.of(StaffInvitationPack.of(invitation.getId(), PACK_ID)));
        ReflectionTestUtils.setField(handler, "administration", administration);
        ReflectionTestUtils.setField(handler, "invitationPacks", carried);
        return administration;
    }

    @Test
    void anInvitationOfAnOrganizationNeverOpensWithoutThatOrganization() {
        assertInvalid(() -> handler.peek(TOKEN));
        assertInvalid(() -> handler.register(form(PASSWORD, PASSWORD, "v7")));
        assertInvalid(() -> handler.verifyOtp(TOKEN, "123456"));
        verify(tokens, never()).stageRegistration(any(), any(), any(), any());
        verify(tokens, never()).consumeAfterOtp(eq(TOKEN), anyString());
    }

    @Test
    void aPlatformInvitationAcceptsAnyAddress() {
        platformInvitation();
        when(tokens.stageRegistration(any(), any(), any(), any()))
                .thenReturn(new StaffInvitationTokenService.Challenge(invitation, "111111"));

        handler.register(form(PASSWORD, PASSWORD, "v7"));

        verify(emailPolicy, never()).validate(anyString(), any(UUID.class));
        verify(emailPolicy, never()).validate(anyString(), anyList());
    }

    @Test
    void aPlatformInvitationRegistersAnAccountWithoutOrganization() {
        platformInvitation();
        codeIsRight();

        UUID id = handler.verifyOtp(TOKEN, "123456");

        ArgumentCaptor<User> saved = ArgumentCaptor.forClass(User.class);
        verify(users).saveAndFlush(saved.capture());
        assertThat(saved.getValue().getId()).isEqualTo(id);
        assertThat(saved.getValue().getOrganizationId()).isNull();
        assertThat(saved.getValue().mustChangePassword()).isFalse();
        // The default pack of new platform accounts must not add more than the operator picked.
        verify(initialPacks, never()).forNewAccount(any(), any(), any());
    }

    @Test
    void aPlatformInvitationWithoutPacksGivesTheReadOnlyPack() {
        platformInvitation();
        codeIsRight();

        UUID id = handler.verifyOtp(TOKEN, "123456");

        verify(initialPacks).give(id, FactoryPack.PLATFORM_VIEWER);
    }

    @Test
    void aPlatformInvitationGivesItsPacksToTheNewAccountAsTheInviter() {
        platformInvitation();
        codeIsRight();
        inviterHolds("platform.account.write", "platform.access.write");
        PermissionAdministration administration = invitedWithPack();

        UUID id = handler.verifyOtp(TOKEN, "123456");

        verify(administration).assignPack(invitation.getInviterId(), id, PACK_ID);
        verify(initialPacks, never()).give(id, FactoryPack.PLATFORM_VIEWER);
    }

    @Test
    void aPlatformInvitationWhoseInviterLostAccessGivesNothing() {
        platformInvitation();
        codeIsRight();
        inviterHolds("platform.account.write");
        PermissionAdministration administration = invitedWithPack();

        assertThatThrownBy(() -> handler.verifyOtp(TOKEN, "123456")).isInstanceOfSatisfying(ApiException.class,
                e -> assertThat(e.getCode()).isEqualTo(ApiException.invitationNoLongerValid().getCode()));

        verify(administration, never()).assignPack(any(), any(), any());
    }

    @Test
    void aPlatformInvitationWhosePackIsGoneTellsToAskForANewOne() {
        platformInvitation();
        codeIsRight();
        inviterHolds("platform.account.write", "platform.access.write");
        PermissionAdministration administration = invitedWithPack();
        doThrow(new PermissionRuleException(PermissionRuleException.Rule.NOT_FOUND, Set.of(), "not found"))
                .when(administration).assignPack(any(), any(), any());

        assertThatThrownBy(() -> handler.verifyOtp(TOKEN, "123456")).isInstanceOfSatisfying(ApiException.class,
                e -> assertThat(e.getCode()).isEqualTo(ApiException.invitationNoLongerValid().getCode()));
    }

    @Test
    void aPlatformInvitationWithoutPacksStillGivesTheReadOnlyPackWhenTheInviterIsGone() {
        platformInvitation();
        codeIsRight();
        // No snapshot for the inviter at all: suspended or deleted since the invitation.
        ReflectionTestUtils.setField(handler, "effectivePermissions", mock(EffectivePermissionService.class));

        UUID id = handler.verifyOtp(TOKEN, "123456");

        verify(initialPacks).give(id, FactoryPack.PLATFORM_VIEWER);
    }
}
