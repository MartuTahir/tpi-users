package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;

import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;

/** Object key layout and ownership rules for assets. */
final class AssetKeys {

    /** First segment of an unconfirmed upload. */
    private static final String PENDING_SEGMENT = "pending";
    /** Where uploads land before confirmation. */
    static final String PENDING_PREFIX = PENDING_SEGMENT + "/";
    /** Where confirmed assets live. */
    private static final String FINAL_PREFIX = "assets/";
    /** Segments of a pending key. */
    private static final int PENDING_PARTS = 3;
    /** Lower-case registry-style id. */
    private static final Pattern SERVICE_ID = Pattern.compile("[a-z0-9-]{1,64}");
    /** Lower-case sha256 hex. */
    private static final Pattern HASH = Pattern.compile("[0-9a-f]{64}");

    private AssetKeys() { }

    /**
     * @param raw the service id sent by the gateway
     * @return a safe lower-case key segment
     */
    static String normalizeServiceId(String raw) {
        String id = raw == null ? "" : raw.toLowerCase(Locale.ROOT);
        if (!SERVICE_ID.matcher(id).matches()) {
            throw ApiException.accessDenied();
        }
        return id;
    }

    /**
     * @param serviceId a normalized service id
     * @param id random upload id
     * @return the pending key
     */
    static String pendingKey(String serviceId, UUID id) {
        return PENDING_PREFIX + serviceId + "/" + id;
    }

    /**
     * @param serviceId the caller's normalized id
     * @param key the key received at confirmation
     */
    static void requireOwnPendingKey(String serviceId, String key) {
        String[] parts = key == null ? new String[0] : key.split("/", -1);
        if (parts.length != PENDING_PARTS || !PENDING_SEGMENT.equals(parts[0])
                || !serviceId.equals(parts[1]) || !isCanonicalUuid(parts[2])) {
            throw ApiException.accessDenied();
        }
    }

    /**
     * @param value candidate hash
     * @return whether the value is lower-case SHA-256 hex
     */
    static boolean isHash(String value) {
        return value != null && HASH.matcher(value).matches();
    }

    /**
     * @param hash valid content hash
     * @return final object key
     */
    static String finalKey(String hash) {
        return FINAL_PREFIX + hash;
    }

    private static boolean isCanonicalUuid(String value) {
        try {
            return UUID.fromString(value).toString().equals(value);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }
}
