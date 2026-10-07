package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ErrorTypes;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.AssetResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.AssetUploadResponse;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.core.exception.SdkClientException;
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

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Business rules for presigning, confirming and reading content-addressed assets. */
class AssetServiceTest {

    private static final long MAX = 1024;
    private static final String KEY = "pending/roadmap-service/123e4567-e89b-12d3-a456-426614174000";
    private static final String HASH = "a".repeat(64);

    @TempDir
    Path tempDir;

    private final S3Client s3 = mock(S3Client.class);
    private final S3Presigner presigner = mock(S3Presigner.class);

    private AssetService service() {
        return new AssetService(AssetTestSupport.props(tempDir, MAX, 2),
                AssetTestSupport.storage(), s3, presigner);
    }

    private static byte[] png(int size) {
        byte[] bytes = new byte[size];
        byte[] signature = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A};
        System.arraycopy(signature, 0, bytes, 0, signature.length);
        return bytes;
    }

    private static String sha256(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    @Test
    void requestUploadSignsAWriteInTheNormalizedServicePrefix() throws Exception {
        PresignedPutObjectRequest signed = mock(PresignedPutObjectRequest.class);
        when(signed.url()).thenReturn(java.net.URI.create("http://garage:3900/upload").toURL());
        when(signed.expiration()).thenReturn(Instant.parse("2030-01-01T00:00:00Z"));
        when(presigner.presignPutObject(any(PutObjectPresignRequest.class))).thenReturn(signed);

        AssetUploadResponse response = service().requestUpload("Roadmap-Service", "image/png", 100);

        assertThat(response.key()).startsWith("pending/roadmap-service/");
        assertThat(response.url()).isEqualTo("http://garage:3900/upload");
        ArgumentCaptor<PutObjectPresignRequest> request = ArgumentCaptor.forClass(PutObjectPresignRequest.class);
        verify(presigner).presignPutObject(request.capture());
        assertThat(request.getValue().putObjectRequest().contentType()).isEqualTo("image/png");
        assertThat(request.getValue().putObjectRequest().contentLength()).isEqualTo(100L);
    }

    @Test
    void requestUploadRejectsInvalidTypeSizeServiceAndStorage() {
        assertThatThrownBy(() -> service().requestUpload("roadmap-service", "text/html", 10))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getType()).isEqualTo(ErrorTypes.INVALID_ASSET));
        assertThatThrownBy(() -> service().requestUpload("roadmap-service", "image/png", MAX + 1))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getType()).isEqualTo(ErrorTypes.INVALID_ASSET));
        assertThatThrownBy(() -> service().requestUpload("../unsafe", "image/png", 10))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getType()).isEqualTo(ErrorTypes.ACCESS_DENIED));
        AssetService unavailable = new AssetService(AssetTestSupport.props(tempDir, MAX, 2),
                AssetTestSupport.unconfiguredStorage(), s3, presigner);
        assertThatThrownBy(() -> unavailable.requestUpload("roadmap-service", "image/png", 10))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getType()).isEqualTo(ErrorTypes.STORAGE_UNAVAILABLE));
        verifyNoInteractions(presigner);
    }

    @Test
    void confirmHashesCapturedBytesPublishesThemAndCleansPendingAndTemp() throws Exception {
        byte[] bytes = png(200);
        AtomicReference<byte[]> published = new AtomicReference<>();
        when(s3.headObject(any(HeadObjectRequest.class))).thenAnswer(invocation -> {
            HeadObjectRequest request = invocation.getArgument(0);
            if (request.key().startsWith("pending/")) {
                return HeadObjectResponse.builder().contentLength((long) bytes.length)
                        .contentType("image/png").build();
            }
            if (published.get() != null) {
                return HeadObjectResponse.builder().contentLength((long) bytes.length)
                        .contentType("image/png").build();
            }
            throw NoSuchKeyException.builder().statusCode(404).build();
        });
        when(s3.getObject(any(GetObjectRequest.class))).thenReturn(new ResponseInputStream<>(
                GetObjectResponse.builder().build(), new ByteArrayInputStream(bytes)));
        doAnswer(invocation -> {
            RequestBody body = invocation.getArgument(1);
            try (var stream = body.contentStreamProvider().newStream()) {
                published.set(stream.readAllBytes());
            }
            return null;
        }).when(s3).putObject(any(PutObjectRequest.class), any(RequestBody.class));

        AssetResponse response = service().confirm("Roadmap-Service", KEY);

        assertThat(response.hash()).isEqualTo(sha256(bytes));
        assertThat(response.size()).isEqualTo(bytes.length);
        assertThat(response.contentType()).isEqualTo("image/png");
        assertThat(published.get()).isEqualTo(bytes);
        verify(s3).putObject(argThat((PutObjectRequest request) -> request.key().equals("assets/" + response.hash())),
                any(RequestBody.class));
        verify(s3).deleteObject(argThat((DeleteObjectRequest request) -> request.key().equals(KEY)));
        assertThat(tempDir).isEmptyDirectory();
    }

    @Test
    void confirmDeduplicatesExistingFinalObject() throws Exception {
        byte[] bytes = png(100);
        when(s3.headObject(any(HeadObjectRequest.class))).thenReturn(
                HeadObjectResponse.builder().contentLength((long) bytes.length).contentType("image/png").build());
        when(s3.getObject(any(GetObjectRequest.class))).thenReturn(new ResponseInputStream<>(
                GetObjectResponse.builder().build(), new ByteArrayInputStream(bytes)));

        AssetResponse response = service().confirm("roadmap-service", KEY);

        assertThat(response.hash()).isEqualTo(sha256(bytes));
        verify(s3, never()).putObject(any(PutObjectRequest.class), any(RequestBody.class));
        verify(s3).deleteObject(argThat((DeleteObjectRequest request) -> request.key().equals(KEY)));
    }

    @Test
    void confirmRejectsWrongBytesMissingObjectAndWrongOwner() {
        when(s3.headObject(any(HeadObjectRequest.class))).thenThrow(
                NoSuchKeyException.builder().statusCode(404).build());
        assertThatThrownBy(() -> service().confirm("roadmap-service", KEY))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getType()).isEqualTo(ErrorTypes.ASSET_NOT_UPLOADED));
        assertThatThrownBy(() -> service().confirm("other-service", KEY))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getType()).isEqualTo(ErrorTypes.ACCESS_DENIED));

        byte[] html = "<html>bad</html>".getBytes(StandardCharsets.UTF_8);
        when(s3.headObject(any(HeadObjectRequest.class))).thenReturn(
                HeadObjectResponse.builder().contentLength((long) html.length).contentType("image/png").build());
        when(s3.getObject(any(GetObjectRequest.class))).thenReturn(new ResponseInputStream<>(
                GetObjectResponse.builder().build(), new ByteArrayInputStream(html)));
        assertThatThrownBy(() -> service().confirm("roadmap-service", KEY))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getType()).isEqualTo(ErrorTypes.INVALID_ASSET));
        verify(s3).deleteObject(argThat((DeleteObjectRequest request) -> request.key().equals(KEY)));
    }

    @Test
    void openAndStatValidateHashAndMapStorageErrors() throws Exception {
        byte[] bytes = png(50);
        when(s3.getObject(any(GetObjectRequest.class))).thenReturn(new ResponseInputStream<>(
                GetObjectResponse.builder().contentLength(50L).contentType("image/png").build(),
                new ByteArrayInputStream(bytes)));
        AssetObject object = service().open(HASH);
        assertThat(object.body().readAllBytes()).isEqualTo(bytes);
        assertThat(object.contentType()).isEqualTo("image/png");

        when(s3.headObject(any(HeadObjectRequest.class))).thenReturn(
                HeadObjectResponse.builder().contentLength(50L).contentType("image/png").build());
        assertThat(service().stat(HASH).body()).isNull();
        assertThatThrownBy(() -> service().open("not-a-hash"))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getType()).isEqualTo(ErrorTypes.ASSET_NOT_FOUND));
        when(s3.getObject(any(GetObjectRequest.class))).thenThrow(SdkClientException.create("down"));
        assertThatThrownBy(() -> service().open(HASH))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getType()).isEqualTo(ErrorTypes.STORAGE_UNAVAILABLE));
    }

    @Test
    void missingStorageLengthIsReportedAsUnavailable() {
        when(s3.getObject(any(GetObjectRequest.class))).thenReturn(new ResponseInputStream<>(
                GetObjectResponse.builder().contentType("image/png").build(),
                new ByteArrayInputStream(png(50))));
        assertThatThrownBy(() -> service().open(HASH))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getType()).isEqualTo(ErrorTypes.STORAGE_UNAVAILABLE));

        when(s3.headObject(any(HeadObjectRequest.class))).thenReturn(
                HeadObjectResponse.builder().contentType("image/png").build());
        assertThatThrownBy(() -> service().stat(HASH))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getType()).isEqualTo(ErrorTypes.STORAGE_UNAVAILABLE));
    }

    @Test
    void quotaRefusalIsReportedAs507() {
        byte[] bytes = png(100);
        when(s3.headObject(any(HeadObjectRequest.class))).thenAnswer(invocation -> {
            HeadObjectRequest request = invocation.getArgument(0);
            if (request.key().startsWith("pending/")) {
                return HeadObjectResponse.builder().contentLength((long) bytes.length)
                        .contentType("image/png").build();
            }
            throw NoSuchKeyException.builder().statusCode(404).build();
        });
        when(s3.getObject(any(GetObjectRequest.class))).thenReturn(new ResponseInputStream<>(
                GetObjectResponse.builder().build(), new ByteArrayInputStream(bytes)));
        doAnswer(invocation -> {
            throw S3Exception.builder().statusCode(403).message("Bucket quota is exceeded").build();
        }).when(s3).putObject(any(PutObjectRequest.class), any(RequestBody.class));

        assertThatThrownBy(() -> service().confirm("roadmap-service", KEY))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getType()).isEqualTo(ErrorTypes.STORAGE_QUOTA_EXCEEDED));
    }
}
