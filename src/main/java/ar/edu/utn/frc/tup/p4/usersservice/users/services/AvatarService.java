package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.config.StorageProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.AvatarUploadResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.GetObjectPresignRequest;
import software.amazon.awssdk.services.s3.presigner.model.PresignedPutObjectRequest;
import software.amazon.awssdk.services.s3.presigner.model.PutObjectPresignRequest;

import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Profile photo: the browser uploads straight to the object storage with a
 * presigned PUT, and this service only issues that URL, verifies the result
 * and keeps the object key in {@code users.avatar_ref}.
 */
@Service
public class AvatarService {

    /** Largest avatar accepted, in bytes. */
    static final long MAX_BYTES = 5L * 1024 * 1024;
    /** Upload URL lifetime; it can still overwrite after confirm. */
    static final Duration UPLOAD_TTL = Duration.ofMinutes(1);
    /** How long a read URL stays valid. */
    static final Duration READ_TTL = Duration.ofHours(1);
    /** Allowed content types and the extension each one is stored under. */
    private static final Map<String, String> EXT_BY_TYPE =
            Map.of("image/jpeg", "jpg", "image/png", "png", "image/webp", "webp");
    /** Logger; never receives keys, URLs or credentials. */
    private static final Logger LOG = LoggerFactory.getLogger(AvatarService.class);

    /** Storage settings. */
    private final StorageProperties props;
    /** Client for head and delete (internal endpoint). */
    private final S3Client s3;
    /** Signer for URLs the browser calls (public endpoint). */
    private final S3Presigner presigner;
    /** User persistence. */
    private final UserRepository users;

    /**
     * @param storageProperties storage settings
     * @param s3Client client for head and delete
     * @param s3Presigner signer for browser-facing URLs
     * @param userRepository user persistence
     */
    public AvatarService(StorageProperties storageProperties, S3Client s3Client,
                         S3Presigner s3Presigner, UserRepository userRepository) {
        this.props = storageProperties;
        this.s3 = s3Client;
        this.presigner = s3Presigner;
        this.users = userRepository;
    }

    /**
     * Issues a presigned PUT for a new avatar object.
     *
     * @param userId the caller
     * @param contentType MIME type of the image to upload
     * @param size size of the image in bytes
     * @return the URL to PUT to, the object key and when the URL expires
     */
    public AvatarUploadResponse requestUpload(UUID userId, String contentType, long size) {
        String type = contentType == null ? "" : contentType.trim().toLowerCase(Locale.ROOT);
        String ext = EXT_BY_TYPE.get(type);
        if (ext == null) {
            throw ApiException.invalidAvatar("Allowed content types: image/jpeg, image/png, image/webp.");
        }
        if (size < 1 || size > MAX_BYTES) {
            throw ApiException.invalidAvatar("The avatar must be between 1 byte and 5 MB.");
        }
        requireConfigured();
        // The original file name is never used: the key is ours.
        String key = "avatars/" + userId + "/" + UUID.randomUUID() + "." + ext;
        PutObjectRequest put = PutObjectRequest.builder().bucket(props.bucket()).key(key)
                .contentType(type)
                .contentLength(size).build();
        try {
            PresignedPutObjectRequest signed = presigner.presignPutObject(PutObjectPresignRequest.builder()
                    .signatureDuration(UPLOAD_TTL).putObjectRequest(put).build());
            return new AvatarUploadResponse(signed.url().toString(), key, signed.expiration());
        } catch (SdkException e) {
            throw unavailable("presign upload", e);
        }
    }

    /**
     * Verifies the uploaded object and makes it the caller's avatar. The
     * previous object is removed best effort.
     *
     * @param userId the caller
     * @param key the key returned by {@link #requestUpload}
     */
    // A lost optimistic lock is an expected outcome, not a fault worth a stack trace.
    @SuppressWarnings("PMD.PreserveStackTrace")
    public void confirm(UUID userId, String key) {
        requireConfigured();
        if (key == null || !Pattern.matches("avatars/" + userId + "/[0-9a-f-]{36}\\.(jpg|png|webp)", key)) {
            throw ApiException.accessDenied();
        }
        HeadObjectResponse head = head(key);
        String ext = key.substring(key.lastIndexOf('.') + 1);
        long length = head.contentLength() == null ? -1 : head.contentLength();
        // Map.of rejects a null lookup: an object stored without a type gets "" instead.
        String type = head.contentType() == null ? "" : head.contentType();
        if (length < 1 || length > MAX_BYTES || !ext.equals(EXT_BY_TYPE.get(type))) {
            // Uploaded straight to the storage, so only this check can stop it.
            deleteQuietly(key);
            throw ApiException.invalidAvatar("The uploaded object is too large or not an allowed image type.");
        }
        User user = users.findByIdAndDeletedAtIsNull(userId).orElseThrow(ApiException::accessDenied);
        String previous = user.getAvatarRef();
        user.changeAvatar(key);
        try {
            users.save(user);
        } catch (ObjectOptimisticLockingFailureException e) {
            // A concurrent confirm won (@Version); ours would be orphaned.
            deleteQuietly(key);
            throw ApiException.avatarConflict();
        }
        if (previous != null && !previous.equals(key)) {
            deleteQuietly(previous);
        }
    }

    /**
     * Removes the caller's avatar. Idempotent: no avatar is not an error.
     *
     * @param userId the caller
     */
    public void delete(UUID userId) {
        User user = users.findByIdAndDeletedAtIsNull(userId).orElseThrow(ApiException::accessDenied);
        String previous = user.getAvatarRef();
        if (previous == null) {
            return;
        }
        user.clearAvatar();
        users.save(user);
        deleteQuietly(previous);
    }

    /**
     * Never throws: building a profile must not depend on the storage being up.
     *
     * @param avatarRef the stored object key, or {@code null}
     * @return a one-hour URL, or {@code null} without an avatar or storage
     */
    public String avatarUrl(String avatarRef) {
        if (avatarRef == null || !props.configured()) {
            return null;
        }
        try {
            return presigner.presignGetObject(GetObjectPresignRequest.builder()
                    .signatureDuration(READ_TTL)
                    .getObjectRequest(GetObjectRequest.builder().bucket(props.bucket()).key(avatarRef).build())
                    .build()).url().toString();
        } catch (SdkException e) {
            LOG.warn("Could not presign the avatar read URL: {}", e.getClass().getSimpleName());
            return null;
        }
    }

    // The cause is logged by unavailable() and must not reach the client.
    @SuppressWarnings("PMD.PreserveStackTrace")
    private HeadObjectResponse head(String key) {
        try {
            return s3.headObject(HeadObjectRequest.builder().bucket(props.bucket()).key(key).build());
        } catch (S3Exception e) {
            if (e.statusCode() == HttpStatus.NOT_FOUND.value()) {
                throw ApiException.avatarNotUploaded();
            }
            throw unavailable("head", e);
        } catch (SdkException e) {
            throw unavailable("head", e);
        }
    }

    private void deleteQuietly(String key) {
        try {
            s3.deleteObject(DeleteObjectRequest.builder().bucket(props.bucket()).key(key).build());
        } catch (SdkException e) {
            LOG.warn("Could not delete an avatar object: {}", e.getClass().getSimpleName());
        }
    }

    private void requireConfigured() {
        if (!props.configured()) {
            throw ApiException.storageUnavailable();
        }
    }

    private static ApiException unavailable(String operation, SdkException e) {
        LOG.warn("Avatar storage failed on {}: {}", operation, e.getClass().getSimpleName());
        return ApiException.storageUnavailable();
    }
}
