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
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import software.amazon.awssdk.core.ResponseBytes;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.CopyObjectRequest;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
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
import java.nio.charset.StandardCharsets;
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
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Avatar rules, against mocked S3 client, presigner and repository. */
class AvatarServiceTest {

    private static final long MB = 1024L * 1024;
    /** The first bytes of a real file of each allowed type. */
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0x0D};
    private static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0, 0x10, 'J', 'F'};
    private static final byte[] WEBP = {'R', 'I', 'F', 'F', 0x24, 0, 0, 0, 'W', 'E', 'B', 'P'};

    S3Client s3 = mock(S3Client.class);
    S3Presigner presigner = mock(S3Presigner.class);
    UserRepository users = mock(UserRepository.class);
    StorageProperties props = new StorageProperties("http://garage:3900", "http://public:3900",
            "garage", "users-avatars", "access", "secret");
    AvatarService service = new AvatarService(props, s3, presigner, users);

    User user = User.create("Ana", "Perez", "ana@utn.edu.ar", "hash", Role.STUDENT, "v1");
    UUID userId = user.getId();

    /** A key shaped like what {@link AvatarService#requestUpload} hands out: confirm() accepts it. */
    private String pendingKeyFor(UUID id, String ext) {
        return "pending/" + id + "/" + UUID.randomUUID() + "." + ext;
    }

    /** A key shaped like an already-promoted avatar: what {@code avatar_ref} holds between confirms. */
    private String avatarKeyFor(UUID id, String ext) {
        return "avatars/" + id + "/" + UUID.randomUUID() + "." + ext;
    }

    private static String promotedKeyOf(String pendingKey) {
        return "avatars/" + pendingKey.substring("pending/".length());
    }

    private void headReturns(String contentType, Long length) {
        when(s3.headObject(any(HeadObjectRequest.class))).thenReturn(
                HeadObjectResponse.builder().contentType(contentType).contentLength(length).build());
    }

    /** What a ranged GET of the promoted object returns. */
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
    void request_upload_signs_a_put_for_a_key_that_belongs_to_the_caller() throws MalformedURLException {
        PresignedPutObjectRequest signed = mock(PresignedPutObjectRequest.class);
        Instant expiry = Instant.now().plusSeconds(300);
        when(signed.url()).thenReturn(URI.create("http://public:3900/users-avatars/x?sig=1").toURL());
        when(signed.expiration()).thenReturn(expiry);
        when(presigner.presignPutObject(any(PutObjectPresignRequest.class))).thenReturn(signed);

        AvatarUploadResponse r = service.requestUpload(userId, "image/png", 1234);

        assertThat(r.key()).matches("pending/" + userId + "/[0-9a-f-]{36}\\.png");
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
    void confirm_promotes_the_pending_object_and_deletes_the_previous_avatar() {
        String old = avatarKeyFor(userId, "jpg");
        user.changeAvatar(old);
        String pending = pendingKeyFor(userId, "png");
        String expectedKey = promotedKeyOf(pending);
        userExists();
        headReturns("image/png", 1000L);
        storedBytesAre(PNG);

        service.confirm(userId, pending);

        assertThat(user.getAvatarRef()).isEqualTo(expectedKey);
        verify(users).save(user);
        ArgumentCaptor<CopyObjectRequest> copy = ArgumentCaptor.forClass(CopyObjectRequest.class);
        verify(s3).copyObject(copy.capture());
        assertThat(copy.getValue().sourceKey()).isEqualTo(pending);
        assertThat(copy.getValue().destinationKey()).isEqualTo(expectedKey);
        // Both the just-promoted pending object and the old avatar go: two separate deletes.
        ArgumentCaptor<DeleteObjectRequest> del = ArgumentCaptor.forClass(DeleteObjectRequest.class);
        verify(s3, times(2)).deleteObject(del.capture());
        assertThat(del.getAllValues().stream().map(DeleteObjectRequest::key))
                .containsExactlyInAnyOrder(pending, old);
    }

    @Test
    void confirm_without_a_previous_avatar_deletes_only_the_pending_object() {
        String pending = pendingKeyFor(userId, "webp");
        userExists();
        headReturns("image/webp", 1L);
        storedBytesAre(WEBP);

        service.confirm(userId, pending);

        assertThat(user.getAvatarRef()).isEqualTo(promotedKeyOf(pending));
        ArgumentCaptor<DeleteObjectRequest> del = ArgumentCaptor.forClass(DeleteObjectRequest.class);
        verify(s3).deleteObject(del.capture());
        assertThat(del.getValue().key()).isEqualTo(pending);
    }

    @Test
    void confirm_succeeds_even_if_deleting_the_old_object_fails() {
        user.changeAvatar(avatarKeyFor(userId, "jpg"));
        String pending = pendingKeyFor(userId, "png");
        userExists();
        headReturns("image/png", 10L);
        storedBytesAre(PNG);
        when(s3.deleteObject(any(DeleteObjectRequest.class))).thenThrow(SdkClientException.create("down"));

        service.confirm(userId, pending);

        assertThat(user.getAvatarRef()).isEqualTo(promotedKeyOf(pending));
    }

    @Test
    void confirm_that_loses_a_concurrent_update_deletes_its_object_and_answers_409() {
        String previous = avatarKeyFor(userId, "jpg");
        user.changeAvatar(previous);
        String pending = pendingKeyFor(userId, "png");
        String key = promotedKeyOf(pending);
        userExists();
        headReturns("image/png", 10L);
        storedBytesAre(PNG);
        when(users.save(user)).thenThrow(new ObjectOptimisticLockingFailureException(User.class, userId));

        assertThatThrownBy(() -> service.confirm(userId, pending))
                .satisfies(t -> assertApi(t, 409, ErrorTypes.AVATAR_CONFLICT));

        // The pending object (promote) and the loser's own promoted object go; the winner's
        // avatar (`previous`, still referenced by the row that won the race) must survive.
        ArgumentCaptor<DeleteObjectRequest> del = ArgumentCaptor.forClass(DeleteObjectRequest.class);
        verify(s3, times(2)).deleteObject(del.capture());
        assertThat(del.getAllValues().stream().map(DeleteObjectRequest::key))
                .containsExactlyInAnyOrder(pending, key);
    }

    @Test
    void confirm_for_a_deactivated_account_answers_403_without_promoting() {
        String pending = pendingKeyFor(userId, "png");
        when(users.findByIdAndDeletedAtIsNull(userId)).thenReturn(Optional.empty());
        headReturns("image/png", 10L);

        assertThatThrownBy(() -> service.confirm(userId, pending))
                .satisfies(t -> assertApi(t, 403, ErrorTypes.ACCESS_DENIED));

        // The object stays under pending/, where the lifecycle rule expires it.
        verify(s3, never()).copyObject(any(CopyObjectRequest.class));
        verify(s3, never()).deleteObject(any(DeleteObjectRequest.class));
    }

    @Test
    void confirm_rejects_a_key_of_another_user_with_403() {
        String foreign = pendingKeyFor(UUID.randomUUID(), "png");

        assertThatThrownBy(() -> service.confirm(userId, foreign))
                .satisfies(t -> assertApi(t, 403, ErrorTypes.ACCESS_DENIED));
        verify(s3, never()).headObject(any(HeadObjectRequest.class));
    }

    @Test
    void confirm_rejects_malformed_keys_with_403() {
        for (String bad : new String[] {null, "", "pending/" + userId + "/x.png",
            "pending/" + userId + "/" + UUID.randomUUID() + ".gif",
            "pending/" + userId + "/../" + UUID.randomUUID() + ".png",
            // The already-promoted shape: confirm() only ever accepts a pending/ key, never
            // the final key, so a client cannot aim it back at the live avatar's own key.
            "avatars/" + userId + "/" + UUID.randomUUID() + ".png",
            "other/" + userId + "/" + UUID.randomUUID() + ".png"}) {
            assertThatThrownBy(() -> service.confirm(userId, bad))
                    .satisfies(t -> assertApi(t, 403, ErrorTypes.ACCESS_DENIED));
        }
    }

    @Test
    void promote_invitation_deletes_pending_only_after_commit() {
        String tokenHash = "invitation-hash";
        String pending = "pending/invitation/" + tokenHash + "/" + UUID.randomUUID() + ".png";
        String promoted = AvatarRules.invitationKeyToFinal(pending, tokenHash, userId);
        headReturns("image/png", (long) PNG.length);
        storedBytesAre(PNG);
        TransactionSynchronizationManager.initSynchronization();

        try {
            assertThat(service.promoteInvitation(tokenHash, pending, userId)).isEqualTo(promoted);
            verify(s3, never()).deleteObject(any(DeleteObjectRequest.class));

            TransactionSynchronizationManager.getSynchronizations()
                    .forEach(TransactionSynchronization::afterCommit);

            ArgumentCaptor<DeleteObjectRequest> deletion = ArgumentCaptor.forClass(DeleteObjectRequest.class);
            verify(s3).deleteObject(deletion.capture());
            assertThat(deletion.getValue().key()).isEqualTo(pending);
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void promote_invitation_keeps_pending_after_rollback_and_deletes_promoted_copy() {
        String tokenHash = "invitation-hash";
        String pending = "pending/invitation/" + tokenHash + "/" + UUID.randomUUID() + ".png";
        String promoted = AvatarRules.invitationKeyToFinal(pending, tokenHash, userId);
        headReturns("image/png", (long) PNG.length);
        storedBytesAre(PNG);
        TransactionSynchronizationManager.initSynchronization();

        try {
            assertThat(service.promoteInvitation(tokenHash, pending, userId)).isEqualTo(promoted);
            TransactionSynchronizationManager.getSynchronizations().forEach(
                    synchronization -> synchronization.afterCompletion(
                            TransactionSynchronization.STATUS_ROLLED_BACK));

            ArgumentCaptor<DeleteObjectRequest> deletion = ArgumentCaptor.forClass(DeleteObjectRequest.class);
            verify(s3).deleteObject(deletion.capture());
            assertThat(deletion.getValue().key()).isEqualTo(promoted);
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    // ---- checkInvitationUpload ----

    private static String invitationKey(String tokenHash) {
        return "pending/invitation/" + tokenHash + "/" + UUID.randomUUID() + ".png";
    }

    @Test
    void check_invitation_upload_accepts_a_real_image_and_promotes_nothing() {
        String pending = invitationKey("invitation-hash");
        headReturns("image/png", (long) PNG.length);
        storedBytesAre(PNG);

        service.checkInvitationUpload("invitation-hash", pending);

        verify(s3, never()).copyObject(any(CopyObjectRequest.class));
    }

    @Test
    void check_invitation_upload_refuses_a_file_whose_bytes_are_not_an_image() {
        String pending = invitationKey("invitation-hash");
        byte[] pdf = {'%', 'P', 'D', 'F', '-', '1', '.', '4', 0, 0, 0, 0};
        headReturns("image/png", (long) pdf.length);
        storedBytesAre(pdf);

        assertThatThrownBy(() -> service.checkInvitationUpload("invitation-hash", pending))
                .satisfies(t -> assertApi(t, 400, ErrorTypes.INVALID_AVATAR));
    }

    @Test
    void check_invitation_upload_refuses_the_key_of_another_invitation() {
        String foreign = invitationKey("someone-elses-hash");

        assertThatThrownBy(() -> service.checkInvitationUpload("invitation-hash", foreign))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getCode()).isEqualTo(ApiException.accessDenied().getCode()));
        verify(s3, never()).headObject(any(HeadObjectRequest.class));
    }

    @Test
    void check_invitation_upload_answers_400_when_the_object_was_never_uploaded() {
        String pending = invitationKey("invitation-hash");
        when(s3.headObject(any(HeadObjectRequest.class))).thenThrow(NoSuchKeyException.builder()
                .statusCode(404).build());

        assertThatThrownBy(() -> service.checkInvitationUpload("invitation-hash", pending))
                .satisfies(t -> assertApi(t, 400, ErrorTypes.AVATAR_NOT_UPLOADED));
    }

    @Test
    void confirm_answers_400_when_the_object_was_never_uploaded() {
        when(s3.headObject(any(HeadObjectRequest.class))).thenThrow(NoSuchKeyException.builder()
                .statusCode(404).build());

        assertThatThrownBy(() -> service.confirm(userId, pendingKeyFor(userId, "png")))
                .satisfies(t -> assertApi(t, 400, ErrorTypes.AVATAR_NOT_UPLOADED));
        verify(users, never()).save(any(User.class));
    }

    @Test
    void confirm_deletes_an_oversize_object_before_answering_400() {
        String pending = pendingKeyFor(userId, "png");
        headReturns("image/png", 5 * MB + 1);

        assertThatThrownBy(() -> service.confirm(userId, pending))
                .satisfies(t -> assertApi(t, 400, ErrorTypes.INVALID_AVATAR));

        InOrder order = inOrder(s3);
        order.verify(s3).headObject(any(HeadObjectRequest.class));
        order.verify(s3).deleteObject(any(DeleteObjectRequest.class));
        verify(users, never()).save(any(User.class));
        verify(s3, never()).copyObject(any(CopyObjectRequest.class));
    }

    @Test
    void confirm_deletes_an_object_whose_type_does_not_match_the_extension() {
        headReturns("image/jpeg", 10L);

        assertThatThrownBy(() -> service.confirm(userId, pendingKeyFor(userId, "png")))
                .satisfies(t -> assertApi(t, 400, ErrorTypes.INVALID_AVATAR));
        verify(s3).deleteObject(any(DeleteObjectRequest.class));
    }

    @Test
    void confirm_deletes_an_object_without_a_content_type() {
        headReturns(null, 10L);

        assertThatThrownBy(() -> service.confirm(userId, pendingKeyFor(userId, "png")))
                .satisfies(t -> assertApi(t, 400, ErrorTypes.INVALID_AVATAR));
        verify(s3).deleteObject(any(DeleteObjectRequest.class));
    }

    @Test
    void confirm_rejects_a_disallowed_type_and_a_missing_length() {
        headReturns("text/html", 10L);
        assertThatThrownBy(() -> service.confirm(userId, pendingKeyFor(userId, "png")))
                .satisfies(t -> assertApi(t, 400, ErrorTypes.INVALID_AVATAR));

        headReturns("image/png", null);
        assertThatThrownBy(() -> service.confirm(userId, pendingKeyFor(userId, "png")))
                .satisfies(t -> assertApi(t, 400, ErrorTypes.INVALID_AVATAR));

        headReturns("image/png", 0L);
        assertThatThrownBy(() -> service.confirm(userId, pendingKeyFor(userId, "png")))
                .satisfies(t -> assertApi(t, 400, ErrorTypes.INVALID_AVATAR));
    }

    @Test
    void confirm_still_answers_400_if_deleting_the_invalid_object_fails() {
        headReturns("image/png", 6 * MB);
        when(s3.deleteObject(any(DeleteObjectRequest.class))).thenThrow(SdkClientException.create("down"));

        assertThatThrownBy(() -> service.confirm(userId, pendingKeyFor(userId, "png")))
                .satisfies(t -> assertApi(t, 400, ErrorTypes.INVALID_AVATAR));
    }

    @Test
    void confirm_answers_503_on_a_storage_5xx_or_a_client_error() {
        when(s3.headObject(any(HeadObjectRequest.class)))
                .thenThrow(S3Exception.builder().statusCode(500).build());
        assertThatThrownBy(() -> service.confirm(userId, pendingKeyFor(userId, "png")))
                .satisfies(t -> assertApi(t, 503, ErrorTypes.STORAGE_UNAVAILABLE));

        when(s3.headObject(any(HeadObjectRequest.class))).thenThrow(SdkClientException.create("down"));
        assertThatThrownBy(() -> service.confirm(userId, pendingKeyFor(userId, "png")))
                .satisfies(t -> assertApi(t, 503, ErrorTypes.STORAGE_UNAVAILABLE));
    }

    @Test
    void confirm_answers_503_when_the_promote_copy_fails() {
        userExists();
        headReturns("image/png", 10L);
        when(s3.copyObject(any(CopyObjectRequest.class))).thenThrow(SdkClientException.create("down"));

        assertThatThrownBy(() -> service.confirm(userId, pendingKeyFor(userId, "png")))
                .satisfies(t -> assertApi(t, 503, ErrorTypes.STORAGE_UNAVAILABLE));
        verify(users, never()).save(any(User.class));
        // A failed copy leaves only the pending object; it is not cleaned up here; the
        // bucket's lifecycle rule still expires it.
        verify(s3, never()).deleteObject(any(DeleteObjectRequest.class));
    }

    @Test
    void confirm_accepts_the_real_signature_of_each_allowed_type() {
        userExists();
        for (var c : new Object[][] {{"png", "image/png", PNG}, {"jpg", "image/jpeg", JPEG},
            {"webp", "image/webp", WEBP}}) {
            String pending = pendingKeyFor(userId, (String) c[0]);
            headReturns((String) c[1], 10L);
            storedBytesAre((byte[]) c[2]);

            service.confirm(userId, pending);

            assertThat(user.getAvatarRef()).isEqualTo(promotedKeyOf(pending));
        }
    }

    @Test
    void confirm_reads_only_the_first_bytes_of_the_promoted_object() {
        String pending = pendingKeyFor(userId, "png");
        userExists();
        headReturns("image/png", 10L);
        storedBytesAre(PNG);

        service.confirm(userId, pending);

        // The promoted copy, not the pending one: the presigned PUT can still rewrite
        // pending/ for a minute, but it can never reach avatars/.
        ArgumentCaptor<GetObjectRequest> get = ArgumentCaptor.forClass(GetObjectRequest.class);
        verify(s3).getObjectAsBytes(get.capture());
        assertThat(get.getValue().key()).isEqualTo(promotedKeyOf(pending));
        assertThat(get.getValue().range()).isEqualTo("bytes=0-11");
        InOrder order = inOrder(s3);
        order.verify(s3).copyObject(any(CopyObjectRequest.class));
        order.verify(s3).getObjectAsBytes(any(GetObjectRequest.class));
    }

    @Test
    void confirm_rejects_content_that_does_not_match_the_extension_and_removes_the_copy() {
        String previous = avatarKeyFor(userId, "jpg");
        user.changeAvatar(previous);
        String pending = pendingKeyFor(userId, "png");
        userExists();
        headReturns("image/png", 10L);
        storedBytesAre("<html><body>".getBytes(StandardCharsets.US_ASCII));

        assertThatThrownBy(() -> service.confirm(userId, pending))
                .satisfies(t -> assertApi(t, 400, ErrorTypes.INVALID_AVATAR));

        assertThat(user.getAvatarRef()).isEqualTo(previous);
        verify(users, never()).save(any(User.class));
        ArgumentCaptor<DeleteObjectRequest> del = ArgumentCaptor.forClass(DeleteObjectRequest.class);
        verify(s3, times(2)).deleteObject(del.capture());
        assertThat(del.getAllValues().stream().map(DeleteObjectRequest::key))
                .containsExactlyInAnyOrder(pending, promotedKeyOf(pending));
    }

    @Test
    void confirm_rejects_a_real_image_of_another_allowed_type() {
        userExists();
        headReturns("image/png", 10L);
        storedBytesAre(JPEG);

        assertThatThrownBy(() -> service.confirm(userId, pendingKeyFor(userId, "png")))
                .satisfies(t -> assertApi(t, 400, ErrorTypes.INVALID_AVATAR));
        verify(users, never()).save(any(User.class));
    }

    @Test
    void confirm_rejects_an_object_too_short_to_hold_its_signature() {
        userExists();
        headReturns("image/webp", 4L);
        storedBytesAre(new byte[] {'R', 'I', 'F', 'F'});

        assertThatThrownBy(() -> service.confirm(userId, pendingKeyFor(userId, "webp")))
                .satisfies(t -> assertApi(t, 400, ErrorTypes.INVALID_AVATAR));
        verify(users, never()).save(any(User.class));
    }

    @Test
    void confirm_answers_503_and_removes_the_copy_when_reading_it_fails() {
        String pending = pendingKeyFor(userId, "png");
        userExists();
        headReturns("image/png", 10L);
        when(s3.getObjectAsBytes(any(GetObjectRequest.class))).thenThrow(SdkClientException.create("down"));

        assertThatThrownBy(() -> service.confirm(userId, pending))
                .satisfies(t -> assertApi(t, 503, ErrorTypes.STORAGE_UNAVAILABLE));

        verify(users, never()).save(any(User.class));
        verify(s3).deleteObject(DeleteObjectRequest.builder().bucket("users-avatars")
                .key(promotedKeyOf(pending)).build());
        // A transient read failure must not cost the user the upload: pending/ stays,
        // so a retried confirm still finds it (and the lifecycle rule expires it if not).
        verify(s3, never()).deleteObject(DeleteObjectRequest.builder().bucket("users-avatars")
                .key(pending).build());
    }

    @Test
    void confirm_rejects_a_riff_container_that_is_not_webp() {
        userExists();
        headReturns("image/webp", 12L);
        storedBytesAre(new byte[] {'R', 'I', 'F', 'F', 0x24, 0, 0, 0, 'W', 'A', 'V', 'E'});

        assertThatThrownBy(() -> service.confirm(userId, pendingKeyFor(userId, "webp")))
                .satisfies(t -> assertApi(t, 400, ErrorTypes.INVALID_AVATAR));
        verify(users, never()).save(any(User.class));
    }

    @Test
    void confirm_accepts_an_object_exactly_as_long_as_its_signature() {
        userExists();
        for (var c : new Object[][] {{"jpg", "image/jpeg", new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF}},
            {"png", "image/png", new byte[] {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A}}}) {
            String pending = pendingKeyFor(userId, (String) c[0]);
            byte[] exact = (byte[]) c[2];
            headReturns((String) c[1], (long) exact.length);
            storedBytesAre(exact);

            service.confirm(userId, pending);

            assertThat(user.getAvatarRef()).isEqualTo(promotedKeyOf(pending));
        }
    }

    @Test
    void confirm_removes_the_pending_object_only_after_the_bytes_check_out() {
        String pending = pendingKeyFor(userId, "png");
        userExists();
        headReturns("image/png", 10L);
        storedBytesAre(PNG);

        service.confirm(userId, pending);

        InOrder order = inOrder(s3);
        order.verify(s3).copyObject(any(CopyObjectRequest.class));
        order.verify(s3).getObjectAsBytes(any(GetObjectRequest.class));
        order.verify(s3).deleteObject(DeleteObjectRequest.builder().bucket("users-avatars")
                .key(pending).build());
    }

    @Test
    void confirm_answers_503_when_storage_is_not_configured() {
        AvatarService off = new AvatarService(
                new StorageProperties("http://g:1", "http://g:1", "garage", "b", null, null), s3, presigner, users);

        assertThatThrownBy(() -> off.confirm(userId, pendingKeyFor(userId, "png")))
                .satisfies(t -> assertApi(t, 503, ErrorTypes.STORAGE_UNAVAILABLE));
    }

    // ---- delete ----

    @Test
    void delete_clears_the_reference_and_removes_the_object() {
        String key = avatarKeyFor(userId, "png");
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
        user.changeAvatar(avatarKeyFor(userId, "png"));
        userExists();
        when(s3.deleteObject(any(DeleteObjectRequest.class))).thenThrow(SdkClientException.create("down"));

        assertThatCode(() -> service.delete(userId)).doesNotThrowAnyException();
        assertThat(user.getAvatarRef()).isNull();
    }

    @Test
    void delete_that_loses_a_concurrent_update_keeps_the_object_and_answers_409() {
        String key = avatarKeyFor(userId, "png");
        user.changeAvatar(key);
        userExists();
        when(users.save(user)).thenThrow(new ObjectOptimisticLockingFailureException(User.class, userId));

        assertThatThrownBy(() -> service.delete(userId))
                .satisfies(t -> assertApi(t, 409, ErrorTypes.AVATAR_CONFLICT));

        verify(s3, never()).deleteObject(any(DeleteObjectRequest.class));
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
