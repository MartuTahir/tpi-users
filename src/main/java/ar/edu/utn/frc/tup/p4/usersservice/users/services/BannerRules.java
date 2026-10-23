package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.MediaRejection;

import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * The banner wire rules: object-key shapes and the messages of its limits. The
 * allowed types, size ceiling and upload TTL are the avatar's
 * ({@link AvatarRules}): both are profile images with the same ingestion path.
 */
public final class BannerRules {

    /** Prefix of an uploaded banner; the lifecycle rule on {@code pending/} covers it. */
    public static final String PENDING_PREFIX = "pending/banner/";

    /** Prefix of a confirmed banner. */
    private static final String FINAL_PREFIX = "banners/";

    /** Key of a banner a profile uploaded: pending/banner/{userId}/{uuid}.{ext}. */
    private static final String PENDING_KEY = PENDING_PREFIX + "%s/[0-9a-f-]{36}\\.(jpg|png|webp)";

    private BannerRules() { }

    /**
     * @param contentType raw content type of the upload
     * @return the stored extension for an allowed image type
     */
    public static String extensionFor(String contentType) {
        String type = contentType == null ? "" : contentType.trim().toLowerCase(Locale.ROOT);
        String extension = AvatarRules.extensionOfType(type);
        if (extension == null) {
            throw ApiException.invalidBanner("Allowed content types: image/jpeg, image/png, image/webp.",
                    MediaRejection.contentTypeNotAllowed(AvatarRules.allowedTypes()));
        }
        return extension;
    }

    /**
     * @param size requested size in bytes
     */
    public static void requireAllowedSize(long size) {
        if (size < 1 || size > AvatarRules.MAX_BYTES) {
            throw ApiException.invalidBanner("The banner must be between 1 byte and 5 MB.",
                    MediaRejection.sizeOutOfRange(AvatarRules.MAX_BYTES));
        }
    }

    /**
     * @param userId the caller
     * @param key the pending key to check
     * @return whether the key is a pending banner of that user
     */
    public static boolean isPendingKeyFor(Object userId, String key) {
        return key != null && Pattern.matches(PENDING_KEY.formatted(userId), key);
    }

    /**
     * @param pendingKey a validated pending banner key
     * @return a unique final key {@code banners/{userId}/{uuid}.{ext}}
     */
    public static String toFinalKey(String pendingKey) {
        String relative = pendingKey.substring(PENDING_PREFIX.length());
        int slash = relative.indexOf('/');
        String extension = relative.substring(relative.lastIndexOf('.'));
        return FINAL_PREFIX + relative.substring(0, slash + 1) + UUID.randomUUID() + extension;
    }
}
