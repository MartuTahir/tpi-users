package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import java.util.UUID;

/**
 * The second door between the modules, next to {@link CredentialService}:
 * {@code auth/} orchestrates the public magic-link redeem, while the
 * invitation data (tokens in Redis, account state, outbox) stays in
 * {@code users/}. SPEC §5.3 rule U4 keeps this the only crossing.
 */
public interface InvitationRedemptionService {

    /**
 * Outcome of asking Courses whether the code matches the roster.
 */
    enum CourseCheck {
        /** The e-mail is on the invited cohort's roster and the code is its own. */
        MEMBER,
        /** The code does not match the e-mail or is another cohort's: spends an attempt. */
        NOT_MEMBER,
        /** Courses did not answer: no attempt and no token is consumed. */
        UNAVAILABLE,
        /** The wrong-code budget is exhausted and the token was burned. */
        LOCKED,
        /** The token is unknown, expired, consumed or belongs to a closed account. */
        INVALID_TOKEN
    }

    /**
 * Asks Courses about the code without opening a transaction.
 * @param token the plaintext invitation token
 * @param invitationCode the course code the student typed
 * @return what the caller must do next
 */
    CourseCheck verifyCourseCode(String token, String invitationCode);

    /**
 * Organization-scoped version of the roster check and invitation validation.
 * @param invitationCode the course invitation code.
 * @param organizationId the organization identifier that scopes the operation.
 * @param token the token presented by the caller.
 * @return the invalid, member, or roster-unavailable course result
 */
    CourseCheck verifyCourseCode(String token, String invitationCode, UUID organizationId);

    /**
 * Consumes the token, activates the account and joins the caller's
 * transaction, so the token and every outbox row commit together.
 * @param token the plaintext invitation token
 * @return the account that redeemed the link
 */
    UUID redeem(String token);

    /**
 * Consumes the token only when it is bound to the selected organization.
 * @param organizationId the organization identifier that scopes the operation.
 * @param token the token presented by the caller.
 * @return the redeemed account identifier
 */
    UUID redeem(String token, UUID organizationId);
}
