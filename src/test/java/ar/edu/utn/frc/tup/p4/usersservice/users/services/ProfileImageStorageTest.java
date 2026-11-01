package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.config.StorageProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ErrorTypes;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.MediaRejection;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import software.amazon.awssdk.core.ResponseBytes;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.GetObjectPresignRequest;
import software.amazon.awssdk.services.s3.presigner.model.PresignedGetObjectRequest;
import software.amazon.awssdk.services.s3.presigner.model.PresignedPutObjectRequest;
import software.amazon.awssdk.services.s3.presigner.model.PutObjectPresignRequest;

import java.net.URI;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Failure and transaction semantics of the storage shared by avatar and banner. */
class ProfileImageStorageTest {

    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A};

    private final S3Client s3 = mock(S3Client.class);
    private final S3Presigner presigner = mock(S3Presigner.class);
    private final ProfileImageStorage storage = new ProfileImageStorage(configured(), s3, presigner);
    private final ProfileImageStorage.Errors errors = new ProfileImageStorage.Errors() {
        @Override
        public ApiException invalid(String detail, MediaRejection rejection) {
            return ApiException.invalidBanner(detail, rejection);
        }

        @Override
        public ApiException notUploaded() {
            return ApiException.bannerNotUploaded();
        }
    };

    @AfterEach
    void clearSynchronization() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void presign_returns_the_signed_url_key_and_expiry() throws Exception {
        PresignedPutObjectRequest signed = mock(PresignedPutObjectRequest.class);
        when(signed.url()).thenReturn(URI.create("https://storage/upload").toURL());
        when(presigner.presignPutObject(any(PutObjectPresignRequest.class))).thenReturn(signed);

        var result = storage.presign("pending/banner/u/a.png", "image/png", 123);

        assertThat(result.url()).isEqualTo("https://storage/upload");
        assertThat(result.key()).isEqualTo("pending/banner/u/a.png");
        verify(presigner).presignPutObject(any(PutObjectPresignRequest.class));
    }

    @Test
    void storage_sdk_failures_are_mapped_to_unavailable() {
        when(presigner.presignPutObject(any(PutObjectPresignRequest.class)))
                .thenThrow(SdkClientException.create("down"));
        assertUnavailable(() -> storage.presign("pending/banner/u/a.png", "image/png", 1));

        when(s3.copyObject(any(software.amazon.awssdk.services.s3.model.CopyObjectRequest.class)))
                .thenThrow(SdkClientException.create("down"));
        assertUnavailable(() -> storage.promote("pending", "final"));

        when(s3.headObject(any(HeadObjectRequest.class))).thenThrow(SdkClientException.create("down"));
        assertUnavailable(() -> storage.verifyUploaded("pending.png", errors));
    }

    @Test
    void null_metadata_is_rejected_and_the_pending_object_is_deleted() {
        when(s3.headObject(any(HeadObjectRequest.class))).thenReturn(HeadObjectResponse.builder().build());

        assertThatThrownBy(() -> storage.verifyUploaded("pending/banner/u/a.png", errors))
                .isInstanceOfSatisfying(ApiException.class,
                        error -> assertThat(error.getType()).isEqualTo(ErrorTypes.INVALID_BANNER));
        verify(s3).deleteObject(any(DeleteObjectRequest.class));
    }

    @Test
    void a_transient_signature_read_failure_removes_only_the_promoted_copy() {
        when(s3.getObjectAsBytes(any(GetObjectRequest.class))).thenThrow(SdkClientException.create("down"));

        assertUnavailable(() -> storage.requireSignature("pending.png", "final.png", "png", 8, errors));

        verify(s3).deleteObject(DeleteObjectRequest.builder().bucket("users-avatars").key("final.png").build());
        verify(s3, never()).deleteObject(
                DeleteObjectRequest.builder().bucket("users-avatars").key("pending.png").build());
    }

    @Test
    void a_valid_signature_is_accepted_without_deleting_either_copy() {
        when(s3.getObjectAsBytes(any(GetObjectRequest.class))).thenReturn(
                ResponseBytes.fromByteArray(GetObjectResponse.builder().build(), PNG));

        storage.requireSignature("pending.png", "final.png", "png", PNG.length, errors);

        verify(s3, never()).deleteObject(any(DeleteObjectRequest.class));
    }

    @Test
    void read_url_returns_null_for_absent_unconfigured_or_unavailable_images() {
        assertThat(storage.readUrl(null)).isNull();
        ProfileImageStorage off = new ProfileImageStorage(
                new StorageProperties("http://s", "http://p", "r", "b", "", ""), s3, presigner);
        assertThat(off.readUrl("banners/u/a.png")).isNull();

        when(presigner.presignGetObject(any(GetObjectPresignRequest.class)))
                .thenThrow(SdkClientException.create("down"));
        assertThat(storage.readUrl("banners/u/a.png")).isNull();
    }

    @Test
    void read_url_returns_the_presigned_address_when_storage_is_available() throws Exception {
        PresignedGetObjectRequest signed = mock(PresignedGetObjectRequest.class);
        when(signed.url()).thenReturn(URI.create("https://storage/read").toURL());
        when(presigner.presignGetObject(any(GetObjectPresignRequest.class))).thenReturn(signed);

        assertThat(storage.readUrl("banners/u/a.png")).isEqualTo("https://storage/read");
    }

    @Test
    void best_effort_delete_never_leaks_an_sdk_failure() {
        when(s3.deleteObject(any(DeleteObjectRequest.class))).thenThrow(SdkClientException.create("down"));

        assertThatCode(() -> storage.deleteQuietly("banners/u/a.png")).doesNotThrowAnyException();
    }

    @Test
    void pending_cleanup_is_immediate_without_a_transaction_and_deferred_until_commit_with_one() {
        storage.deleteAfterCommit("pending/immediate.png");
        verify(s3).deleteObject(
                DeleteObjectRequest.builder().bucket("users-avatars").key("pending/immediate.png").build());

        TransactionSynchronizationManager.initSynchronization();
        storage.deleteAfterCommit("pending/deferred.png");
        verify(s3, never()).deleteObject(
                DeleteObjectRequest.builder().bucket("users-avatars").key("pending/deferred.png").build());

        TransactionSynchronizationManager.getSynchronizations()
                .forEach(TransactionSynchronization::afterCommit);
        verify(s3).deleteObject(
                DeleteObjectRequest.builder().bucket("users-avatars").key("pending/deferred.png").build());
    }

    @Test
    void a_smaller_ceiling_rejects_an_object_the_default_ceiling_accepts() {
        when(s3.headObject(any(HeadObjectRequest.class))).thenReturn(HeadObjectResponse.builder()
                .contentLength(3L * 1024 * 1024).contentType("image/png").build());

        assertThat(storage.verifyUploaded("pending/a.png", errors).length()).isEqualTo(3L * 1024 * 1024);
        assertThatThrownBy(() -> storage.verifyUploaded("pending/a.png", 2L * 1024 * 1024, errors))
                .isInstanceOfSatisfying(ApiException.class, error -> {
                    assertThat(error.getType()).isEqualTo(ErrorTypes.INVALID_BANNER);
                    assertThat(error.getParams()).containsEntry("max", 2L * 1024 * 1024);
                });
        verify(s3).deleteObject(DeleteObjectRequest.builder().bucket("users-avatars").key("pending/a.png").build());
    }

    @Test
    void stat_returns_the_stored_type_and_size_without_a_body_and_empty_when_missing() {
        when(s3.headObject(any(HeadObjectRequest.class))).thenReturn(HeadObjectResponse.builder()
                .contentLength(8L).contentType("image/png").build());

        var stored = storage.stat("organizations/o/logo-x.png").orElseThrow();
        assertThat(stored.contentType()).isEqualTo("image/png");
        assertThat(stored.length()).isEqualTo(8);
        assertThat(stored.body()).isNull();

        when(s3.headObject(any(HeadObjectRequest.class))).thenThrow(
                software.amazon.awssdk.services.s3.model.NoSuchKeyException.builder().statusCode(404).build());
        assertThat(storage.stat("organizations/o/logo-x.png")).isEmpty();

        when(s3.headObject(any(HeadObjectRequest.class))).thenThrow(SdkClientException.create("down"));
        assertUnavailable(() -> storage.stat("organizations/o/logo-x.png"));
    }

    @Test
    void open_streams_the_object_and_maps_missing_to_empty_and_failures_to_unavailable() throws Exception {
        var response = new software.amazon.awssdk.core.ResponseInputStream<>(
                GetObjectResponse.builder().contentLength(8L).contentType("image/png").build(),
                new java.io.ByteArrayInputStream(PNG));
        when(s3.getObject(any(GetObjectRequest.class))).thenReturn(response);

        var stored = storage.open("organizations/o/logo-x.png").orElseThrow();
        assertThat(stored.contentType()).isEqualTo("image/png");
        assertThat(stored.body().readAllBytes()).isEqualTo(PNG);

        when(s3.getObject(any(GetObjectRequest.class))).thenThrow(
                software.amazon.awssdk.services.s3.model.NoSuchKeyException.builder().statusCode(404).build());
        assertThat(storage.open("organizations/o/logo-x.png")).isEmpty();

        when(s3.getObject(any(GetObjectRequest.class))).thenThrow(SdkClientException.create("down"));
        assertUnavailable(() -> storage.open("organizations/o/logo-x.png"));
    }

    private static StorageProperties configured() {
        return new StorageProperties("http://garage:3900", "http://public:3900",
                "garage", "users-avatars", "access", "secret");
    }

    private static void assertUnavailable(org.assertj.core.api.ThrowableAssert.ThrowingCallable action) {
        assertThatThrownBy(action).isInstanceOfSatisfying(ApiException.class, error -> {
            assertThat(error.getStatus().value()).isEqualTo(503);
            assertThat(error.getType()).isEqualTo(ErrorTypes.STORAGE_UNAVAILABLE);
        });
    }
}
