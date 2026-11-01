package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.MediaRejection;

import java.util.Locale;
import java.util.UUID;
import java.util.Set;

/**
 * The organization logo wire rules: object-key shapes and its size ceiling. The
 * allowed types and the upload TTL are the avatar rules ({@link AvatarRules}): the
 * ingestion path is the same, only the ceiling is lower and the owner is an
 * organization.
 */
@SuppressWarnings("PMD.CommentSize")
public final class LogoRules {

    /** Largest logo accepted, in bytes. */
    public static final long MAX_BYTES = 2L * 1024 * 1024;

    /** Prefix of an uploaded logo; the lifecycle rule on {@code pending/} covers it. */
    public static final String PENDING_PREFIX = "pending/organizations/";

    /** Extensions a stored logo can have. */
    private static final Set<String> EXTENSIONS = Set.of("jpg", "png", "webp");

    /** Folder of a confirmed logo key. */
    private static final String FINAL_PREFIX = "organizations/";
    /** Start of the file name of a confirmed logo. */
    private static final String FINAL_NAME = "logo-";

    private LogoRules() { }

    /**
     * @param contentType raw content type of the upload
     * @return the stored extension for an allowed image type
     */
    public static String extensionFor(String contentType) {
        String type = contentType == null ? "" : contentType.trim().toLowerCase(Locale.ROOT);
        String extension = AvatarRules.extensionOfType(type);
        if (extension == null) {
            throw ApiException.invalidLogo("Allowed content types: image/jpeg, image/png, image/webp.",
                    MediaRejection.contentTypeNotAllowed(AvatarRules.allowedTypes()));
        }
        return extension;
    }

    /**
     * @param size requested size in bytes
     */
    public static void requireAllowedSize(long size) {
        if (size < 1 || size > MAX_BYTES) {
            throw ApiException.invalidLogo("The logo must be between 1 byte and 2 MB.",
                    MediaRejection.sizeOutOfRange(MAX_BYTES));
        }
    }

    /**
     * @param actorId the platform actor
     * @param key the pending key to check
     * @return whether the key is a pending logo uploaded by that actor
     */
    public static boolean isPendingKeyFor(Object actorId, String key) {
        String prefix = PENDING_PREFIX + actorId + "/";
        return key != null && key.startsWith(prefix) && isUuidFile(key.substring(prefix.length()), "");
    }

    /**
     * @param pendingKey a validated pending logo key
     * @param organizationId the organization the logo will belong to
     * @return a unique final key {@code organizations/{orgId}/logo-{uuid}.{ext}}
     */
    public static String toFinalKey(String pendingKey, UUID organizationId) {
        String extension = pendingKey.substring(pendingKey.lastIndexOf('.'));
        return "organizations/" + organizationId + "/logo-" + UUID.randomUUID() + extension;
    }

    /**
     * @param ref a stored logo key, or {@code null}
     * @return the uuid that makes the public URL immutable, or {@code null} for no logo
     */
    public static String versionOf(String ref) {
        if (ref == null || !ref.startsWith(FINAL_PREFIX)) {
            return null;
        }
        String[] parts = ref.substring(FINAL_PREFIX.length()).split("/", -1);
        if (parts.length != 2 || !isCanonicalUuid(parts[0]) || !isUuidFile(parts[1], FINAL_NAME)) {
            return null;
        }
        return parts[1].substring(FINAL_NAME.length(), parts[1].lastIndexOf('.'));
    }

    // name = namePrefix + canonical uuid + "." + allowed extension
    private static boolean isUuidFile(String name, String namePrefix) {
        int dot = name.lastIndexOf('.');
        return dot > 0 && name.startsWith(namePrefix) && EXTENSIONS.contains(name.substring(dot + 1))
                && isCanonicalUuid(name.substring(namePrefix.length(), dot));
    }

    private static boolean isCanonicalUuid(String value) {
        try {
            return UUID.fromString(value).toString().equals(value);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }
}
