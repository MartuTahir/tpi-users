package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.config.AssetProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.core.exception.SdkClientException;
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
import software.amazon.awssdk.services.s3.presigner.model.PutObjectPresignRequest;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * What {@code AssetService} does when storage misbehaves or the upload is not what it said it
 * was: every refusal maps to its own answer, the pending object is cleaned up, and a failure
 * of the cleanup itself never hides the real answer.
 */
class AssetServiceFailureModesTest {

    private static final long MAX = 1024;
    private static final String KEY = "pending/roadmap-service/123e4567-e89b-12d3-a456-426614174000";
    private static final String HASH = "a".repeat(64);

    @TempDir
    Path tempDir;

    private final S3Client s3 = mock(S3Client.class);
    private final S3Presigner presigner = mock(S3Presigner.class);

    private AssetService service() {
        return new AssetService(AssetTestSupport.props(tempDir, MAX, 2), AssetTestSupport.storage(), s3, presigner);
    }

    private static void assertCode(Runnable action, ApiException expected) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(ApiException.class,
                e -> assertThat(e.getCode()).isEqualTo(expected.getCode()));
    }

    private static S3Exception s3(int status, String message) {
        return (S3Exception) S3Exception.builder().statusCode(status).message(message).build();
    }

    private void pendingObject(long length, String type) {
        when(s3.headObject(any(HeadObjectRequest.class))).thenReturn(
                HeadObjectResponse.builder().contentLength(length).contentType(type).build());
    }

    private void pendingAndAbsentFinal(long length) {
        when(s3.headObject(any(HeadObjectRequest.class))).thenAnswer(call -> {
            HeadObjectRequest request = call.getArgument(0);
            if (request.key().startsWith("pending/")) {
                return HeadObjectResponse.builder().contentLength(length).contentType("image/png").build();
            }
            throw NoSuchKeyException.builder().statusCode(404).build();
        });
    }

    private void downloadOf(byte[] bytes) {
        when(s3.getObject(any(GetObjectRequest.class))).thenReturn(new ResponseInputStream<>(
                GetObjectResponse.builder().build(), new ByteArrayInputStream(bytes)));
    }

    // ---- construction and presigning ----

    @Test
    void aContentTypeTheSnifferCannotRecognizeStopsTheStartUp() {
        AssetProperties props = new AssetProperties(true, "users-assets", "http://garage:3900", MAX,
                List.of("image/png", "text/plain"), Duration.ofMinutes(1), 2, tempDir.toString(),
                Duration.ofHours(24), true, 500, Duration.ofSeconds(30));

        assertThatThrownBy(() -> new AssetService(props, AssetTestSupport.storage(), s3, presigner))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("text/plain");
    }

    @Test
    void aFailureToSignTheUploadIsStorageUnavailable() {
        when(presigner.presignPutObject(any(PutObjectPresignRequest.class)))
                .thenThrow(SdkClientException.create("no route"));

        assertCode(() -> service().requestUpload("roadmap-service", "image/png", 10),
                ApiException.storageUnavailable());
    }

    @Test
    void aNullContentTypeIsNotAllowed() {
        assertThatThrownBy(() -> service().requestUpload("roadmap-service", null, 10))
                .isInstanceOf(ApiException.class);
    }

    // ---- confirming ----

    @Test
    void whenEveryConfirmSlotIsTakenTheAnswerIsBusy() throws Exception {
        AssetService one = new AssetService(AssetTestSupport.props(tempDir, MAX, 1),
                AssetTestSupport.storage(), s3, presigner);
        CountDownLatch inside = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        when(s3.headObject(any(HeadObjectRequest.class))).thenAnswer(call -> {
            inside.countDown();
            release.await(10, TimeUnit.SECONDS);
            throw s3(404, "missing");
        });
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<?> holder = pool.submit(() -> {
                try {
                    one.confirm("roadmap-service", KEY);
                } catch (ApiException ignored) {
                    // the held request ends as not-uploaded; only the slot matters here
                }
            });
            assertThat(inside.await(10, TimeUnit.SECONDS)).isTrue();

            assertCode(() -> one.confirm("roadmap-service", KEY), ApiException.assetBusy(Duration.ofSeconds(1)));

            release.countDown();
            holder.get(10, TimeUnit.SECONDS);
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }

    @Test
    void anObjectThatWasNeverUploadedIsNotUploaded() {
        when(s3.headObject(any(HeadObjectRequest.class))).thenThrow(s3(404, "missing"));

        assertCode(() -> service().confirm("roadmap-service", KEY), ApiException.assetNotUploaded());
    }

    @Test
    void anotherStorageFailureWhileCheckingTheObjectIsUnavailable() {
        when(s3.headObject(any(HeadObjectRequest.class))).thenThrow(s3(500, "boom"));
        assertCode(() -> service().confirm("roadmap-service", KEY), ApiException.storageUnavailable());

        when(s3.headObject(any(HeadObjectRequest.class))).thenThrow(SdkClientException.create("no route"));
        assertCode(() -> service().confirm("roadmap-service", KEY), ApiException.storageUnavailable());
    }

    @Test
    void anEmptyOversizedOrMistypedObjectIsRefusedAndDeletedFromPending() {
        for (Object[] case_ : new Object[][] {{0L, "image/png"}, {MAX + 1, "image/png"}, {10L, "text/html"},
                {10L, null}}) {
            pendingObject((Long) case_[0], (String) case_[1]);

            assertThatThrownBy(() -> service().confirm("roadmap-service", KEY)).isInstanceOf(ApiException.class);
        }

        verify(s3, org.mockito.Mockito.times(4)).deleteObject(any(DeleteObjectRequest.class));
        verify(s3, never()).getObject(any(GetObjectRequest.class));
    }

    @Test
    void anObjectWithoutALengthIsRefusedAsEmpty() {
        when(s3.headObject(any(HeadObjectRequest.class)))
                .thenReturn(HeadObjectResponse.builder().contentType("image/png").build());

        assertThatThrownBy(() -> service().confirm("roadmap-service", KEY)).isInstanceOf(ApiException.class);

        verify(s3).deleteObject(any(DeleteObjectRequest.class));
    }

    @Test
    void aRefusalIsStillTheAnswerWhenDeletingThePendingObjectFails() {
        pendingObject(0L, "image/png");
        doThrow(SdkClientException.create("no route")).when(s3).deleteObject(any(DeleteObjectRequest.class));

        assertThatThrownBy(() -> service().confirm("roadmap-service", KEY)).isInstanceOf(ApiException.class)
                .isNotInstanceOf(SdkClientException.class);
    }

    @Test
    void bytesThatGrowPastTheLimitWhileDownloadingAreRefusedAndDeleted() {
        pendingObject(100L, "image/png");
        downloadOf(new byte[(int) MAX + 100]);

        assertThatThrownBy(() -> service().confirm("roadmap-service", KEY)).isInstanceOf(ApiException.class);

        verify(s3).deleteObject(any(DeleteObjectRequest.class));
        verify(s3, never()).putObject(any(PutObjectRequest.class), any(software.amazon.awssdk.core.sync.RequestBody.class));
    }

    @Test
    void anObjectThatVanishesBeforeTheDownloadIsNotUploaded() {
        pendingObject(100L, "image/png");
        when(s3.getObject(any(GetObjectRequest.class))).thenThrow(NoSuchKeyException.builder().build());

        assertCode(() -> service().confirm("roadmap-service", KEY), ApiException.assetNotUploaded());
    }

    @Test
    void aStorageFailureWhileDownloadingIsUnavailable() {
        pendingObject(100L, "image/png");
        when(s3.getObject(any(GetObjectRequest.class))).thenThrow(SdkClientException.create("reset"));

        assertCode(() -> service().confirm("roadmap-service", KEY), ApiException.storageUnavailable());
    }

    @Test
    void aTempDirectoryThatCannotBeUsedIsStorageUnavailable() {
        pendingObject(100L, "image/png");
        AssetService broken = new AssetService(AssetTestSupport.props(tempDir.resolve("missing/dir"), MAX, 2),
                AssetTestSupport.storage(), s3, presigner);

        assertCode(() -> broken.confirm("roadmap-service", KEY), ApiException.storageUnavailable());
    }

    @Test
    void aFailureWhilePublishingIsUnavailableUnlessItIsAQuotaRefusal() {
        byte[] png = new byte[64];
        System.arraycopy(new byte[] {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A}, 0, png, 0, 8);
        pendingAndAbsentFinal(png.length);
        downloadOf(png);
        when(s3.putObject(any(PutObjectRequest.class), any(software.amazon.awssdk.core.sync.RequestBody.class)))
                .thenThrow(s3(500, "boom"));
        assertCode(() -> service().confirm("roadmap-service", KEY), ApiException.storageUnavailable());

        downloadOf(png);
        when(s3.putObject(any(PutObjectRequest.class), any(software.amazon.awssdk.core.sync.RequestBody.class)))
                .thenThrow(SdkClientException.create("reset"));
        assertCode(() -> service().confirm("roadmap-service", KEY), ApiException.storageUnavailable());
    }

    // ---- reading ----

    @Test
    void openingMapsEveryStorageFailure() {
        when(s3.getObject(any(GetObjectRequest.class))).thenThrow(s3(404, "missing"));
        assertCode(() -> service().open(HASH), ApiException.assetNotFound());

        when(s3.getObject(any(GetObjectRequest.class))).thenThrow(s3(500, "boom"));
        assertCode(() -> service().open(HASH), ApiException.storageUnavailable());

        when(s3.getObject(any(GetObjectRequest.class))).thenThrow(SdkClientException.create("reset"));
        assertCode(() -> service().open(HASH), ApiException.storageUnavailable());
    }

    @Test
    void anObjectWithoutATypeIsServedAsOpaqueBytes() throws Exception {
        when(s3.getObject(any(GetObjectRequest.class))).thenReturn(new ResponseInputStream<>(
                GetObjectResponse.builder().contentLength(3L).build(), new ByteArrayInputStream(new byte[3])));

        var object = service().open(HASH);

        assertThat(object.contentType()).isEqualTo("application/octet-stream");
        assertThat(object.size()).isEqualTo(3L);
        object.body().close();
    }

    @Test
    void anObjectWithANegativeLengthIsUnavailableAndItsStreamIsClosed() {
        AtomicBoolean closed = new AtomicBoolean();
        ByteArrayInputStream stream = new ByteArrayInputStream(new byte[0]) {
            @Override
            public void close() throws IOException {
                closed.set(true);
                super.close();
            }
        };
        when(s3.getObject(any(GetObjectRequest.class))).thenReturn(new ResponseInputStream<>(
                GetObjectResponse.builder().contentLength(-1L).build(), stream));

        assertCode(() -> service().open(HASH), ApiException.storageUnavailable());

        assertThat(closed).isTrue();
    }

    @Test
    void statMapsMissingAndFailingObjectsAndDefaultsTheType() {
        when(s3.headObject(any(HeadObjectRequest.class))).thenThrow(s3(404, "missing"));
        assertCode(() -> service().stat(HASH), ApiException.assetNotFound());

        when(s3.headObject(any(HeadObjectRequest.class))).thenThrow(s3(500, "boom"));
        assertCode(() -> service().stat(HASH), ApiException.storageUnavailable());

        when(s3.headObject(any(HeadObjectRequest.class))).thenThrow(SdkClientException.create("reset"));
        assertCode(() -> service().stat(HASH), ApiException.storageUnavailable());

        when(s3.headObject(any(HeadObjectRequest.class))).thenReturn(HeadObjectResponse.builder().contentLength(5L).build());
        assertThat(service().stat(HASH).contentType()).isEqualTo("application/octet-stream");
    }

    @Test
    void aHashThatIsNotAHashIsNotFoundWithoutTouchingStorage() {
        assertCode(() -> service().open("nope"), ApiException.assetNotFound());
        assertCode(() -> service().stat("nope"), ApiException.assetNotFound());

        verify(s3, never()).getObject(any(GetObjectRequest.class));
        verify(s3, never()).headObject(any(HeadObjectRequest.class));
    }
}
