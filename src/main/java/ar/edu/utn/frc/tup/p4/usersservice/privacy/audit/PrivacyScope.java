package ar.edu.utn.frc.tup.p4.usersservice.privacy.audit;

import java.util.UUID;

/** Maps an organization (or none) to the scope key used by every privacy table. */
public final class PrivacyScope {

    /** Scope key of platform accounts, which have no organization. */
    public static final String PLATFORM = "PLATFORM";

    private PrivacyScope() {
    }

    /**
     * @param organizationId organization id, or null for platform accounts
     * @return the organization id as text, or {@link #PLATFORM}
     */
    public static String key(UUID organizationId) {
        return organizationId == null ? PLATFORM : organizationId.toString();
    }

    /**
     * @param scopeKey a scope key
     * @return the organization id, or null for {@link #PLATFORM}
     */
    public static UUID organization(String scopeKey) {
        return PLATFORM.equals(scopeKey) ? null : UUID.fromString(scopeKey);
    }
}
