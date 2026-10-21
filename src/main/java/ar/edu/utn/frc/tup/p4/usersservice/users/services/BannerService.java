package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.config.StorageProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.MediaRejection;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.AvatarUploadResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

import java.util.Locale;
import java.util.UUID;

/**
 * Profile banner: the same direct-to-storage flow as the avatar, keeping the
 * object key in {@code users.banner_ref}. It differs only in its key prefixes
 * and in the error each failure maps to; the storage operations are
 * {@link ProfileImageStorage}.
 */
@Service
public class BannerService {

    /** How a banner failure is worded for the client. */
    private static final ProfileImageStorage.Errors ERRORS = new ProfileImageStorage.Errors() {
        @Override
        public ApiException invalid(String detail, MediaRejection rejection) {
            return ApiException.invalidBanner(detail, rejection);
        }

        @Override
        public ApiException notUploaded() {
            return ApiException.bannerNotUploaded();
        }
    };

    /** Shared object-storage operations. */
    private final ProfileImageStorage storage;
    /** User persistence. */
    private final UserRepository users;

    /**
     * @param profileImageStorage shared object-storage operations
     * @param userRepository user persistence
     */
    @Autowired
    public BannerService(ProfileImageStorage profileImageStorage, UserRepository userRepository) {
        this.storage = profileImageStorage;
        this.users = userRepository;
    }

    /**
     * @param storageProperties storage settings
     * @param s3Client client for head and delete
     * @param s3Presigner signer for browser-facing URLs
     * @param userRepository user persistence
     */
    public BannerService(StorageProperties storageProperties, S3Client s3Client,
                         @Qualifier("s3Presigner") S3Presigner s3Presigner, UserRepository userRepository) {
        this(new ProfileImageStorage(storageProperties, s3Client, s3Presigner), userRepository);
    }

    /**
     * Issues a presigned PUT for a new banner object.
     *
     * @param userId the caller
     * @param contentType MIME type of the image to upload
     * @param size size of the image in bytes
     * @return the URL to PUT to, the object key and when the URL expires
     */
    public AvatarUploadResponse requestUpload(UUID userId, String contentType, long size) {
        String type = contentType == null ? "" : contentType.trim().toLowerCase(Locale.ROOT);
        String ext = BannerRules.extensionFor(contentType);
        BannerRules.requireAllowedSize(size);
        storage.requireConfigured();
        // Under pending/, never banners/: an unconfirmed upload must not need a cleanup
        // job reasoning about the live banner; the lifecycle rule on pending/ expires it.
        // The original file name is never used: the key is ours.
        String key = BannerRules.PENDING_PREFIX + userId + "/" + UUID.randomUUID() + "." + ext;
        return storage.presign(key, type, size);
    }

    /**
     * Verifies the uploaded object and makes it the caller's banner. The
     * pending upload is promoted to its final key, and the previous banner
     * is removed best effort.
     *
     * @param userId the caller
     * @param pendingKey the key returned by {@link #requestUpload}
     */
    // A lost optimistic lock is an expected outcome, not a fault worth a stack trace.
    @SuppressWarnings("PMD.PreserveStackTrace")
    public void confirm(UUID userId, String pendingKey) {
        storage.requireConfigured();
        if (!BannerRules.isPendingKeyFor(userId, pendingKey)) {
            throw ApiException.accessDenied();
        }
        ProfileImageStorage.Verified stored = storage.verifyUploaded(pendingKey, ERRORS);
        // Look the user up first: a deactivated account must fail while the object is
        // still under pending/, where the lifecycle rule expires it.
        User user = users.findByIdAndDeletedAtIsNull(userId).orElseThrow(ApiException::accessDenied);
        String key = BannerRules.toFinalKey(pendingKey);
        storage.promote(pendingKey, key);
        storage.requireSignature(pendingKey, key, stored.extension(), stored.length(), ERRORS);
        String previous = user.getBannerRef();
        user.changeBanner(key);
        try {
            users.save(user);
        } catch (ObjectOptimisticLockingFailureException e) {
            // Each attempt has its own final key, so this can never delete the
            // object selected by a concurrent winner. Keep pending for retry.
            storage.deleteQuietly(key);
            throw ApiException.bannerConflict();
        }
        // Delete pending only after persistence succeeds: a 409 can then be retried
        // without uploading the image again.
        storage.deleteQuietly(pendingKey);
        if (previous != null && !previous.equals(key)) {
            storage.deleteQuietly(previous);
        }
    }

    /**
     * Removes the caller's banner. Idempotent: no banner is not an error.
     *
     * @param userId the caller
     */
    // A lost optimistic lock is an expected outcome, not a fault worth a stack trace.
    @SuppressWarnings("PMD.PreserveStackTrace")
    public void delete(UUID userId) {
        User user = users.findByIdAndDeletedAtIsNull(userId).orElseThrow(ApiException::accessDenied);
        String previous = user.getBannerRef();
        if (previous == null) {
            return;
        }
        user.clearBanner();
        try {
            users.save(user);
        } catch (ObjectOptimisticLockingFailureException e) {
            throw ApiException.bannerConflict();
        }
        storage.deleteQuietly(previous);
    }
}
