package ar.edu.utn.frc.tup.p4.usersservice.auth.services;

import ar.edu.utn.frc.tup.p4.usersservice.users.dto.StaffInvitationStepResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.invitations.staff.StaffInvitationHandler;
import org.springframework.stereotype.Service;

import java.util.UUID;

/**
 * Finishes a staff invitation after its mailbox code. The code is consumed and
 * the account is activated, but no session is opened: the person signs in
 * afterwards with their password and second factor, as the front asks them
 * to. Issuing cookies here only left an orphan session nobody used.
 */
@Service
public class StaffInvitationSessionService {

    /** The step that sends the invitee to the sign-in screen. */
    private static final String SIGN_IN_STEP = "sign_in";

    /** Activates the account once the mailbox code is accepted. */
    private final StaffInvitationHandler invitations;

    /**
 * @param invitationHandler activates the account after the mailbox code
 */
    public StaffInvitationSessionService(StaffInvitationHandler invitationHandler) {
        this.invitations = invitationHandler;
    }

    /**
     * Verifies an invitation only in the organization selected by the public slug.
     * @param token the invitation token.
     * @param code the verification code supplied by the invitee.
     * @param organizationId the selected organization identifier.
     * @return the sign-in step, whether the account was new or already active.
 */
    public StaffInvitationStepResponse verify(String token, String code, UUID organizationId) {
        invitations.verifyOtp(token, code, organizationId);
        return new StaffInvitationStepResponse(SIGN_IN_STEP);
    }
}
