package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.config.StorageProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ErrorTypes;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.AvatarUploadResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.GetObjectPresignRequest;
import software.amazon.awssdk.services.s3.presigner.model.PresignedGetObjectRequest;
import software.amazon.awssdk.services.s3.presigner.model.PresignedPutObjectRequest;
import software.amazon.awssdk.services.s3.presigner.model.PutObjectPresignRequest;

import java.net.MalformedURLException;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Avatar rules, against mocked S3 client, presigner and repository. */
class AvatarServiceTest {

    private static final long MB = 1024L * 1024;

    S3Client s3 = mock(S3Client.class);
    S3Presigner presigner = mock(S3Presigner.class);
    UserRepository users = mock(UserRepository.class);
    StorageProperties props = new StorageProperties("http://garage:3900", "http://public:3900",
            "garage", "users-avatars", "access", "secret");
    AvatarService service = new AvatarService(props, s3, presigner, users);

    User user = User.create("Ana", "Perez", "ana@utn.edu.ar", "hash", Role.STUDENT, "v1");
    UUID userId = user.getId();

    private String keyFor(UUID id, String ext) {
        return "avatars/" + id + "/" + UUID.randomUUID() + "." + ext;
    }

    private void headReturns(String contentType, Long length) {
        when(s3.headObject(any(HeadObjectRequest.class))).thenReturn(
                HeadObjectResponse.builder().contentType(contentType).contentLength(length).build());
    }

    private void userExists() {
        when(users.findByIdAndDeletedAtIsNull(userId)).thenReturn(Optional.of(user));
    }

    private static void assertApi(Throwable t, int status, URI type) {
        assertThat(t).isInstanceOf(ApiException.class);
        assertThat(((ApiException) t).getStatus().value()).isEqualTo(status);
        assertThat(((ApiException) t).getType()).isEqualTo(type);
    }

    // ---- requestUpload ----

    @Test
    void request_upload_signs_a_put_for_a_key_that_belongs_to_the_caller() throws MalformedURLException {
        PresignedPutObjectRequest signed = mock(PresignedPutObjectRequest.class);
        Instant expiry = Instant.now().plusSeconds(300);
        when(signed.url()).thenReturn(URI.create("http://public:3900/users-avatars/x?sig=1").toURL());
        when(signed.expiration()).thenReturn(expiry);
        when(presigner.presignPutObject(any(PutObjectPresignRequest.class))).thenReturn(signed);

        AvatarUploadResponse r = service.requestUpload(userId, "image/png", 1234);

        assertThat(r.key()).matches("avatars/" + userId + "/[0-9a-f-]{36}\\.png");
        assertThat(r.url()).startsWith("http://public:3900/");
        assertThat(r.expiresAt()).isEqualTo(expiry);
        ArgumentCaptor<PutObjectPresignRequest> captor = ArgumentCaptor.forClass(PutObjectPresignRequest.class);
        verify(presigner).presignPutObject(captor.capture());
        assertThat(captor.getValue().signatureDuration()).isEqualTo(Duration.ofMinutes(1));
        PutObjectRequest put = captor.getValue().putObjectRequest();
        assertThat(put.bucket()).isEqualTo("users-avatars");
        assertThat(put.key()).isEqualTo(r.key());
        assertThat(put.contentType()).isEqualTo("image/png");
        assertThat(put.contentLength()).isEqualTo(1234);
    }

    @Test
    void request_upload_maps_each_allowed_type_to_its_extension() throws MalformedURLException {
        PresignedPutObjectRequest signed = mock(PresignedPutObjectRequest.class);
        when(signed.url()).thenReturn(URI.create("http://public:3900/x").toURL());
        when(presigner.presignPutObject(any(PutObjectPresignRequest.class))).thenReturn(signed);

        assertThat(service.requestUpload(userId, "image/jpeg", 1).key()).endsWith(".jpg");
        assertThat(service.requestUpload(userId, " IMAGE/WEBP ", 1).key()).endsWith(".webp");
    }

    @Test
    void request_upload_rejects_a_disallowed_or_missing_content_type() {
        assertThatThrownBy(() -> service.requestUpload(userId, "image/gif", 10))
                .satisfies(t -> assertApi(t, 400, ErrorTypes.INVALID_AVATAR));
        assertThatThrownBy(() -> service.requestUpload(userId, null, 10))
                .satisfies(t -> assertApi(t, 400, ErrorTypes.INVALID_AVATAR));
    }

    @Test
    void request_upload_rejects_a_size_outside_one_byte_and_five_mb() {
        assertThatThrownBy(() -> service.requestUpload(userId, "image/png", 0))
                .satisfies(t -> assertApi(t, 400, ErrorTypes.INVALID_AVATAR));
        assertThatThrownBy(() -> service.requestUpload(userId, "image/png", 5 * MB + 1))
                .satisfies(t -> assertApi(t, 400, ErrorTypes.INVALID_AVATAR));
    }

    @Test
    void request_upload_accepts_exactly_five_mb() throws MalformedURLException {
        PresignedPutObjectRequest signed = mock(PresignedPutObjectRequest.class);
        when(signed.url()).thenReturn(URI.create("http://public:3900/x").toURL());
        when(presigner.presignPutObject(any(PutObjectPresignRequest.class))).thenReturn(signed);

        assertThatCode(() -> service.requestUpload(userId, "image/png", 5 * MB)).doesNotThrowAnyException();
    }

    @Test
    void request_upload_answers_503_when_storage_is_not_configured() {
        AvatarService off = new AvatarService(
                new StorageProperties("http://g:1", "http://g:1", "garage", "b", "", ""), s3, presigner, users);

        assertThatThrownBy(() -> off.requestUpload(userId, "image/png", 10))
                .satisfies(t -> assertApi(t, 503, ErrorTypes.STORAGE_UNAVAILABLE));
    }

    @Test
    void request_upload_answers_503_when_presigning_fails() {
        when(presigner.presignPutObject(any(PutObjectPresignRequest.class)))
                .thenThrow(SdkClientException.create("boom"));

        assertThatThrownBy(() -> service.requestUpload(userId, "image/png", 10))
                .satisfies(t -> assertApi(t, 503, ErrorTypes.STORAGE_UNAVAILABLE));
    }

    // ---- confirm ----

    @Test
    void confirm_saves_the_key_and_deletes_the_previous_object() {
        String old = keyFor(userId, "jpg");
        user.changeAvatar(old);
        String key = keyFor(userId, "png");
        userExists();
        headReturns("image/png", 1000L);

        service.confirm(userId, key);

        assertThat(user.getAvatarRef()).isEqualTo(key);
        verify(users).save(user);
        ArgumentCaptor<DeleteObjectRequest> del = ArgumentCaptor.forClass(DeleteObjectRequest.class);
        verify(s3).deleteObject(del.capture());
        assertThat(del.getValue().key()).isEqualTo(old);
    }

    @Test
    void confirm_without_a_previous_avatar_deletes_nothing() {
        String key = keyFor(userId, "webp");
        userExists();
        headReturns("image/webp", 1L);

        service.confirm(userId, key);

        assertThat(user.getAvatarRef()).isEqualTo(key);
        verify(s3, never()).deleteObject(any(DeleteObjectRequest.class));
    }

    @Test
    void confirm_of_the_same_key_does_not_delete_it() {
        String key = keyFor(userId, "png");
        user.changeAvatar(key);
        userExists();
        headReturns("image/png", 10L);

        service.confirm(userId, key);

        verify(s3, never()).deleteObject(any(DeleteObjectRequest.class));
    }

    @Test
    void confirm_succeeds_even_if_deleting_the_old_object_fails() {
        user.changeAvatar(keyFor(userId, "jpg"));
        String key = keyFor(userId, "png");
        userExists();
        headReturns("image/png", 10L);
        when(s3.deleteObject(any(DeleteObjectRequest.class))).thenThrow(SdkClientException.create("down"));

        service.confirm(userId, key);

        assertThat(user.getAvatarRef()).isEqualTo(key);
    }

    @Test
    void confirm_that_loses_a_concurrent_update_deletes_its_object_and_answers_409() {
        String previous = keyFor(userId, "jpg");
        user.changeAvatar(previous);
        String key = keyFor(userId, "png");
        userExists();
        headReturns("image/png", 10L);
        when(users.save(user)).thenThrow(new ObjectOptimisticLockingFailureException(User.class, userId));

        assertThatThrownBy(() -> service.confirm(userId, key))
                .satisfies(t -> assertApi(t, 409, ErrorTypes.AVATAR_CONFLICT));
        ArgumentCaptor<DeleteObjectRequest> del = ArgumentCaptor.forClass(DeleteObjectRequest.class);
        verify(s3).deleteObject(del.capture());
        assertThat(del.getValue().key()).isEqualTo(key);
    }

    @Test
    void confirm_rejects_a_key_of_another_user_with_403() {
        String foreign = keyFor(UUID.randomUUID(), "png");

        assertThatThrownBy(() -> service.confirm(userId, foreign))
                .satisfies(t -> assertApi(t, 403, ErrorTypes.ACCESS_DENIED));
        verify(s3, never()).headObject(any(HeadObjectRequest.class));
    }

    @Test
    void confirm_rejects_malformed_keys_with_403() {
        for (String bad : new String[] {null, "", "avatars/" + userId + "/x.png",
            "avatars/" + userId + "/" + UUID.randomUUID() + ".gif",
            "avatars/" + userId + "/../" + UUID.randomUUID() + ".png",
            "other/" + userId + "/" + UUID.randomUUID() + ".png"}) {
            assertThatThrownBy(() -> service.confirm(userId, bad))
                    .satisfies(t -> assertApi(t, 403, ErrorTypes.ACCESS_DENIED));
        }
    }

    @Test
    void confirm_answers_400_when_the_object_was_never_uploaded() {
        when(s3.headObject(any(HeadObjectRequest.class))).thenThrow(NoSuchKeyException.builder()
                .statusCode(404).build());

        assertThatThrownBy(() -> service.confirm(userId, keyFor(userId, "png")))
                .satisfies(t -> assertApi(t, 400, ErrorTypes.AVATAR_NOT_UPLOADED));
        verify(users, never()).save(any(User.class));
    }

    @Test
    void confirm_deletes_an_oversize_object_before_answering_400() {
        String key = keyFor(userId, "png");
        headReturns("image/png", 5 * MB + 1);

        assertThatThrownBy(() -> service.confirm(userId, key))
                .satisfies(t -> assertApi(t, 400, ErrorTypes.INVALID_AVATAR));

        InOrder order = inOrder(s3);
        order.verify(s3).headObject(any(HeadObjectRequest.class));
        order.verify(s3).deleteObject(any(DeleteObjectRequest.class));
        verify(users, never()).save(any(User.class));
    }

    @Test
    void confirm_deletes_an_object_whose_type_does_not_match_the_extension() {
        headReturns("image/jpeg", 10L);

        assertThatThrownBy(() -> service.confirm(userId, keyFor(userId, "png")))
                .satisfies(t -> assertApi(t, 400, ErrorTypes.INVALID_AVATAR));
        verify(s3).deleteObject(any(DeleteObjectRequest.class));
    }

    @Test
    void confirm_deletes_an_object_without_a_content_type() {
        headReturns(null, 10L);

        assertThatThrownBy(() -> service.confirm(userId, keyFor(userId, "png")))
                .satisfies(t -> assertApi(t, 400, ErrorTypes.INVALID_AVATAR));
        verify(s3).deleteObject(any(DeleteObjectRequest.class));
    }

    @Test
    void confirm_rejects_a_disallowed_type_and_a_missing_length() {
        headReturns("text/html", 10L);
        assertThatThrownBy(() -> service.confirm(userId, keyFor(userId, "png")))
                .satisfies(t -> assertApi(t, 400, ErrorTypes.INVALID_AVATAR));

        headReturns("image/png", null);
        assertThatThrownBy(() -> service.confirm(userId, keyFor(userId, "png")))
                .satisfies(t -> assertApi(t, 400, ErrorTypes.INVALID_AVATAR));

        headReturns("image/png", 0L);
        assertThatThrownBy(() -> service.confirm(userId, keyFor(userId, "png")))
                .satisfies(t -> assertApi(t, 400, ErrorTypes.INVALID_AVATAR));
    }

    @Test
    void confirm_still_answers_400_if_deleting_the_invalid_object_fails() {
        headReturns("image/png", 6 * MB);
        when(s3.deleteObject(any(DeleteObjectRequest.class))).thenThrow(SdkClientException.create("down"));

        assertThatThrownBy(() -> service.confirm(userId, keyFor(userId, "png")))
                .satisfies(t -> assertApi(t, 400, ErrorTypes.INVALID_AVATAR));
    }

    @Test
    void confirm_answers_503_on_a_storage_5xx_or_a_client_error() {
        when(s3.headObject(any(HeadObjectRequest.class)))
                .thenThrow(S3Exception.builder().statusCode(500).build());
        assertThatThrownBy(() -> service.confirm(userId, keyFor(userId, "png")))
                .satisfies(t -> assertApi(t, 503, ErrorTypes.STORAGE_UNAVAILABLE));

        when(s3.headObject(any(HeadObjectRequest.class))).thenThrow(SdkClientException.create("down"));
        assertThatThrownBy(() -> service.confirm(userId, keyFor(userId, "png")))
                .satisfies(t -> assertApi(t, 503, ErrorTypes.STORAGE_UNAVAILABLE));
    }

    @Test
    void confirm_answers_503_when_storage_is_not_configured() {
        AvatarService off = new AvatarService(
                new StorageProperties("http://g:1", "http://g:1", "garage", "b", null, null), s3, presigner, users);

        assertThatThrownBy(() -> off.confirm(userId, keyFor(userId, "png")))
                .satisfies(t -> assertApi(t, 503, ErrorTypes.STORAGE_UNAVAILABLE));
    }

    // ---- delete ----

    @Test
    void delete_clears_the_reference_and_removes_the_object() {
        String key = keyFor(userId, "png");
        user.changeAvatar(key);
        userExists();

        service.delete(userId);

        assertThat(user.getAvatarRef()).isNull();
        verify(users).save(user);
        ArgumentCaptor<DeleteObjectRequest> del = ArgumentCaptor.forClass(DeleteObjectRequest.class);
        verify(s3).deleteObject(del.capture());
        assertThat(del.getValue().key()).isEqualTo(key);
    }

    @Test
    void delete_without_an_avatar_is_a_no_op() {
        userExists();

        service.delete(userId);

        verify(users, never()).save(any(User.class));
        verify(s3, never()).deleteObject(any(DeleteObjectRequest.class));
    }

    @Test
    void delete_does_not_fail_when_the_storage_is_down() {
        user.changeAvatar(keyFor(userId, "png"));
        userExists();
        when(s3.deleteObject(any(DeleteObjectRequest.class))).thenThrow(SdkClientException.create("down"));

        assertThatCode(() -> service.delete(userId)).doesNotThrowAnyException();
        assertThat(user.getAvatarRef()).isNull();
    }

    @Test
    void delete_of_an_unknown_user_is_403() {
        when(users.findByIdAndDeletedAtIsNull(userId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.delete(userId))
                .satisfies(t -> assertApi(t, 403, ErrorTypes.ACCESS_DENIED));
    }

    // ---- avatarUrl ----

    @Test
    void avatar_url_is_a_one_hour_presigned_get() throws MalformedURLException {
        PresignedGetObjectRequest signed = mock(PresignedGetObjectRequest.class);
        when(signed.url()).thenReturn(URI.create("http://public:3900/users-avatars/k?sig=1").toURL());
        when(presigner.presignGetObject(any(GetObjectPresignRequest.class))).thenReturn(signed);

        assertThat(service.avatarUrl("avatars/k.png")).isEqualTo("http://public:3900/users-avatars/k?sig=1");

        ArgumentCaptor<GetObjectPresignRequest> captor = ArgumentCaptor.forClass(GetObjectPresignRequest.class);
        verify(presigner).presignGetObject(captor.capture());
        assertThat(captor.getValue().signatureDuration()).isEqualTo(Duration.ofHours(1));
        assertThat(captor.getValue().getObjectRequest().key()).isEqualTo("avatars/k.png");
    }

    @Test
    void avatar_url_is_null_without_a_ref_or_without_storage() {
        AvatarService off = new AvatarService(
                new StorageProperties("http://g:1", "http://g:1", "garage", "b", "a", " "), s3, presigner, users);

        assertThat(service.avatarUrl(null)).isNull();
        assertThat(off.avatarUrl("avatars/k.png")).isNull();
        verify(presigner, never()).presignGetObject(any(GetObjectPresignRequest.class));
    }

    @Test
    void avatar_url_is_null_when_presigning_fails() {
        when(presigner.presignGetObject(any(GetObjectPresignRequest.class)))
                .thenThrow(SdkClientException.create("boom"));

        assertThat(service.avatarUrl("avatars/k.png")).isNull();
    }
}
