package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.config.AssetProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Request;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Response;
import software.amazon.awssdk.services.s3.model.S3Object;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Retention, prefix, pagination and failure handling for pending uploads. */
class AssetSweeperTest {

    private static final Instant NOW = Instant.parse("2030-01-02T12:00:00Z");

    @TempDir
    Path tempDir;

    private final S3Client s3 = mock(S3Client.class);

    private AssetSweeper sweeper(Clock clock, int batch) {
        AssetProperties props = new AssetProperties(true, "users-assets", "http://garage:3900", 1024,
                java.util.List.of("image/png"), java.time.Duration.ofMinutes(1), 2, tempDir.toString(),
                java.time.Duration.ofHours(24), true, batch, java.time.Duration.ofSeconds(30));
        return new AssetSweeper(props, AssetTestSupport.storage(), s3, clock);
    }

    private static S3Object object(String key, Instant modified) {
        return S3Object.builder().key(key).lastModified(modified).build();
    }

    @Test
    void deletesOnlyStalePendingObjects() {
        when(s3.listObjectsV2(any(ListObjectsV2Request.class))).thenReturn(ListObjectsV2Response.builder()
                .contents(object("pending/a/old", NOW.minusSeconds(90_000)),
                        object("pending/a/fresh", NOW.minusSeconds(3_600)))
                .isTruncated(false).build());

        assertThat(sweeper(Clock.fixed(NOW, ZoneOffset.UTC), 500).sweepOnce()).isOne();
        verify(s3).deleteObject(argThat((DeleteObjectRequest request) -> request.key().equals("pending/a/old")));
        verify(s3, never()).deleteObject(argThat((DeleteObjectRequest request) ->
                request.key().equals("pending/a/fresh")));
    }

    @Test
    void usesPendingPrefixAndFollowsPages() {
        Instant old = NOW.minusSeconds(100_000);
        when(s3.listObjectsV2(argThat((ListObjectsV2Request request) ->
                request != null && request.continuationToken() == null)))
                .thenReturn(ListObjectsV2Response.builder().contents(object("pending/a/1", old))
                        .isTruncated(true).nextContinuationToken("next").build());
        when(s3.listObjectsV2(argThat((ListObjectsV2Request request) ->
                "next".equals(request.continuationToken()))))
                .thenReturn(ListObjectsV2Response.builder().contents(object("pending/a/2", old))
                        .isTruncated(false).build());

        assertThat(sweeper(Clock.fixed(NOW, ZoneOffset.UTC), 500).sweepOnce()).isEqualTo(2);
        verify(s3, times(2)).listObjectsV2(argThat((ListObjectsV2Request request) ->
                "users-assets".equals(request.bucket()) && "pending/".equals(request.prefix())));
    }

    @Test
    void stopsAtBatchAndContinuesAfterIndividualDeleteFailure() {
        Instant old = NOW.minusSeconds(100_000);
        when(s3.listObjectsV2(any(ListObjectsV2Request.class))).thenReturn(ListObjectsV2Response.builder()
                .contents(object("pending/a/1", old), object("pending/a/2", old), object("pending/a/3", old))
                .isTruncated(false).build());
        doThrow(SdkClientException.create("down")).when(s3).deleteObject(
                argThat((DeleteObjectRequest request) -> request.key().equals("pending/a/1")));

        assertThat(sweeper(Clock.fixed(NOW, ZoneOffset.UTC), 2).sweepOnce()).isEqualTo(2);
        verify(s3).deleteObject(argThat((DeleteObjectRequest request) -> request.key().equals("pending/a/2")));
        verify(s3, times(3)).deleteObject(any(DeleteObjectRequest.class));
    }

    @Test
    void listingFailureIsContainedAndUnconfiguredStorageDoesNothing() {
        when(s3.listObjectsV2(any(ListObjectsV2Request.class))).thenThrow(SdkClientException.create("down"));
        assertThat(sweeper(Clock.fixed(NOW, ZoneOffset.UTC), 500).sweepOnce()).isZero();
        clearInvocations(s3);

        AssetProperties props = new AssetProperties(true, "users-assets", "http://garage:3900", 1024,
                java.util.List.of("image/png"), java.time.Duration.ofMinutes(1), 2, tempDir.toString(),
                java.time.Duration.ofHours(24), true, 500, java.time.Duration.ofSeconds(30));
        new AssetSweeper(props, AssetTestSupport.unconfiguredStorage(), s3,
                Clock.fixed(NOW, ZoneOffset.UTC)).sweep();
        verifyNoInteractions(s3);
    }
}
