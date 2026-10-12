package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.config.StorageProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.tx.OnRollback;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.AvatarUploadResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.CopyObjectRequest;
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
import java.util.UUID;

/**
 * Profile photo: the browser uploads straight to the object storage with a
 * presigned PUT, and this service only issues that URL, verifies the result
 * and keeps the object key in {@code users.avatar_ref}. Invitation uploads are
 * the same flow tied to an invitation token instead of a user id.
 */
@Service
@SuppressWarnings({"PMD.GodClass", "PMD.CommentSize"}) // Storage + profile + invitation share the S3 adapter.
public class AvatarService {

    /** How long a read URL stays valid. */
    static final Duration READ_TTL = Duration.ofHours(1);
    /** Bytes read from the start of an upload; AssetSniffer needs 12 for images. */
    private static final int SIGNATURE_BYTES = 12;
    /** PMD rule identifier shared by the optimistic-lock suppressions. */
    private static final String PRESERVE_STACK_TRACE_WARNING = "PMD.PreserveStackTrace";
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
                         @Qualifier("s3Presigner") S3Presigner s3Presigner, UserRepository userRepository) {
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
        String ext = AvatarRules.extensionFor(contentType);
        AvatarRules.requireAllowedSize(size);
        requireConfigured();
        // Uploads land under pending/, never avatars/: one never confirmed (or that fails
        // validation) must not need a cleanup job reasoning about the live avatar. The
        // users-avatars bucket has a Garage lifecycle rule expiring pending/ after 1 day.
        // The original file name is never used: the key is ours.
        String key = AvatarRules.PENDING_PROFILE_PREFIX + userId + "/" + UUID.randomUUID() + "." + ext;
        return presign(key, type, size);
    }

    /**
     * Issues a presigned PUT for an avatar uploaded BEFORE the account exists,
     * tied to the invitation token that is being redeemed. The key lives under
     * {@code pending/invitation/{hash}/} and only that token can promote it.
     *
     * @param tokenHash SHA-256 of the invitation token
     * @param contentType MIME type of the image to upload
     * @param size size of the image in bytes
     * @return the URL to PUT to, the object key and when the URL expires
     */
    @SuppressWarnings("PMD.CommentSize") // One @param line per parameter exceeds the cap.
    public AvatarUploadResponse requestInvitationUpload(String tokenHash, String contentType, long size) {
        String type = contentType == null ? "" : contentType.trim().toLowerCase(Locale.ROOT);
        String ext = AvatarRules.extensionFor(contentType);
        AvatarRules.requireAllowedSize(size);
        requireConfigured();
        String key = AvatarRules.PENDING_INVITATION_PREFIX + tokenHash + "/"
                + UUID.randomUUID() + "." + ext;
        return presign(key, type, size);
    }

    private AvatarUploadResponse presign(String key, String type, long size) {
        PutObjectRequest put = PutObjectRequest.builder().bucket(props.bucket()).key(key)
                .contentType(type)
                .contentLength(size).build();
        try {
            PresignedPutObjectRequest signed = presigner.presignPutObject(PutObjectPresignRequest.builder()
                    .signatureDuration(AvatarRules.UPLOAD_TTL).putObjectRequest(put).build());
            return new AvatarUploadResponse(signed.url().toString(), key, signed.expiration());
        } catch (SdkException e) {
            throw unavailable("presign upload", e);
        }
    }

    /**
     * Verifies the uploaded object and makes it the caller's avatar. The
     * pending upload is promoted to its final key, and the previous avatar
     * is removed best effort.
     *
     * @param userId the caller
     * @param pendingKey the key returned by {@link #requestUpload}
     */
    // A lost optimistic lock is an expected outcome, not a fault worth a stack trace.
    @SuppressWarnings(PRESERVE_STACK_TRACE_WARNING)
    public void confirm(UUID userId, String pendingKey) {
        requireConfigured();
        if (!AvatarRules.isProfileKeyFor(userId, pendingKey)) {
            throw ApiException.accessDenied();
        }
        HeadObjectResponse head = head(pendingKey);
        String ext = pendingKey.substring(pendingKey.lastIndexOf('.') + 1);
        long length = head.contentLength() == null ? -1 : head.contentLength();
        // Map.of rejects a null lookup: an object stored without a type gets "" instead.
        String type = head.contentType() == null ? "" : head.contentType();
        if (length < 1 || length > AvatarRules.MAX_BYTES || !ext.equals(AvatarRules.extensionOfType(type))) {
            // Uploaded straight to the storage, so only this check can stop it.
            deleteQuietly(pendingKey);
            throw ApiException.invalidAvatar("The uploaded object is too large or not an allowed image type.");
        }
        // Look the user up first: a deactivated account must fail while the object is
        // still under pending/, where the lifecycle rule expires it.
        User user = users.findByIdAndDeletedAtIsNull(userId).orElseThrow(ApiException::accessDenied);
        // Promote out of pending/ before saving the row: once this returns, the live
        // avatar (if the save below wins the race) is past the lifecycle rule's reach.
        String key = AvatarRules.profileKeyToFinal(pendingKey);
        promote(pendingKey, key);
        requireSignature(pendingKey, key, ext, length);
        // Only now: until the bytes check out, pending/ is what a retried confirm needs.
        deleteQuietly(pendingKey);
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
     * Verifies an invitation upload and returns its final key. The caller
     * saves it on the account row inside the registration transaction; a
     * rollback deletes the promoted object, so a failed registration never
     * leaves a stray live avatar.
     *
     * @param tokenHash SHA-256 of the invitation token the upload belongs to
     * @param pendingKey the key returned by {@link #requestInvitationUpload}
     * @param userId the account the avatar will belong to
     * @return the final object key under {@code avatars/{userId}/}
     */
    // A lost optimistic lock is an expected outcome, not a fault worth a stack trace.
    @SuppressWarnings({PRESERVE_STACK_TRACE_WARNING, "PMD.CommentSize"})
    public String promoteInvitation(String tokenHash, String pendingKey, UUID userId) {
        requireConfigured();
        if (!AvatarRules.isInvitationKeyFor(tokenHash, pendingKey)) {
            // A key of another invitation must never be promoted: the token
            // proves the mailbox, not ownership of somebody else's upload.
            throw ApiException.accessDenied();
        }
        HeadObjectResponse head = head(pendingKey);
        String ext = pendingKey.substring(pendingKey.lastIndexOf('.') + 1);
        long length = head.contentLength() == null ? -1 : head.contentLength();
        String type = head.contentType() == null ? "" : head.contentType();
        if (length < 1 || length > AvatarRules.MAX_BYTES || !ext.equals(AvatarRules.extensionOfType(type))) {
            deleteQuietly(pendingKey);
            throw ApiException.invalidAvatar("The uploaded object is too large or not an allowed image type.");
        }
        String key = AvatarRules.invitationKeyToFinal(pendingKey, tokenHash, userId);
        promote(pendingKey, key);
        requireSignature(pendingKey, key, ext, length);
        // Keep pending/ until the registration commits, so a rollback can retry.
        deleteAfterCommit(pendingKey);
        // Bound to the registration transaction: on rollback the promoted
        // object is removed, so nothing outlives the account that never was.
        OnRollback.run(() -> deleteQuietly(key));
        return key;
    }

    /**
     * Copies a validated upload to its final key. The pending object is left for
     * the caller to remove once the bytes check out; a failed copy leaves only
     * the pending object, which the lifecycle rule still expires.
     *
     * @param pendingKey validated object under {@code pending/}
     * @param key final object key under {@code avatars/}
     */
    private void promote(String pendingKey, String key) {
        try {
            s3.copyObject(CopyObjectRequest.builder()
                    .sourceBucket(props.bucket()).sourceKey(pendingKey)
                    .destinationBucket(props.bucket()).destinationKey(key)
                    .build());
        } catch (SdkException e) {
            throw unavailable("promote", e);
        }
    }

    // Checks the bytes, not the client-declared type and length. It reads the PROMOTED
    // copy: the presigned PUT can still rewrite pending/ for a minute, never avatars/.
    // Signature only: a valid header followed by garbage still passes.
    private void requireSignature(String pendingKey, String key, String ext, long length) {
        byte[] first;
        try {
            first = s3.getObjectAsBytes(GetObjectRequest.builder().bucket(props.bucket()).key(key)
                    .range("bytes=0-" + (SIGNATURE_BYTES - 1)).build()).asByteArray();
        } catch (SdkException e) {
            // Transient: keep pending/ so the user can retry confirm without re-uploading.
            deleteQuietly(key);
            throw unavailable("read", e);
        }
        String sniffed = AssetSniffer.sniff(first, length);
        // Map.of rejects a null lookup, so an unrecognized file is caught before it.
        if (sniffed == null || !ext.equals(AvatarRules.extensionOfType(sniffed))) {
            deleteQuietly(key);
            deleteQuietly(pendingKey);
            throw ApiException.invalidAvatar("The uploaded file is not an allowed image type.");
        }
    }

    /**
     * Removes the caller's avatar. Idempotent: no avatar is not an error.
     *
     * @param userId the caller
     */
    // A lost optimistic lock is an expected outcome, not a fault worth a stack trace.
    @SuppressWarnings("PMD.PreserveStackTrace")
    public void delete(UUID userId) {
        User user = users.findByIdAndDeletedAtIsNull(userId).orElseThrow(ApiException::accessDenied);
        String previous = user.getAvatarRef();
        if (previous == null) {
            return;
        }
        user.clearAvatar();
        try {
            users.save(user);
        } catch (ObjectOptimisticLockingFailureException e) {
            throw ApiException.avatarConflict();
        }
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

    private void deleteAfterCommit(String key) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            deleteQuietly(key);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                deleteQuietly(key);
            }
        });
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
