package ar.edu.utn.frc.tup.p4.usersservice.users.invitations;

import java.time.Duration;
import java.util.UUID;

/** Trusted data used to issue or reuse one course invitation token.
 * @param courseCohortId cohort the invitation belongs to
 * @param email normalized destination email
 * @param rosterEntryId roster entry the token represents
 * @param kind classification applied to the invited account
 * @param courseName course name shown in the invitation preview
 * @param requestedTtl TTL requested by Courses
 * @param resend whether to rotate any live token
 * @param organizationId trusted source organization for the course
 */
@SuppressWarnings("PMD.CommentSize") // Eight fields need individual Javadoc parameter descriptions.
public record InvitationTokenSpec(UUID courseCohortId, String email, UUID rosterEntryId,
                                  InvitationKind kind, String courseName, Duration requestedTtl,
                                  boolean resend, UUID organizationId) {
}
