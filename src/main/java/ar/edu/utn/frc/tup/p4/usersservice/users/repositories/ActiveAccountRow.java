package ar.edu.utn.frc.tup.p4.usersservice.users.repositories;

import java.util.UUID;

/** Id and organization of an ACTIVE, non-deleted account, for the active-ids page. */
public interface ActiveAccountRow {

    /** @return the account id */
    UUID getId();

    /** @return the account's organization, or null for a platform account */
    UUID getOrganizationId();
}
