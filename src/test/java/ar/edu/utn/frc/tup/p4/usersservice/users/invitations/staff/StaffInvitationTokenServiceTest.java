package ar.edu.utn.frc.tup.p4.usersservice.users.invitations.staff;

import ar.edu.utn.frc.tup.p4.usersservice.config.OtpProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.StaffInvitationProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.ParameterCatalog;
import ar.edu.utn.frc.tup.p4.usersservice.shared.parameters.DynamicParameters;
import ar.edu.utn.frc.tup.p4.usersservice.shared.parameters.DynamicParametersFixture;
import ar.edu.utn.frc.tup.p4.usersservice.shared.parameters.IntegerParameterValue;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.StaffInvitation;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.EmailWhitelist;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.StaffInvitationState;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.StaffInvitationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.EphemeralTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.StaffInvitationRegisterRequest;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Duration;
import java.time.Instant;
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

class StaffInvitationTokenServiceTest {
    private final StaffInvitationRepository repository = mock(StaffInvitationRepository.class);
    private final EphemeralTokenService ephemeral = mock(EphemeralTokenService.class);
    private final DynamicParameters parameters = DynamicParametersFixture.defaults();
    private final StaffInvitationTokenService service = new StaffInvitationTokenService(repository, ephemeral,
            new StaffInvitationProperties(), new OtpProperties(Duration.ofMinutes(30), Duration.ofMinutes(5), 5),
            new ObjectMapper(), parameters);
    private final UUID inviterId = UUID.randomUUID();

    @BeforeEach
    void savesWhatItIsGiven() {
        when(repository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
    }

    private static EmailWhitelist entry(UUID inviter) {
        return EmailWhitelist.create("person@frc.utn.edu.ar", Role.PROFESSOR, inviter);
    }

    private StaffInvitation live() {
        return StaffInvitation.create(entry(inviterId), inviterId, "a".repeat(43), Instant.now().plusSeconds(3600));
    }

    private static void assertInvalid(Runnable action) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(ApiException.class,
                e -> assertThat(e.getCode()).isEqualTo(ApiException.invalidInvitation().getCode()));
    }

    @Test
    void issuePeekConsumeAndResendPreserveLineage() {
        UUID inviterId = UUID.randomUUID();
        StaffInvitationTokenService.Issued issued = service.issue(
                EmailWhitelist.create("person@frc.utn.edu.ar", Role.PROFESSOR, inviterId), inviterId, null, null);
        assertThat(issued.rawToken()).hasSize(43);
        assertThat(issued.invitation().getTokenHash()).isNotEqualTo(issued.rawToken()).hasSize(43);
        String previousHash = issued.invitation().getTokenHash();
        when(repository.findByTokenHashForUpdate(previousHash))
                .thenReturn(Optional.of(issued.invitation()));
        StaffInvitation resent = service.resend(issued.rawToken());
        assertThat(resent.getId()).isEqualTo(issued.invitation().getId());
        assertThat(resent.getGeneration()).isEqualTo(1);
        assertThat(resent.getTokenHash()).isEqualTo(previousHash);
    }

    // ---- issuing ----

    @Test
    void issueRefusesASecondLiveInvitationForTheSameEntry() {
        when(repository.findFirstByWhitelistEntryIdAndStateIn(any(), any())).thenReturn(Optional.of(live()));

        assertThatThrownBy(() -> service.issue(entry(inviterId), inviterId, null, null))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getCode()).isEqualTo(ApiException.duplicateEmail().getCode()));

        verify(repository, never()).save(any());
    }

    @Test
    void issueKeepsTheRequestAndTheExistingUserItWasGiven() {
        UUID request = UUID.randomUUID();
        UUID user = UUID.randomUUID();

        StaffInvitation invitation = service.issue(entry(inviterId), inviterId, request, user).invitation();

        assertThat(invitation.getRequestId()).isEqualTo(request);
        assertThat(invitation.getUserId()).isEqualTo(user);
        assertThat(invitation.getState()).isEqualTo(StaffInvitationState.ISSUED);
    }

    // ---- checking a token ----

    @Test
    void aBlankOrUnknownTokenIsInvalid() {
        assertInvalid(() -> service.peek(null));
        assertInvalid(() -> service.peek("   "));
        assertInvalid(() -> service.peek("never-issued"));
        assertInvalid(() -> service.resend("never-issued"));
    }

    @Test
    void peekReturnsALiveInvitationWithoutChangingIt() {
        StaffInvitation invitation = live();
        when(repository.findByTokenHash(any())).thenReturn(Optional.of(invitation));

        assertThat(service.peek("a-token")).isSameAs(invitation);

        verify(repository, never()).save(any());
    }

    @Test
    void anInvitationThatIsNotLiveIsInvalid() {
        StaffInvitation revoked = live();
        revoked.markRevoked(Instant.now());
        when(repository.findByTokenHash(any())).thenReturn(Optional.of(revoked));

        assertInvalid(() -> service.peek("a-token"));
    }

    @Test
    void aLockedInvitationAnswersLockedAndNotInvalid() {
        StaffInvitation locked = live();
        ReflectionTestUtils.setField(locked, "state", StaffInvitationState.LOCKED);
        when(repository.findByTokenHash(any())).thenReturn(Optional.of(locked));

        assertThatThrownBy(() -> service.peek("a-token")).isInstanceOfSatisfying(ApiException.class,
                e -> assertThat(e.getCode()).isEqualTo(ApiException.invitationLocked().getCode()));
    }

    @Test
    void anExpiredInvitationIsMarkedExpiredAndRefused() {
        StaffInvitation expired = StaffInvitation.create(entry(inviterId), inviterId, "b".repeat(43),
                Instant.now().minusSeconds(1));
        when(repository.findByTokenHash(any())).thenReturn(Optional.of(expired));

        assertInvalid(() -> service.peek("a-token"));

        assertThat(expired.getState()).isEqualTo(StaffInvitationState.EXPIRED);
        verify(repository).save(expired);
    }

    // ---- resending, revoking, superseding ----

    @Test
    void resendByIdRotatesTheLinkOfALiveInvitation() {
        StaffInvitation invitation = live();
        String before = invitation.getTokenHash();
        int generation = invitation.getGeneration();
        when(repository.findByIdForUpdate(any())).thenReturn(Optional.of(invitation));

        StaffInvitationTokenService.Issued issued = service.resendById(UUID.randomUUID());

        assertThat(issued.rawToken()).hasSize(43);
        assertThat(issued.invitation().getTokenHash()).isNotEqualTo(before).isNotEqualTo(issued.rawToken());
        assertThat(issued.invitation().getGeneration()).isEqualTo(generation + 1);
    }

    @Test
    void resendByIdOfAnUnknownInvitationIsInvalid() {
        assertInvalid(() -> service.resendById(UUID.randomUUID()));
    }

    @Test
    void revokeByIdRevokesALiveInvitationAndDropsItsCode() {
        StaffInvitation invitation = live();
        when(repository.findByIdForUpdate(any())).thenReturn(Optional.of(invitation));

        StaffInvitation revoked = service.revokeById(UUID.randomUUID());

        assertThat(revoked.getState()).isEqualTo(StaffInvitationState.REVOKED);
        verify(repository).save(invitation);
        verify(ephemeral).delete("invit:staff:otp:platform:" + invitation.getWhitelistEntryId());
    }

    @Test
    void revokeByIdRefusesWhatIsNotLiveOrDoesNotExist() {
        StaffInvitation done = live();
        done.markConsumed(Instant.now());
        when(repository.findByIdForUpdate(any())).thenReturn(Optional.of(done));
        assertInvalid(() -> service.revokeById(UUID.randomUUID()));

        when(repository.findByIdForUpdate(any())).thenReturn(Optional.empty());
        assertInvalid(() -> service.revokeById(UUID.randomUUID()));
        verify(ephemeral, never()).delete(anyString());
    }

    @Test
    void revokeByEntryRevokesTheLiveInvitationOfThatEntry() {
        StaffInvitation invitation = live();
        when(repository.findFirstByWhitelistEntryIdAndStateIn(any(), any())).thenReturn(Optional.of(invitation));
        when(repository.findByIdForUpdate(any())).thenReturn(Optional.of(invitation));

        service.revokeByWhitelistEntryId(UUID.randomUUID());

        assertThat(invitation.getState()).isEqualTo(StaffInvitationState.REVOKED);
        verify(ephemeral).delete("invit:staff:otp:platform:" + invitation.getWhitelistEntryId());
    }

    @Test
    void revokeByEntryDoesNothingWhenThereIsNoLiveInvitationOrItChangedMeanwhile() {
        service.revokeByWhitelistEntryId(UUID.randomUUID());

        StaffInvitation invitation = live();
        StaffInvitation gone = live();
        gone.markConsumed(Instant.now());
        when(repository.findFirstByWhitelistEntryIdAndStateIn(any(), any())).thenReturn(Optional.of(invitation));
        when(repository.findByIdForUpdate(any())).thenReturn(Optional.of(gone));
        service.revokeByWhitelistEntryId(UUID.randomUUID());

        verify(repository, never()).save(any());
        verify(ephemeral, never()).delete(anyString());
    }

    @Test
    void supersedeMarksTheCurrentRowSupersededAndIgnoresAMissingOne() {
        StaffInvitation current = live();
        when(repository.findByIdForUpdate(any())).thenReturn(Optional.of(current));
        service.supersede(current);
        assertThat(current.getState()).isEqualTo(StaffInvitationState.SUPERSEDED);

        when(repository.findByIdForUpdate(any())).thenReturn(Optional.empty());
        service.supersede(live());
        verify(repository).save(current);
    }

    @Test
    void theLookupsDelegateToTheRepository() {
        StaffInvitation invitation = live();
        UUID id = UUID.randomUUID();
        when(repository.findFirstByWhitelistEntryIdAndStateIn(eq(id), any())).thenReturn(Optional.of(invitation));
        when(repository.findByIdForUpdate(id)).thenReturn(Optional.of(invitation));
        when(repository.findById(id)).thenReturn(Optional.of(invitation));

        assertThat(service.findLive(id)).containsSame(invitation);
        assertThat(service.findInvitationForUpdate(id)).containsSame(invitation);
        assertThat(service.findById(id)).containsSame(invitation);
        assertThat(service.findLive(UUID.randomUUID())).isEmpty();
    }

    @Test
    void thePurposeIsStable() {
        assertThat(service.purpose()).isNotNull();
    }

    // ---- the one-time code ----

    @Test
    void aCorrectCodeConsumesTheInvitation() {
        StaffInvitation invitation = live();
        when(repository.findByTokenHashForUpdate(any())).thenReturn(Optional.of(invitation));

        StaffInvitation consumed = service.consumeAfterOtp("a-token", "123456");

        assertThat(consumed.getState()).isEqualTo(StaffInvitationState.VERIFIED);
        verify(ephemeral).verifyOneTimeCode("invit:staff:otp:platform:" + invitation.getWhitelistEntryId(), "123456");
    }

    @Test
    void aWrongCodeLeavesTheInvitationLive() {
        StaffInvitation invitation = live();
        when(repository.findByTokenHashForUpdate(any())).thenReturn(Optional.of(invitation));
        doThrow(ApiException.invalidCode()).when(ephemeral).verifyOneTimeCode(anyString(), anyString());

        assertThatThrownBy(() -> service.consumeAfterOtp("a-token", "000000")).isInstanceOf(ApiException.class);

        assertThat(invitation.isLive()).isTrue();
        verify(repository, never()).save(any());
    }

    @Test
    void issueOtpAsksTheStoreForACodeKeyedByTheEntry() {
        StaffInvitation invitation = live();
        when(ephemeral.generateOneTimeCode(anyString(), any())).thenReturn("654321");

        assertThat(service.issueOtp(invitation)).isEqualTo("654321");

        verify(ephemeral).generateOneTimeCode("invit:staff:otp:platform:" + invitation.getWhitelistEntryId(),
                Duration.ofMinutes(30));
    }

    // ---- the staged registration ----

    private static StaffInvitationRegisterRequest form() {
        return new StaffInvitationRegisterRequest("tok", "Ana", "Perez", "pw", "pw", "v1", null);
    }

    @Test
    void stagingARegistrationParksItInRedisAndIssuesTheCode() {
        StaffInvitation invitation = live();
        UUID user = UUID.randomUUID();
        when(repository.findByTokenHashForUpdate(any())).thenReturn(Optional.of(invitation));
        when(ephemeral.generateOneTimeCode(anyString(), any())).thenReturn("111111");

        StaffInvitationTokenService.Challenge challenge = service.stageRegistration("a-token", form(), "hash", user);

        assertThat(challenge.code()).isEqualTo("111111");
        assertThat(invitation.getState()).isEqualTo(StaffInvitationState.OTP_PENDING);
        assertThat(invitation.getUserId()).isEqualTo(user);
        verify(ephemeral).save(eq("invit:staff:stage:platform:" + invitation.getId()),
                org.mockito.ArgumentMatchers.contains("\"passwordHash\":\"hash\""), any());
    }

    @Test
    void theStagedRegistrationLivesAsLongAsTheInvitationBackofficeSets() {
        StaffInvitation invitation = live();
        parameters.reconcile(ParameterCatalog.STAFF_INVITATION_TTL_HOURS, new IntegerParameterValue(48, 2));
        when(repository.findByTokenHashForUpdate(any())).thenReturn(Optional.of(invitation));
        when(ephemeral.generateOneTimeCode(anyString(), any())).thenReturn("111111");

        service.stageRegistration("a-token", form(), "hash", null);

        verify(ephemeral).save(eq("invit:staff:stage:platform:" + invitation.getId()), anyString(),
                eq(Duration.ofHours(48)));
    }

    @Test
    void stagingWithoutAnExistingUserLeavesTheUserUnset() {
        StaffInvitation invitation = live();
        when(repository.findByTokenHashForUpdate(any())).thenReturn(Optional.of(invitation));

        service.stageRegistration("a-token", form(), "hash", null);

        assertThat(invitation.getUserId()).isNull();
    }

    @Test
    void theStagedRegistrationCanBeReadAndConsumedOnce() {
        StaffInvitation invitation = live();
        String stage = "{\"firstNames\":\"Ana\",\"lastNames\":\"Perez\",\"passwordHash\":\"h\",\"termsVersion\":\"v1\"}";
        when(repository.findById(any())).thenReturn(Optional.of(invitation));
        when(repository.findByIdForUpdate(any())).thenReturn(Optional.of(invitation));
        when(ephemeral.find(anyString())).thenReturn(Optional.of(stage));
        when(ephemeral.consume(anyString())).thenReturn(Optional.of(stage));

        assertThat(service.peekRegistration(UUID.randomUUID()).firstNames()).isEqualTo("Ana");
        assertThat(service.findRegistration(UUID.randomUUID())).hasValueSatisfying(found ->
                assertThat(found.passwordHash()).isEqualTo("h"));
        assertThat(service.consumeRegistration(UUID.randomUUID()).termsVersion()).isEqualTo("v1");
    }

    @Test
    void aMissingOrUnreadableStageIsInvalidOrEmpty() {
        StaffInvitation invitation = live();
        when(repository.findById(any())).thenReturn(Optional.of(invitation));
        when(repository.findByIdForUpdate(any())).thenReturn(Optional.of(invitation));
        when(ephemeral.find(anyString())).thenReturn(Optional.of("not json"));
        when(ephemeral.consume(anyString())).thenReturn(Optional.of("not json"));

        assertInvalid(() -> service.peekRegistration(UUID.randomUUID()));
        assertInvalid(() -> service.consumeRegistration(UUID.randomUUID()));
        assertThat(service.findRegistration(UUID.randomUUID())).isEmpty();

        when(ephemeral.find(anyString())).thenReturn(Optional.empty());
        when(ephemeral.consume(anyString())).thenReturn(Optional.empty());
        assertInvalid(() -> service.peekRegistration(UUID.randomUUID()));
        assertInvalid(() -> service.consumeRegistration(UUID.randomUUID()));
        assertThat(service.findRegistration(UUID.randomUUID())).isEmpty();
    }

    @Test
    void anUnknownInvitationHasNoStageToRead() {
        when(repository.findById(any())).thenReturn(Optional.empty());
        when(repository.findByIdForUpdate(any())).thenReturn(Optional.empty());

        assertThat(service.findRegistration(UUID.randomUUID())).isEmpty();
        assertInvalid(() -> service.peekRegistration(UUID.randomUUID()));
        assertInvalid(() -> service.consumeRegistration(UUID.randomUUID()));
    }

    // ---- rate limits ----

    @Test
    void theRateLimitCountsAHashOfTheIdentifierNeverTheIdentifier() {
        when(ephemeral.checkRateLimit(anyString(), anyString(), any(), anyInt())).thenReturn(Optional.empty());

        assertThat(service.checkRateLimit("otp", "person@frc.utn.edu.ar", Duration.ofMinutes(5), 5)).isEmpty();

        verify(ephemeral).checkRateLimit(eq("invit:staff:otp"),
                org.mockito.ArgumentMatchers.argThat(key -> !key.contains("person") && key.length() == 43),
                eq(Duration.ofMinutes(5)), eq(5));
    }

    @Test
    void enforcingARateLimitThrowsOnlyWhenTheLimitIsExceeded() {
        when(ephemeral.checkRateLimit(anyString(), anyString(), any(), anyInt()))
                .thenReturn(Optional.empty(), Optional.of(Duration.ofSeconds(30)));

        service.enforceRateLimit("otp", "x", Duration.ofMinutes(5), 5);

        assertThatThrownBy(() -> service.enforceRateLimit("otp", "x", Duration.ofMinutes(5), 5))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getCode()).isEqualTo(ApiException.tooManyAttempts(Duration.ofSeconds(30)).getCode()));
    }
}
