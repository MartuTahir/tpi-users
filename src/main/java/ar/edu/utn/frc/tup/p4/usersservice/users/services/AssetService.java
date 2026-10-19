package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.config.AssetProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.StorageProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.MediaRejection;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.AssetResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.AssetUploadResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.PresignedPutObjectRequest;
import software.amazon.awssdk.services.s3.presigner.model.PutObjectPresignRequest;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.Semaphore;

/** Content-addressed asset store for microservices. */
@Service
@ConditionalOnProperty(name = "users.assets.enabled", havingValue = "true")
@SuppressWarnings({"PMD.PreserveStackTrace", "PMD.GodClass"})
public class AssetService {

    /** Logger; never receives keys, URLs or credentials. */
    private static final Logger LOG = LoggerFactory.getLogger(AssetService.class);
    /** Suggested wait when every confirm slot is taken. */
    private static final Duration BUSY_RETRY_AFTER = Duration.ofSeconds(2);
    /** Copy buffer size. */
    private static final int BUFFER = 8192;
    /** Operation name used for storage HEAD failures. */
    private static final String HEAD_OPERATION = "head";
    /** Asset settings. */
    private final AssetProperties props;
    /** Shared storage settings. */
    private final StorageProperties storage;
    /** Signer for service-facing upload URLs. */
    private final S3Presigner presigner;
    /** Client for object operations. */
    private final S3Client s3;
    /** Per-instance confirm slots. */
    private final Semaphore slots;

    /**
     * @param assetProperties asset settings
     * @param storageProperties shared storage settings
     * @param s3Client storage client
     * @param assetsPresigner signer for service-facing upload URLs
     */
    public AssetService(AssetProperties assetProperties, StorageProperties storageProperties,
                        S3Client s3Client, @Qualifier("assetsPresigner") S3Presigner assetsPresigner) {
        for (String type : assetProperties.allowedContentTypes()) {
            if (!AssetSniffer.SUPPORTED.contains(type)) {
                throw new IllegalStateException("users.assets.allowed-content-types lists " + type
                        + ", which the content sniffer cannot recognize");
            }
        }
        this.props = assetProperties;
        this.storage = storageProperties;
        this.presigner = assetsPresigner;
        this.s3 = s3Client;
        this.slots = new Semaphore(assetProperties.maxConcurrentConfirms());
    }

    /**
     * Issues a presigned PUT for a new asset under the caller's prefix.
     *
     * @param rawServiceId the calling service id
     * @param contentType MIME type of the asset
     * @param size size of the asset in bytes
     * @return the URL, object key and expiry
     */
    public AssetUploadResponse requestUpload(String rawServiceId, String contentType, long size) {
        String serviceId = AssetKeys.normalizeServiceId(rawServiceId);
        String type = contentType == null ? "" : contentType.trim().toLowerCase(Locale.ROOT);
        if (!props.allowedContentTypes().contains(type)) {
            throw ApiException.invalidAsset("Allowed content types: "
                    + String.join(", ", props.allowedContentTypes()) + ".",
                    MediaRejection.contentTypeNotAllowed(props.allowedContentTypes()));
        }
        if (size <= 0 || size > props.maxSizeBytes()) {
            throw ApiException.invalidAsset("The asset must be between 1 byte and "
                    + props.maxSizeBytes() + " bytes.", MediaRejection.sizeOutOfRange(props.maxSizeBytes()));
        }
        requireConfigured();
        String key = AssetKeys.pendingKey(serviceId, UUID.randomUUID());
        PutObjectRequest put = PutObjectRequest.builder().bucket(props.bucket()).key(key)
                .contentType(type).contentLength(size).build();
        try {
            PresignedPutObjectRequest signed = presigner.presignPutObject(PutObjectPresignRequest.builder()
                    .signatureDuration(props.uploadTtl()).putObjectRequest(put).build());
            return new AssetUploadResponse(signed.url().toString(), key, signed.expiration());
        } catch (SdkException e) {
            throw unavailable("presign upload", e);
        }
    }

    /**
     * Verifies an uploaded object and publishes it under its SHA-256.
     *
     * @param rawServiceId the calling service id
     * @param pendingKey the key returned by the upload request
     * @return the stored hash, size and type
     */
    public AssetResponse confirm(String rawServiceId, String pendingKey) {
        String serviceId = AssetKeys.normalizeServiceId(rawServiceId);
        AssetKeys.requireOwnPendingKey(serviceId, pendingKey);
        requireConfigured();
        if (!slots.tryAcquire()) {
            throw ApiException.assetBusy(BUSY_RETRY_AFTER);
        }
        Path temp = null;
        try {
            HeadObjectResponse head = head(pendingKey);
            String declared = head.contentType() == null ? "" : head.contentType();
            long length = head.contentLength() == null ? -1 : head.contentLength();
            if (length <= 0 || length > props.maxSizeBytes()
                    || !props.allowedContentTypes().contains(declared)) {
                deleteQuietly(pendingKey);
                boolean sizeOk = length > 0 && length <= props.maxSizeBytes();
                throw ApiException.invalidAsset("The uploaded object is empty, too large or not an allowed type.",
                        sizeOk ? MediaRejection.contentTypeNotAllowed(props.allowedContentTypes())
                                : MediaRejection.sizeOutOfRange(props.maxSizeBytes()));
            }
            temp = Files.createTempFile(Path.of(props.tempDir()), "asset-", ".bin");
            String hash = download(pendingKey, temp);
            String sniffed = AssetSniffer.sniff(temp);
            if (sniffed == null || !sniffed.equals(declared)) {
                deleteQuietly(pendingKey);
                throw ApiException.invalidAsset("The uploaded bytes do not match an allowed asset type.",
                        MediaRejection.contentMismatch(props.allowedContentTypes()));
            }
            AssetResponse stored = publish(hash, temp, sniffed);
            deleteQuietly(pendingKey);
            return stored;
        } catch (IOException e) {
            LOG.warn("Asset confirm failed on a local file: {}", e.getClass().getSimpleName());
            throw ApiException.storageUnavailable();
        } finally {
            slots.release();
            deleteTemp(temp);
        }
    }

    /**
     * Opens a stored object for public streaming.
     *
     * @param hash lower-case SHA-256 hash
     * @return object metadata and an open stream
     */
    public AssetObject open(String hash) {
        requireHash(hash);
        try {
            ResponseInputStream<GetObjectResponse> body = s3.getObject(GetObjectRequest.builder()
                    .bucket(props.bucket()).key(AssetKeys.finalKey(hash)).build());
            GetObjectResponse response = body.response();
            Long size = response.contentLength();
            if (size == null || size < 0) {
                closeQuietly(body);
                throw ApiException.storageUnavailable();
            }
            String type = response.contentType() == null ? "application/octet-stream" : response.contentType();
            return new AssetObject(hash, size, type, body);
        } catch (S3Exception e) {
            if (e.statusCode() == HttpStatus.NOT_FOUND.value()) {
                throw ApiException.assetNotFound();
            }
            throw unavailable("open", e);
        } catch (SdkException e) {
            throw unavailable("open", e);
        }
    }

    /**
     * Reads only metadata for a public object.
     *
     * @param hash lower-case SHA-256 hash
     * @return object metadata without a body
     */
    public AssetObject stat(String hash) {
        requireHash(hash);
        HeadObjectResponse response = headFinal(hash);
        Long size = response.contentLength();
        if (size == null || size < 0) {
            throw ApiException.storageUnavailable();
        }
        String type = response.contentType() == null ? "application/octet-stream" : response.contentType();
        return new AssetObject(hash, size, type, null);
    }

    private void requireHash(String hash) {
        if (!AssetKeys.isHash(hash)) {
            throw ApiException.assetNotFound();
        }
        requireConfigured();
    }

    private String download(String key, Path temp) throws IOException {
        MessageDigest digest = sha256();
        long total = 0;
        try (ResponseInputStream<GetObjectResponse> in = s3.getObject(
                GetObjectRequest.builder().bucket(props.bucket()).key(key).build());
             OutputStream out = Files.newOutputStream(temp)) {
            byte[] buffer = new byte[BUFFER];
            int read = in.read(buffer);
            while (read != -1) {
                total += read;
                if (total > props.maxSizeBytes()) {
                    deleteQuietly(key);
                    throw ApiException.invalidAsset("The uploaded object is larger than "
                            + props.maxSizeBytes() + " bytes.", MediaRejection.sizeOutOfRange(props.maxSizeBytes()));
                }
                digest.update(buffer, 0, read);
                out.write(buffer, 0, read);
                read = in.read(buffer);
            }
        } catch (NoSuchKeyException e) {
            throw ApiException.assetNotUploaded();
        } catch (SdkException e) {
            throw unavailable("download", e);
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    private AssetResponse publish(String hash, Path temp, String type) throws IOException {
        String finalKey = AssetKeys.finalKey(hash);
        try {
            if (headIfPresent(finalKey) == null) {
                s3.putObject(PutObjectRequest.builder().bucket(props.bucket()).key(finalKey)
                        .contentType(type).contentLength(Files.size(temp)).build(),
                        RequestBody.fromFile(temp));
            }
            HeadObjectResponse stored = headFinal(hash);
            return new AssetResponse(hash, stored.contentLength(), stored.contentType());
        } catch (S3Exception e) {
            if (isQuotaRefusal(e)) {
                throw ApiException.storageQuotaExceeded();
            }
            throw unavailable("publish", e);
        } catch (SdkException e) {
            throw unavailable("publish", e);
        }
    }

    private static boolean isQuotaRefusal(S3Exception e) {
        return e.statusCode() == HttpStatus.FORBIDDEN.value()
                && e.getMessage() != null && e.getMessage().toLowerCase(Locale.ROOT).contains("quota");
    }

    private HeadObjectResponse headIfPresent(String key) {
        try {
            return s3.headObject(HeadObjectRequest.builder().bucket(props.bucket()).key(key).build());
        } catch (NoSuchKeyException e) {
            return null;
        } catch (S3Exception e) {
            if (e.statusCode() == HttpStatus.NOT_FOUND.value()) {
                return null;
            }
            throw e;
        }
    }

    private HeadObjectResponse head(String key) {
        try {
            return s3.headObject(HeadObjectRequest.builder().bucket(props.bucket()).key(key).build());
        } catch (S3Exception e) {
            if (e.statusCode() == HttpStatus.NOT_FOUND.value()) {
                throw ApiException.assetNotUploaded();
            }
            throw unavailable(HEAD_OPERATION, e);
        } catch (SdkException e) {
            throw unavailable(HEAD_OPERATION, e);
        }
    }

    private HeadObjectResponse headFinal(String hash) {
        try {
            return s3.headObject(HeadObjectRequest.builder().bucket(props.bucket())
                    .key(AssetKeys.finalKey(hash)).build());
        } catch (S3Exception e) {
            if (e.statusCode() == HttpStatus.NOT_FOUND.value()) {
                throw ApiException.assetNotFound();
            }
            throw unavailable(HEAD_OPERATION, e);
        } catch (SdkException e) {
            throw unavailable(HEAD_OPERATION, e);
        }
    }

    private void deleteQuietly(String key) {
        try {
            s3.deleteObject(DeleteObjectRequest.builder().bucket(props.bucket()).key(key).build());
        } catch (SdkException e) {
            LOG.warn("Could not delete a pending asset object: {}", e.getClass().getSimpleName());
        }
    }

    private static void deleteTemp(Path temp) {
        if (temp == null) {
            return;
        }
        try {
            Files.deleteIfExists(temp);
        } catch (IOException e) {
            LOG.warn("Could not delete an asset temp file: {}", e.getClass().getSimpleName());
        }
    }

    private static void closeQuietly(ResponseInputStream<?> body) {
        try {
            body.close();
        } catch (IOException e) {
            LOG.debug("Could not close an asset response stream: {}", e.getClass().getSimpleName());
        }
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is required by the platform", e);
        }
    }

    private void requireConfigured() {
        if (!storage.configured()) {
            throw ApiException.storageUnavailable();
        }
    }

    private static ApiException unavailable(String operation, SdkException e) {
        LOG.warn("Asset storage failed on {}: {}", operation, e.getClass().getSimpleName());
        return ApiException.storageUnavailable();
    }
}
