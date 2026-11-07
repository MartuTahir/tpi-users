package ar.edu.utn.frc.tup.p4.usersservice.users.notes;

import java.util.UUID;

/** Server-side academic authority, never a frontend directory decision. */
@SuppressWarnings("PMD.CommentSize")
public interface NoteMembershipClient {
    /** Fail-closed result of one individual membership check. */
    enum Access {
        /** Active student or write-capable professor in an ACTIVE cohort. */
        ALLOWED,
        /** Confirmed ineligible or unknown. */
        DENIED,
        /** No usable authoritative answer. */
        UNAVAILABLE
    }

    /** @param organization organization that owns the person's account; a missing one is never defaulted
     * @param cohort candidate cohort
     * @param person individual whose membership must be verified
     * @return authoritative eligibility
     */
    Access check(UUID organization, UUID cohort, UUID person);
}
