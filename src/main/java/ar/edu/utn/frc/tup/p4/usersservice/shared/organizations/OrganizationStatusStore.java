package ar.edu.utn.frc.tup.p4.usersservice.shared.organizations;

import java.util.UUID;

/** Shared cache of organization lifecycle state for the gateway and services. */
public interface OrganizationStatusStore {

    /** What a guarded write did. */
    enum WriteResult {
        /** The store already held this state; nothing visible changed. */
        UNCHANGED,
        /** The state key was missing or different and now holds the given state. */
        WRITTEN,
        /** The store holds a newer revision, so the write was discarded. */
        STALE
    }

    /**
     * Persists the live state without an expiration, unless a newer one is stored.
     *
     * @param organizationId organization whose state is stored
     * @param status {@code ACTIVE} or {@code SUSPENDED}
     * @param revision monotonic revision of the database row holding this state
     * @return whether the state was written, already present or stale
     */
    WriteResult write(UUID organizationId, String status, long revision);
}
