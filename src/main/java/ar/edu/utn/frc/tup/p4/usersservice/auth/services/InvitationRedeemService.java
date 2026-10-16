package ar.edu.utn.frc.tup.p4.usersservice.auth.services;

import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.SessionResponse;
import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.TokenResponse;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ClientContext;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.InvitationRedemptionService;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.InvitationRedemptionService.CourseCheck;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Objects;
import java.util.UUID;

/**
 * Orchestrates the public redeem of an invitation magic link. Lives in
 * {@code auth/} because emitting the session belongs here: it asks the roster
 * question over HTTP outside any transaction, and then opens the transaction
 * that consumes the token, activates the account and issues the session —
 * all together, so a failure leaves the student with a usable link.
 */
@SuppressWarnings("PMD.CommentSize") // Constructor @param tags push past the cap.
@Service
public class InvitationRedeemService {

    /** The users/ door with the invitation data and the redeem transaction. */
    private final InvitationRedemptionService redemption;

    /** Issues the real session of the magic-link login. */
    private final AuthService auth;

    /** Writes the session cookies on the response. */
    private final SessionCookieService cookies;

    /** Opens the transaction shared by redeem and session issuance. */
    private final TransactionTemplate tx;

    /**
 * @param invitationRedemptionService the users/ door to the invitation state
 * @param authService issues the session for the redeemed account
 * @param sessionCookieService writes the session cookies
 * @param transactionManager opens the shared transaction
 */
    public InvitationRedeemService(InvitationRedemptionService invitationRedemptionService,
                                   AuthService authService,
                                   SessionCookieService sessionCookieService,
                                   PlatformTransactionManager transactionManager) {
        this.redemption = invitationRedemptionService;
        this.auth = authService;
        this.cookies = sessionCookieService;
        this.tx = new TransactionTemplate(transactionManager);
    }

    /**
 * Redeems the invitation and answers with a session. The course code is
 * checked before the transaction; {@code UNAVAILABLE} is retryable and
 * consumes nothing, every other failure leaves the token alive for its
 * own error semantics.
 *
 * @param token the plaintext invitation token
 * @param invitationCode the course code the student typed
 * @param client where the request came from, for the access history
 * @param response the response that carries the session cookies
 * @return the session response (tokens travel in the cookies)
 */
    public SessionResponse redeem(String token, String invitationCode, ClientContext client,
                                  HttpServletResponse response) {
        return redeem(token, invitationCode, null, client, response);
    }

    /**
     * Redeems an invitation only in the organization selected by the public slug.
     * @param token the invitation token.
     * @param invitationCode the code supplied by the invitee.
     * @param organizationId the selected organization identifier.
     * @param client the client address and user agent.
     * @param response the HTTP response used to set cookies.
     * @return the authenticated session response.
 */
    public SessionResponse redeem(String token, String invitationCode, UUID organizationId,
                                  ClientContext client, HttpServletResponse response) {
        CourseCheck check = organizationId == null
                ? redemption.verifyCourseCode(token, invitationCode)
                : redemption.verifyCourseCode(token, invitationCode, organizationId);
        if (check == CourseCheck.UNAVAILABLE) {
            throw ApiException.courseUnavailable();
        }
        if (check == CourseCheck.LOCKED) {
            throw ApiException.invitationLocked();
        }
        if (check == CourseCheck.INVALID_TOKEN) {
            throw ApiException.invalidInvitation();
        }
        if (check == CourseCheck.NOT_MEMBER) {
            throw ApiException.invalidCode();
        }

        TokenResponse tokens = Objects.requireNonNull(tx.execute(status -> {
            UUID userId = organizationId == null
                    ? redemption.redeem(token) : redemption.redeem(token, organizationId);
            return auth.issueInvitationSession(userId, client);
        }), "the redeem transaction must return a token pair");
        cookies.writeTo(response, tokens);
        return SessionResponse.from(tokens);
    }
}
