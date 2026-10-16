package ar.edu.utn.frc.tup.p4.usersservice.auth.services;

import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.TokenResponse;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ClientContext;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.StaffInvitationStepResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.invitations.staff.StaffInvitationHandler;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Objects;
import java.util.UUID;

/**
 * Opens the session after a staff invitation mailbox code. The code is
 * consumed and the account is activated before the session is issued, each
 * in its own transaction. A failure while opening the session does not give
 * the single-use code back. Wrong-code counters live in Redis, so a database
 * rollback cannot erase them. The cookies are written only after the session
 * transaction commits.
 */
@Service
@SuppressWarnings("PMD.CommentSize") // Required method tags exceed PMD's line cap.
public class StaffInvitationSessionService {

    /** Activates the account once the mailbox code is accepted. */
    private final StaffInvitationHandler invitations;

    /** Issues the session for the activated account. */
    private final AuthService auth;

    /** Writes the session cookies on the response. */
    private final SessionCookieService cookies;

    /** Opens the transaction that issues the session. */
    private final TransactionTemplate tx;

    /**
 * @param invitationHandler activates the account after the mailbox code
 * @param authService issues the session
 * @param sessionCookieService writes the session cookies
 * @param transactionManager opens the session transaction
 */
    public StaffInvitationSessionService(StaffInvitationHandler invitationHandler,
                                         AuthService authService,
                                         SessionCookieService sessionCookieService,
                                         PlatformTransactionManager transactionManager) {
        this.invitations = invitationHandler;
        this.auth = authService;
        this.cookies = sessionCookieService;
        this.tx = new TransactionTemplate(transactionManager);
    }

    /**
 * Verifies the code and opens a session only for a newly activated account.
 * @param token plaintext invitation token
 * @param code mailbox code
 * @param client client IP and user agent
 * @param response response that receives the session cookies
 * @return next step, with expires_in when a session was issued
 */
    public StaffInvitationStepResponse verify(String token, String code, ClientContext client,
                                              HttpServletResponse response) {
        return verify(token, code, null, client, response);
    }

    /**
     * Verifies an invitation only in the organization selected by the public slug.
     * @param token the invitation token.
     * @param code the verification code supplied by the invitee.
     * @param organizationId the selected organization identifier.
     * @param client the client address and user agent.
     * @param response the HTTP response used to set cookies.
     * @return the next invitation step for the invitee.
 */
    public StaffInvitationStepResponse verify(String token, String code, UUID organizationId, ClientContext client,
                                               HttpServletResponse response) {
        UUID userId = invitations.verifyOtp(token, code, organizationId);
        if (userId == null) {
            return new StaffInvitationStepResponse("sign_in");
        }
        TokenResponse tokens = Objects.requireNonNull(tx.execute(status ->
                auth.issueInvitationSession(userId, client)),
                "the staff invitation session must return a token pair");
        cookies.writeTo(response, tokens);
        return new StaffInvitationStepResponse("portal", tokens.expiresIn());
    }
}
