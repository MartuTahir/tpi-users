package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.MediaRejection;

import java.time.Duration;
import java.util.Collection;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * The avatar wire rules shared by the authenticated profile and the invitation
 * registration: allowed types, size ceiling, upload TTL and the object-key
 * shapes. One place, so a change in one flow cannot silently disagree with the
 * other.
 */
public final class AvatarRules {

    /** Largest avatar accepted, in bytes. */
    public static final long MAX_BYTES = 5L * 1024 * 1024;

    /** Upload URL lifetime; it can still overwrite after confirm. */
    public static final Duration UPLOAD_TTL = Duration.ofMinutes(1);

    /** Allowed content types and the extension each one is stored under. */
    private static final Map<String, String> EXT_BY_TYPE =
            Map.of("image/jpeg", "jpg", "image/png", "png", "image/webp", "webp");

    /** Prefix of an avatar uploaded against a profile. */
    public static final String PENDING_PROFILE_PREFIX = "pending/";

    /** Prefix of an avatar uploaded against an invitation token. */
    public static final String PENDING_INVITATION_PREFIX = "pending/invitation/";

    /** Object-name tail: a UUID plus an allowed extension. */
    private static final String OBJECT_NAME = "[0-9a-f-]{36}\\.(jpg|png|webp)";

    /** Key of an avatar a profile uploaded: pending/{userId}/{uuid}.{ext}. */
    private static final String PROFILE_KEY = PENDING_PROFILE_PREFIX + "%s/" + OBJECT_NAME;

    /** Key of an avatar an invitation uploaded: pending/invitation/{hash}/{uuid}.{ext}. */
    private static final String INVITATION_KEY = PENDING_INVITATION_PREFIX + "%s/" + OBJECT_NAME;

    private AvatarRules() { }

    /**
     * @param contentType raw content type of the upload
     * @return the stored extension for an allowed image type
     */
    public static String extensionFor(String contentType) {
        String type = contentType == null ? "" : contentType.trim().toLowerCase(Locale.ROOT);
        String extension = EXT_BY_TYPE.get(type);
        if (extension == null) {
            throw ApiException.invalidAvatar("Allowed content types: image/jpeg, image/png, image/webp.",
                    MediaRejection.contentTypeNotAllowed(allowedTypes()));
        }
        return extension;
    }

    /** @return the content types an avatar or banner may have */
    public static Collection<String> allowedTypes() {
        return EXT_BY_TYPE.keySet();
    }

    /**
     * @param contentType raw content type of an uploaded object
     * @return the extension that content type must have been stored under
     */
    public static String extensionOfType(String contentType) {
        String type = contentType == null ? "" : contentType;
        return EXT_BY_TYPE.get(type);
    }

    /**
     * @param size requested or uploaded size in bytes
     */
    public static void requireAllowedSize(long size) {
        if (size < 1 || size > MAX_BYTES) {
            throw ApiException.invalidAvatar("The avatar must be between 1 byte and 5 MB.",
                    MediaRejection.sizeOutOfRange(MAX_BYTES));
        }
    }

    /**
     * @param userId the caller
     * @param key the pending key to check
     * @return whether the key is a pending avatar of that user
     */
    public static boolean isProfileKeyFor(Object userId, String key) {
        return key != null && Pattern.matches(PROFILE_KEY.formatted(userId), key);
    }

    /**
     * @param tokenHash SHA-256 of the invitation token
     * @param key the pending key to check
     * @return whether the key is a pending avatar of that invitation
     */
    public static boolean isInvitationKeyFor(String tokenHash, String key) {
        return key != null
                && Pattern.matches(INVITATION_KEY.formatted(Pattern.quote(tokenHash)), key);
    }

    /**
     * @param pendingKey a validated profile pending key
     * @return the final key {@code avatars/{userId}/{uuid}.{ext}}
     */
    public static String profileKeyToFinal(String pendingKey) {
        return "avatars/" + pendingKey.substring(PENDING_PROFILE_PREFIX.length());
    }

    /**
     * @param pendingKey a validated invitation pending key
     * @param tokenHash SHA-256 of the invitation token
     * @param userId the account the avatar belongs to
     * @return the final key under {@code avatars/{userId}/}
     */
    public static String invitationKeyToFinal(String pendingKey, String tokenHash, Object userId) {
        String pendingPrefix = PENDING_INVITATION_PREFIX + tokenHash + "/";
        return "avatars/" + userId + "/" + pendingKey.substring(pendingPrefix.length());
    }
}
