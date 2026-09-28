package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

import java.util.Objects;

/**
 * The audit event of a whitelist entry being removed, on the
 * {@code identity.audit.events} topic.
 *
 * @param entryId   the id of the removed whitelist entry
 * @param removedBy the id of the operator who removed it
 */
public record WhitelistEntryRemovedPayload(String entryId, String removedBy) {
    /**
     * Validates that no field is null.
     *
     * @param entryId   the id of the removed whitelist entry
     * @param removedBy the id of the operator who removed it
     */
    public WhitelistEntryRemovedPayload {
        Objects.requireNonNull(entryId, "entryId is required");
        Objects.requireNonNull(removedBy, "removedBy is required");
    }
}
