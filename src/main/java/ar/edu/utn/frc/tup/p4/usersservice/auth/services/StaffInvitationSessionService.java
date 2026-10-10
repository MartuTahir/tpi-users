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
 * Opens the session after a staff invitation mailbox code. Activation and
 * session issuance share one transaction, the same way a course invitation
 * redeem does; the cookies are written only after that transaction commits.
 */
@Service
public class StaffInvitationSessionService {

    /** Activates the account once the mailbox code is accepted. */
    private final StaffInvitationHandler invitations;

    /** Issues the session for the activated account. */
    private final AuthService auth;

    /** Writes the session cookies on the response. */
    private final SessionCookieService cookies;

    /** Opens the transaction shared by activation and session issuance. */
    private final TransactionTemplate tx;

    /**
     * @param invitationHandler activates the account after the mailbox code
     * @param authService issues the session
     * @param sessionCookieService writes the session cookies
     * @param transactionManager opens the shared transaction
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
        Verified verified = Objects.requireNonNull(tx.execute(status -> {
            UUID userId = invitations.verifyOtp(token, code);
            if (userId == null) {
                return new Verified(null);
            }
            return new Verified(auth.issueInvitationSession(userId, client));
        }), "the staff invitation verification must return a result");
        if (verified.tokens() == null) {
            return new StaffInvitationStepResponse("sign_in");
        }
        cookies.writeTo(response, verified.tokens());
        return new StaffInvitationStepResponse("portal", verified.tokens().expiresIn());
    }

    /**
     * The session issued for this verification, absent when none was opened.
     *
     * @param tokens issued session, or null when the invitation still needs a sign-in
     */
    private record Verified(TokenResponse tokens) { }
}
