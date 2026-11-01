package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.config.StorageProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.MediaRejection;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.AvatarUploadResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.CopyObjectRequest;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.GetObjectPresignRequest;
import software.amazon.awssdk.services.s3.presigner.model.PresignedPutObjectRequest;
import software.amazon.awssdk.services.s3.presigner.model.PutObjectPresignRequest;

import java.io.InputStream;
import java.time.Duration;
import java.util.Optional;

/**
 * The object-storage plumbing every profile image shares (avatar and banner):
 * presigned upload and read URLs, the stored-object checks, the promotion out
 * of {@code pending/} and the best-effort delete. What differs per image (key
 * shapes, size rules, the error each failure maps to) stays with the caller,
 * so the validation cannot drift between the two while the rules can.
 */
@Component
@SuppressWarnings("PMD.CommentSize") // One @param line per parameter exceeds the cap.
public class ProfileImageStorage {

    /** How long a read URL stays valid. */
    static final Duration READ_TTL = Duration.ofHours(1);
    /** Bytes read from the start of an upload; AssetSniffer needs 12 for images. */
    private static final int SIGNATURE_BYTES = 12;
    /** Logger; never receives keys, URLs or credentials. */
    private static final Logger LOG = LoggerFactory.getLogger(ProfileImageStorage.class);

    /** Storage settings. */
    private final StorageProperties props;
    /** Client for head, copy and delete (internal endpoint). */
    private final S3Client s3;
    /** Signer for URLs the browser calls (public endpoint). */
    private final S3Presigner presigner;

    /**
     * The failures that surface to the client, as the image kind words them.
     */
    public interface Errors {

        /**
         * @param detail why the object is rejected
         * @param rejection the reason, with the limits that apply
         * @return the error for an object that is not an allowed image
         */
        ApiException invalid(String detail, MediaRejection rejection);

        /** @return the error for an object that is not in the storage */
        ApiException notUploaded();
    }

    /**
     * An upload whose stored metadata passed the type and size check.
     *
     * @param extension the extension the object was stored under
     * @param length its size in bytes
     */
    public record Verified(String extension, long length) { }

    /**
     * A stored image as the public read sees it.
     *
     * @param contentType the type the object was stored with
     * @param length its size in bytes
     * @param body the open stream, or {@code null} for a metadata-only read
     */
    public record Stored(String contentType, long length, InputStream body) { }

    /**
     * @param storageProperties storage settings
     * @param s3Client client for head, copy and delete
     * @param s3Presigner signer for browser-facing URLs
     */
    public ProfileImageStorage(StorageProperties storageProperties, S3Client s3Client,
                               @Qualifier("s3Presigner") S3Presigner s3Presigner) {
        this.props = storageProperties;
        this.s3 = s3Client;
        this.presigner = s3Presigner;
    }

    /** Fails with 503 when the storage has no credentials. */
    void requireConfigured() {
        if (!props.configured()) {
            throw ApiException.storageUnavailable();
        }
    }

    /**
     * Signs a PUT for {@code key}; the type and size are part of the signature.
     *
     * @param key the object key the browser will write
     * @param type the normalized content type
     * @param size the declared size in bytes
     * @return the URL to PUT to, the key and when the URL expires
     */
    AvatarUploadResponse presign(String key, String type, long size) {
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
     * Checks the stored metadata of an upload against the allowed size and
     * type; an object that fails is deleted, as nothing else can stop it.
     *
     * @param pendingKey the validated key under {@code pending/}
     * @param errors how this image kind words a failure
     * @return the extension and size of the object
     */
    Verified verifyUploaded(String pendingKey, Errors errors) {
        return verifyUploaded(pendingKey, AvatarRules.MAX_BYTES, errors);
    }

    /**
     * Same check with the ceiling of the image kind (a logo is smaller than an avatar).
     *
     * @param pendingKey the validated key under {@code pending/}
     * @param maxBytes the largest size this image kind accepts
     * @param errors how this image kind words a failure
     * @return the extension and size of the object
     */
    Verified verifyUploaded(String pendingKey, long maxBytes, Errors errors) {
        HeadObjectResponse head = head(pendingKey, errors);
        String ext = pendingKey.substring(pendingKey.lastIndexOf('.') + 1);
        long length = head.contentLength() == null ? -1 : head.contentLength();
        // Map.of rejects a null lookup: an object stored without a type gets "" instead.
        String type = head.contentType() == null ? "" : head.contentType();
        if (length < 1 || length > maxBytes || !ext.equals(AvatarRules.extensionOfType(type))) {
            deleteQuietly(pendingKey);
            boolean sizeOk = length >= 1 && length <= maxBytes;
            throw errors.invalid("The uploaded object is too large or not an allowed image type.",
                    sizeOk ? MediaRejection.contentTypeNotAllowed(AvatarRules.allowedTypes())
                            : MediaRejection.sizeOutOfRange(maxBytes));
        }
        return new Verified(ext, length);
    }

    /**
     * Copies a validated upload to its final key. The pending object is left for
     * the caller to remove once the bytes check out; a failed copy leaves only
     * the pending object, which the lifecycle rule still expires.
     *
     * @param pendingKey validated object under {@code pending/}
     * @param key final object key
     */
    void promote(String pendingKey, String key) {
        try {
            s3.copyObject(CopyObjectRequest.builder()
                    .sourceBucket(props.bucket()).sourceKey(pendingKey)
                    .destinationBucket(props.bucket()).destinationKey(key)
                    .build());
        } catch (SdkException e) {
            throw unavailable("promote", e);
        }
    }

    /**
     * Checks the magic bytes of the PROMOTED copy (the presigned PUT can still
     * rewrite {@code pending/}, never the final key). Signature only: a valid
     * header followed by garbage still passes.
     *
     * @param pendingKey the object the copy came from
     * @param key the promoted object
     * @param ext the extension the object must really be
     * @param length the stored size in bytes
     * @param errors how this image kind words a failure
     */
    void requireSignature(String pendingKey, String key, String ext, long length, Errors errors) {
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
            throw errors.invalid("The uploaded file is not an allowed image type.",
                    MediaRejection.contentMismatch(AvatarRules.allowedTypes()));
        }
    }

    /**
     * Reads the metadata of a stored object.
     *
     * @param key the object key
     * @return its type and size, or empty when the object does not exist
     */
    Optional<Stored> stat(String key) {
        try {
            HeadObjectResponse head = s3.headObject(
                    HeadObjectRequest.builder().bucket(props.bucket()).key(key).build());
            return Optional.of(new Stored(head.contentType(),
                    head.contentLength() == null ? -1 : head.contentLength(), null));
        } catch (S3Exception e) {
            return missingOrUnavailable("stat", e);
        } catch (SdkException e) {
            throw unavailable("stat", e);
        }
    }

    /**
     * Opens a stored object for streaming; the caller closes the body.
     *
     * @param key the object key
     * @return the object, or empty when it does not exist
     */
    Optional<Stored> open(String key) {
        try {
            ResponseInputStream<GetObjectResponse> object = s3.getObject(
                    GetObjectRequest.builder().bucket(props.bucket()).key(key).build());
            GetObjectResponse meta = object.response();
            return Optional.of(new Stored(meta.contentType(),
                    meta.contentLength() == null ? -1 : meta.contentLength(), object));
        } catch (S3Exception e) {
            return missingOrUnavailable("open", e);
        } catch (SdkException e) {
            throw unavailable("open", e);
        }
    }

    private static Optional<Stored> missingOrUnavailable(String operation, S3Exception e) {
        if (e.statusCode() == HttpStatus.NOT_FOUND.value()) {
            return Optional.empty();
        }
        throw unavailable(operation, e);
    }

    /**
     * Never throws: building a profile must not depend on the storage being up.
     *
     * @param ref the stored object key, or {@code null}
     * @return a one-hour URL, or {@code null} without an image or storage
     */
    public String readUrl(String ref) {
        if (ref == null || !props.configured()) {
            return null;
        }
        try {
            return presigner.presignGetObject(GetObjectPresignRequest.builder()
                    .signatureDuration(READ_TTL)
                    .getObjectRequest(GetObjectRequest.builder().bucket(props.bucket()).key(ref).build())
                    .build()).url().toString();
        } catch (SdkException e) {
            LOG.warn("Could not presign a profile image read URL: {}", e.getClass().getSimpleName());
            return null;
        }
    }

    /**
     * Best-effort removal; a failure is logged and never surfaces.
     *
     * @param key the object to delete
     */
    void deleteQuietly(String key) {
        try {
            s3.deleteObject(DeleteObjectRequest.builder().bucket(props.bucket()).key(key).build());
        } catch (SdkException e) {
            LOG.warn("Could not delete a profile image object: {}", e.getClass().getSimpleName());
        }
    }

    /**
     * Removes a pending object only after its surrounding transaction commits.
     * Without an active synchronization, removes it immediately.
     *
     * @param key pending object to delete
     */
    void deleteAfterCommit(String key) {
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

    // The cause is logged by unavailable() and must not reach the client.
    @SuppressWarnings("PMD.PreserveStackTrace")
    private HeadObjectResponse head(String key, Errors errors) {
        try {
            return s3.headObject(HeadObjectRequest.builder().bucket(props.bucket()).key(key).build());
        } catch (S3Exception e) {
            if (e.statusCode() == HttpStatus.NOT_FOUND.value()) {
                throw errors.notUploaded();
            }
            throw unavailable("head", e);
        } catch (SdkException e) {
            throw unavailable("head", e);
        }
    }

    private static ApiException unavailable(String operation, SdkException e) {
        LOG.warn("Profile image storage failed on {}: {}", operation, e.getClass().getSimpleName());
        return ApiException.storageUnavailable();
    }
}
