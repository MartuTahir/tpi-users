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
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import software.amazon.awssdk.core.ResponseBytes;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.CopyObjectRequest;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.PresignedPutObjectRequest;
import software.amazon.awssdk.services.s3.presigner.model.PutObjectPresignRequest;

import java.net.MalformedURLException;
import java.net.URI;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Banner rules, against mocked S3 client, presigner and repository. */
class BannerServiceTest {

    private static final long MB = 1024L * 1024;
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0x0D};

    S3Client s3 = mock(S3Client.class);
    S3Presigner presigner = mock(S3Presigner.class);
    UserRepository users = mock(UserRepository.class);
    StorageProperties props = new StorageProperties("http://garage:3900", "http://public:3900",
            "garage", "users-avatars", "access", "secret");
    BannerService service = new BannerService(props, s3, presigner, users);

    User user = User.create("Ana", "Perez", "ana@utn.edu.ar", "hash", Role.STUDENT, "v1");
    UUID userId = user.getId();

    private String pendingKeyFor(UUID id, String ext) {
        return "pending/banner/" + id + "/" + UUID.randomUUID() + "." + ext;
    }

    private static String promotedKeyPatternOf(String pendingKey) {
        String relative = pendingKey.substring("pending/banner/".length());
        String owner = relative.substring(0, relative.indexOf('/'));
        String extension = relative.substring(relative.lastIndexOf('.') + 1);
        return "banners/" + owner + "/[0-9a-f-]{36}\\." + extension;
    }

    private void headReturns(String contentType, Long length) {
        when(s3.headObject(any(HeadObjectRequest.class))).thenReturn(
                HeadObjectResponse.builder().contentType(contentType).contentLength(length).build());
    }

    private void storedBytesAre(byte[] firstBytes) {
        when(s3.getObjectAsBytes(any(GetObjectRequest.class))).thenReturn(
                ResponseBytes.fromByteArray(GetObjectResponse.builder().build(), firstBytes));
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
    void request_upload_signs_a_put_under_the_banner_pending_prefix() throws MalformedURLException {
        PresignedPutObjectRequest signed = mock(PresignedPutObjectRequest.class);
        when(signed.url()).thenReturn(URI.create("http://public:3900/users-avatars/x?sig=1").toURL());
        when(presigner.presignPutObject(any(PutObjectPresignRequest.class))).thenReturn(signed);

        AvatarUploadResponse r = service.requestUpload(userId, "image/webp", 1234);

        assertThat(r.key()).matches("pending/banner/" + userId + "/[0-9a-f-]{36}\\.webp");
        assertThat(r.url()).startsWith("http://public:3900/");
    }

    @Test
    void request_upload_rejects_a_disallowed_type_and_a_size_outside_the_limits() {
        assertThatThrownBy(() -> service.requestUpload(userId, "image/gif", 10))
                .satisfies(t -> assertApi(t, 400, ErrorTypes.INVALID_BANNER));
        assertThatThrownBy(() -> service.requestUpload(userId, null, 10))
                .satisfies(t -> assertApi(t, 400, ErrorTypes.INVALID_BANNER));
        assertThatThrownBy(() -> service.requestUpload(userId, "image/png", 0))
                .satisfies(t -> assertApi(t, 400, ErrorTypes.INVALID_BANNER));
        assertThatThrownBy(() -> service.requestUpload(userId, "image/png", 5 * MB + 1))
                .satisfies(t -> assertApi(t, 400, ErrorTypes.INVALID_BANNER));
    }

    @Test
    void request_upload_answers_503_when_storage_is_not_configured() {
        BannerService off = new BannerService(
                new StorageProperties("http://g:1", "http://g:1", "garage", "b", "", ""), s3, presigner, users);

        assertThatThrownBy(() -> off.requestUpload(userId, "image/png", 10))
                .satisfies(t -> assertApi(t, 503, ErrorTypes.STORAGE_UNAVAILABLE));
    }

    // ---- confirm ----

    @Test
    void confirm_promotes_the_pending_object_and_deletes_the_previous_banner() {
        String old = "banners/" + userId + "/" + UUID.randomUUID() + ".jpg";
        user.changeBanner(old);
        String pending = pendingKeyFor(userId, "png");
        userExists();
        headReturns("image/png", 1000L);
        storedBytesAre(PNG);

        service.confirm(userId, pending);

        String finalKey = user.getBannerRef();
        assertThat(finalKey).matches(promotedKeyPatternOf(pending));
        verify(users).save(user);
        ArgumentCaptor<CopyObjectRequest> copy = ArgumentCaptor.forClass(CopyObjectRequest.class);
        verify(s3).copyObject(copy.capture());
        assertThat(copy.getValue().sourceKey()).isEqualTo(pending);
        assertThat(copy.getValue().destinationKey()).isEqualTo(finalKey);
        ArgumentCaptor<DeleteObjectRequest> del = ArgumentCaptor.forClass(DeleteObjectRequest.class);
        verify(s3, times(2)).deleteObject(del.capture());
        assertThat(del.getAllValues().stream().map(DeleteObjectRequest::key))
                .containsExactlyInAnyOrder(pending, old);
    }

    @Test
    void confirming_the_same_pending_key_twice_never_deletes_the_live_banner() {
        String pending = pendingKeyFor(userId, "png");
        userExists();
        headReturns("image/png", 1000L);
        storedBytesAre(PNG);
        when(users.save(user)).thenReturn(user)
                .thenThrow(new ObjectOptimisticLockingFailureException(User.class, userId));

        service.confirm(userId, pending);
        String liveKey = user.getBannerRef();
        assertThatThrownBy(() -> service.confirm(userId, pending))
                .satisfies(t -> assertApi(t, 409, ErrorTypes.BANNER_CONFLICT));
        String losingKey = user.getBannerRef();

        assertThat(losingKey).isNotEqualTo(liveKey);
        ArgumentCaptor<CopyObjectRequest> copies = ArgumentCaptor.forClass(CopyObjectRequest.class);
        verify(s3, times(2)).copyObject(copies.capture());
        assertThat(copies.getAllValues().stream().map(CopyObjectRequest::destinationKey))
                .containsExactly(liveKey, losingKey);
        ArgumentCaptor<DeleteObjectRequest> deletion = ArgumentCaptor.forClass(DeleteObjectRequest.class);
        verify(s3, times(2)).deleteObject(deletion.capture());
        assertThat(deletion.getAllValues().stream().map(DeleteObjectRequest::key))
                .containsExactlyInAnyOrder(pending, losingKey)
                .doesNotContain(liveKey);
    }

    @Test
    void confirm_never_touches_the_avatar() {
        String avatar = "avatars/" + userId + "/" + UUID.randomUUID() + ".png";
        user.changeAvatar(avatar);
        String pending = pendingKeyFor(userId, "png");
        userExists();
        headReturns("image/png", 10L);
        storedBytesAre(PNG);

        service.confirm(userId, pending);

        assertThat(user.getAvatarRef()).isEqualTo(avatar);
        assertThat(user.getBannerRef()).matches(promotedKeyPatternOf(pending));
    }

    @Test
    void confirm_rejects_keys_that_are_not_a_pending_banner_of_the_caller_with_403() {
        for (String bad : new String[] {null, "", pendingKeyFor(UUID.randomUUID(), "png"),
            "pending/banner/" + userId + "/x.png",
            "pending/banner/" + userId + "/" + UUID.randomUUID() + ".gif",
            "pending/banner/" + userId + "/../" + UUID.randomUUID() + ".png",
            // An avatar upload of the same user must not be aimable at the banner.
            "pending/" + userId + "/" + UUID.randomUUID() + ".png",
            // The already-promoted shape: confirm only ever accepts a pending key.
            "banners/" + userId + "/" + UUID.randomUUID() + ".png"}) {
            assertThatThrownBy(() -> service.confirm(userId, bad))
                    .satisfies(t -> assertApi(t, 403, ErrorTypes.ACCESS_DENIED));
        }
        verify(s3, never()).headObject(any(HeadObjectRequest.class));
    }

    @Test
    void confirm_answers_404_when_the_object_was_never_uploaded() {
        when(s3.headObject(any(HeadObjectRequest.class))).thenThrow(NoSuchKeyException.builder()
                .statusCode(404).build());

        assertThatThrownBy(() -> service.confirm(userId, pendingKeyFor(userId, "png")))
                .satisfies(t -> assertApi(t, 404, ErrorTypes.BANNER_NOT_UPLOADED));
        verify(users, never()).save(any(User.class));
    }

    @Test
    void confirm_deletes_an_oversize_object_before_answering_400() {
        String pending = pendingKeyFor(userId, "png");
        headReturns("image/png", 5 * MB + 1);

        assertThatThrownBy(() -> service.confirm(userId, pending))
                .satisfies(t -> assertApi(t, 400, ErrorTypes.INVALID_BANNER));

        ArgumentCaptor<DeleteObjectRequest> del = ArgumentCaptor.forClass(DeleteObjectRequest.class);
        verify(s3).deleteObject(del.capture());
        assertThat(del.getValue().key()).isEqualTo(pending);
        verify(s3, never()).copyObject(any(CopyObjectRequest.class));
    }

    @Test
    void confirm_rejects_a_file_whose_bytes_are_not_an_image_and_deletes_both_copies() {
        String pending = pendingKeyFor(userId, "png");
        userExists();
        headReturns("image/png", 100L);
        // A declared PNG that is really a script: only the magic bytes can tell.
        storedBytesAre("<script>alert".getBytes(java.nio.charset.StandardCharsets.UTF_8));

        assertThatThrownBy(() -> service.confirm(userId, pending))
                .satisfies(t -> assertApi(t, 400, ErrorTypes.INVALID_BANNER));

        ArgumentCaptor<CopyObjectRequest> copy = ArgumentCaptor.forClass(CopyObjectRequest.class);
        verify(s3).copyObject(copy.capture());
        ArgumentCaptor<DeleteObjectRequest> del = ArgumentCaptor.forClass(DeleteObjectRequest.class);
        verify(s3, times(2)).deleteObject(del.capture());
        assertThat(del.getAllValues().stream().map(DeleteObjectRequest::key))
                .containsExactlyInAnyOrder(pending, copy.getValue().destinationKey());
        verify(users, never()).save(any(User.class));
        assertThat(user.getBannerRef()).isNull();
    }

    @Test
    void confirm_that_loses_a_concurrent_update_keeps_pending_for_retry_and_deletes_only_its_final_copy() {
        String pending = pendingKeyFor(userId, "png");
        userExists();
        headReturns("image/png", 10L);
        storedBytesAre(PNG);
        when(users.save(user)).thenThrow(new ObjectOptimisticLockingFailureException(User.class, userId));

        assertThatThrownBy(() -> service.confirm(userId, pending))
                .satisfies(t -> assertApi(t, 409, ErrorTypes.BANNER_CONFLICT));

        ArgumentCaptor<DeleteObjectRequest> del = ArgumentCaptor.forClass(DeleteObjectRequest.class);
        verify(s3).deleteObject(del.capture());
        assertThat(del.getValue().key()).isEqualTo(user.getBannerRef());
        assertThat(del.getValue().key()).isNotEqualTo(pending);
    }

    @Test
    void confirm_for_a_deactivated_account_answers_403_without_promoting() {
        when(users.findByIdAndDeletedAtIsNull(userId)).thenReturn(Optional.empty());
        headReturns("image/png", 10L);

        assertThatThrownBy(() -> service.confirm(userId, pendingKeyFor(userId, "png")))
                .satisfies(t -> assertApi(t, 403, ErrorTypes.ACCESS_DENIED));

        verify(s3, never()).copyObject(any(CopyObjectRequest.class));
        verify(s3, never()).deleteObject(any(DeleteObjectRequest.class));
    }

    // ---- delete ----

    @Test
    void delete_clears_the_reference_and_removes_the_object() {
        String old = "banners/" + userId + "/" + UUID.randomUUID() + ".png";
        user.changeBanner(old);
        userExists();

        service.delete(userId);

        assertThat(user.getBannerRef()).isNull();
        verify(users).save(user);
        ArgumentCaptor<DeleteObjectRequest> del = ArgumentCaptor.forClass(DeleteObjectRequest.class);
        verify(s3).deleteObject(del.capture());
        assertThat(del.getValue().key()).isEqualTo(old);
    }

    @Test
    void delete_without_a_banner_is_a_no_op() {
        userExists();

        service.delete(userId);

        verify(users, never()).save(any(User.class));
        verify(s3, never()).deleteObject(any(DeleteObjectRequest.class));
    }

    @Test
    void delete_for_an_unknown_or_deactivated_account_is_forbidden() {
        when(users.findByIdAndDeletedAtIsNull(userId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.delete(userId))
                .satisfies(t -> assertApi(t, 403, ErrorTypes.ACCESS_DENIED));

        verify(users, never()).save(any(User.class));
        verify(s3, never()).deleteObject(any(DeleteObjectRequest.class));
    }

    @Test
    void delete_that_loses_a_concurrent_update_answers_409_and_keeps_the_object() {
        user.changeBanner("banners/" + userId + "/" + UUID.randomUUID() + ".png");
        userExists();
        when(users.save(user)).thenThrow(new ObjectOptimisticLockingFailureException(User.class, userId));

        assertThatThrownBy(() -> service.delete(userId))
                .satisfies(t -> assertApi(t, 409, ErrorTypes.BANNER_CONFLICT));
        verify(s3, never()).deleteObject(any(DeleteObjectRequest.class));
    }
}
