package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.config.AssetProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.StorageProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Request;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Response;
import software.amazon.awssdk.services.s3.model.S3Object;

import java.time.Clock;
import java.time.Instant;

/** Removes abandoned uploads from the asset bucket's pending prefix. */
@Component
@ConditionalOnExpression("'${users.assets.enabled:false}' == 'true' "
        + "and '${users.assets.sweep-enabled:true}' == 'true'")
public class AssetSweeper {

    /** Logger that never receives object keys. */
    private static final Logger LOG = LoggerFactory.getLogger(AssetSweeper.class);

    /** Asset settings. */
    private final AssetProperties props;
    /** Shared storage settings. */
    private final StorageProperties storage;
    /** Internal S3 client. */
    private final S3Client s3;
    /** Application clock. */
    private final Clock clock;

    /**
     * @param assetProperties asset settings
     * @param storageProperties shared storage settings
     * @param s3Client storage client
     * @param utcClock application clock
     */
    public AssetSweeper(AssetProperties assetProperties, StorageProperties storageProperties,
                        S3Client s3Client, Clock utcClock) {
        this.props = assetProperties;
        this.storage = storageProperties;
        this.s3 = s3Client;
        this.clock = utcClock;
    }

    /** Runs one bounded sweep cycle without allowing scheduler failure to escape. */
    @Scheduled(fixedDelayString = "${users.assets.sweep-interval:PT10M}")
    public void sweep() {
        if (!storage.configured()) {
            return;
        }
        try {
            int deleted = sweepOnce();
            if (deleted > 0) {
                LOG.info("ASSET_PENDING_SWEPT deleted={}", deleted);
            }
        } catch (RuntimeException exception) {
            LOG.warn("ASSET_SWEEP_FAILED {}", exception.getClass().getSimpleName());
        }
    }

    /**
     * Lists and removes stale pending objects, bounded by batch and duration.
     *
     * @return number of successfully deleted objects
     */
    public int sweepOnce() {
        Instant cutoff = clock.instant().minus(props.pendingRetention());
        Instant deadline = clock.instant().plus(props.sweepMaxDuration());
        int deleted = 0;
        String token = null;
        boolean more = true;
        try {
            while (more) {
                ListObjectsV2Response page = s3.listObjectsV2(ListObjectsV2Request.builder()
                        .bucket(props.bucket()).prefix(AssetKeys.PENDING_PREFIX)
                        .continuationToken(token).build());
                for (S3Object object : page.contents()) {
                    if (deleted >= props.sweepBatch() || !clock.instant().isBefore(deadline)) {
                        return deleted;
                    }
                    if (object.lastModified().isBefore(cutoff) && deleteQuietly(object.key())) {
                        deleted++;
                    }
                }
                more = Boolean.TRUE.equals(page.isTruncated());
                token = page.nextContinuationToken();
            }
        } catch (SdkException exception) {
            LOG.warn("ASSET_SWEEP_LIST_FAILED {}", exception.getClass().getSimpleName());
        }
        return deleted;
    }

    private boolean deleteQuietly(String key) {
        try {
            s3.deleteObject(DeleteObjectRequest.builder().bucket(props.bucket()).key(key).build());
            return true;
        } catch (SdkException exception) {
            LOG.warn("ASSET_SWEEP_DELETE_FAILED {}", exception.getClass().getSimpleName());
            return false;
        }
    }
}
