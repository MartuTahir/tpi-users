package ar.edu.utn.frc.tup.p4.usersservice.users.entities;

import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.StaffInvitationState;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The life of a staff invitation: only a live one moves, and each move leaves its own trace. */
class StaffInvitationTest {

    private static final String HASH = "a".repeat(43);
    private static final Instant LATER = Instant.parse("2030-01-01T00:00:00Z");

    private final UUID inviter = UUID.randomUUID();

    private StaffInvitation live() {
        return StaffInvitation.create(EmailWhitelist.create("Ana@FRC.utn.edu.ar", Role.PROFESSOR, inviter),
                inviter, HASH, LATER);
    }

    @Test
    void aNewInvitationIsIssuedAtGenerationOneWithTheDataOfItsEntry() {
        StaffInvitation invitation = live();

        assertThat(invitation.getState()).isEqualTo(StaffInvitationState.ISSUED);
        assertThat(invitation.getGeneration()).isEqualTo(1);
        assertThat(invitation.getEmail()).isEqualTo("ana@frc.utn.edu.ar");
        assertThat(invitation.getRole()).isEqualTo(Role.PROFESSOR);
        assertThat(invitation.getInviterId()).isEqualTo(inviter);
        assertThat(invitation.getTokenHash()).isEqualTo(HASH);
        assertThat(invitation.getExpiresAt()).isEqualTo(LATER);
        assertThat(invitation.getWhitelistEntryId()).isNotNull();
        assertThat(invitation.getRequestId()).isNull();
        assertThat(invitation.getUserId()).isNull();
        assertThat(invitation.isLive()).isTrue();
    }

    @Test
    void aHashThatIsNotTheRightLengthOrNoExpiryIsRefused() {
        EmailWhitelist entry = EmailWhitelist.create("ana@frc.utn.edu.ar", Role.PROFESSOR, inviter);

        assertThatThrownBy(() -> StaffInvitation.create(entry, inviter, null, LATER))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> StaffInvitation.create(entry, inviter, "short", LATER))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> StaffInvitation.create(entry, inviter, HASH, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void theRequestAndTheUserCanBeAssociated() {
        StaffInvitation invitation = live();
        UUID request = UUID.randomUUID();
        UUID user = UUID.randomUUID();

        invitation.associateRequest(request);
        invitation.associateUser(user);

        assertThat(invitation.getRequestId()).isEqualTo(request);
        assertThat(invitation.getUserId()).isEqualTo(user);
    }

    @Test
    void everyStepBeforeTheCodeIsVerifiedIsLive() {
        StaffInvitation invitation = live();
        invitation.markOtpPending();

        assertThat(invitation.getState()).isEqualTo(StaffInvitationState.OTP_PENDING);
        assertThat(invitation.isLive()).isTrue();
    }

    @Test
    void rotatingTheTokenBumpsTheGenerationAndStartsOverAtIssued() {
        StaffInvitation invitation = live();
        invitation.markOtpPending();
        String next = "b".repeat(43);
        Instant nextExpiry = LATER.plusSeconds(60);

        invitation.rotateToken(next, nextExpiry);

        assertThat(invitation.getTokenHash()).isEqualTo(next);
        assertThat(invitation.getGeneration()).isEqualTo(2);
        assertThat(invitation.getExpiresAt()).isEqualTo(nextExpiry);
        assertThat(invitation.getState()).isEqualTo(StaffInvitationState.ISSUED);
    }

    @Test
    void aTokenCannotBeRotatedOnceTheInvitationIsOverOrWithBadData() {
        StaffInvitation invitation = live();
        assertThatThrownBy(() -> invitation.rotateToken(null, LATER)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> invitation.rotateToken("short", LATER)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> invitation.rotateToken(HASH, null)).isInstanceOf(IllegalStateException.class);

        invitation.markRevoked(Instant.now());
        assertThatThrownBy(() -> invitation.rotateToken("b".repeat(43), LATER))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void consumingMarksItVerifiedAndAcceptedOnlyOnce() {
        StaffInvitation invitation = live();
        Instant now = Instant.parse("2026-10-22T12:00:00Z");

        invitation.markConsumed(now);

        assertThat(invitation.getState()).isEqualTo(StaffInvitationState.VERIFIED);
        assertThat(invitation.isLive()).isFalse();
        assertThatThrownBy(() -> invitation.markConsumed(now)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(invitation::markOtpPending).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void revokingExpiringAndSupersedingOnlyMoveALiveInvitation() {
        StaffInvitation revoked = live();
        revoked.markRevoked(Instant.now());
        assertThat(revoked.getState()).isEqualTo(StaffInvitationState.REVOKED);

        StaffInvitation expired = live();
        expired.markExpired(Instant.now());
        assertThat(expired.getState()).isEqualTo(StaffInvitationState.EXPIRED);

        StaffInvitation superseded = live();
        superseded.markSuperseded(Instant.now());
        assertThat(superseded.getState()).isEqualTo(StaffInvitationState.SUPERSEDED);

        // Once over, none of them changes it again.
        revoked.markExpired(Instant.now());
        revoked.markSuperseded(Instant.now());
        expired.markRevoked(Instant.now());
        superseded.markExpired(Instant.now());
        assertThat(revoked.getState()).isEqualTo(StaffInvitationState.REVOKED);
        assertThat(expired.getState()).isEqualTo(StaffInvitationState.EXPIRED);
        assertThat(superseded.getState()).isEqualTo(StaffInvitationState.SUPERSEDED);
    }
}
