package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.MediaRejection;

import java.util.Locale;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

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

    /** Key of a logo an actor uploaded: pending/organizations/{actorId}/{uuid}.{ext}. */
    private static final String PENDING_KEY = PENDING_PREFIX + "%s/[0-9a-f-]{36}\\.(jpg|png|webp)";

    /** A confirmed logo: organizations/{orgId}/logo-{uuid}.{ext}; the uuid is the public version. */
    private static final Pattern FINAL_KEY =
            Pattern.compile("organizations/[0-9a-f-]{36}/logo-([0-9a-f-]{36})\\.(jpg|png|webp)");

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
        return key != null && Pattern.matches(PENDING_KEY.formatted(actorId), key);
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
        if (ref == null) {
            return null;
        }
        Matcher matcher = FINAL_KEY.matcher(ref);
        return matcher.matches() ? matcher.group(1) : null;
    }
}
