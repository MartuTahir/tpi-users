package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.IdentityHeaders;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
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
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.GetObjectPresignRequest;
import software.amazon.awssdk.services.s3.presigner.model.PresignedGetObjectRequest;
import software.amazon.awssdk.services.s3.presigner.model.PresignedPutObjectRequest;
import software.amazon.awssdk.services.s3.presigner.model.PutObjectPresignRequest;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * /api/users/me/banner over HTTP: status codes, validation and the error
 * {@code type}. The storage is mocked, as in AvatarControllerIT; the
 * concurrent-save races are covered by BannerServiceTest. Saving the user
 * here also proves the {@code users_audit.banner_ref} column exists, because the
 * audit listener copies every mapped field.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestPropertySource(properties = {"users.storage.access-key=test", "users.storage.secret-key=test"})
class BannerControllerIT extends AbstractIntegrationTest {

    private static final String PATH = "/api/users/me/banner";

    @LocalServerPort int port;
    @Autowired UserRepository users;
    @Autowired ObjectMapper json;
    @MockitoBean S3Client s3;
    @MockitoBean S3Presigner presigner;

    private UUID caller;

    @BeforeEach
    void seed() {
        User u = User.create("Ana", "Perez", "banner-" + UUID.randomUUID() + "@utn.edu.ar",
                "$2a$12$h", Role.STUDENT, "v1");
        u.forceStatusForTest(AccountStatus.ACTIVE);
        u.completeOnboarding(true);
        u.clearFirstLogin();
        caller = users.saveAndFlush(u).getId();
    }

    @Test
    void upload_url_returns_the_url_a_banner_key_and_the_expiry() throws Exception {
        PresignedPutObjectRequest signed = mock(PresignedPutObjectRequest.class);
        when(signed.url()).thenReturn(URI.create("http://public:3900/b/k?sig=1").toURL());
        when(signed.expiration()).thenReturn(Instant.now().plusSeconds(300));
        when(presigner.presignPutObject(any(PutObjectPresignRequest.class))).thenReturn(signed);

        HttpResponse<String> r = send("POST", "/upload-url", "{\"content_type\":\"image/webp\",\"size\":2048}", caller);

        assertThat(r.statusCode()).isEqualTo(200);
        JsonNode body = json.readTree(r.body());
        assertThat(body.get("url").asText()).isEqualTo("http://public:3900/b/k?sig=1");
        assertThat(body.get("key").asText()).matches("pending/banner/" + caller + "/[0-9a-f-]{36}\\.webp");
        assertThat(Instant.parse(body.get("expires_at").asText())).isAfter(Instant.now());
    }

    @Test
    void upload_url_rejects_missing_fields_a_disallowed_type_and_an_oversize_file() throws Exception {
        assertThat(send("POST", "/upload-url", "{\"size\":10}", caller).body()).contains("/errors/validation");
        HttpResponse<String> type = send("POST", "/upload-url", "{\"content_type\":\"image/gif\",\"size\":10}", caller);
        HttpResponse<String> size = send("POST", "/upload-url",
                "{\"content_type\":\"image/png\",\"size\":" + (5 * 1024 * 1024 + 1) + "}", caller);

        assertThat(type.statusCode()).isEqualTo(400);
        assertThat(type.body()).contains("/errors/invalid-banner");
        assertThat(size.statusCode()).isEqualTo(400);
        assertThat(size.body()).contains("/errors/invalid-banner");
    }

    @Test
    void upload_url_maps_a_storage_failure_to_problem_json() throws Exception {
        when(presigner.presignPutObject(any(PutObjectPresignRequest.class)))
                .thenThrow(SdkClientException.create("storage down"));

        HttpResponse<String> r = send("POST", "/upload-url",
                "{\"content_type\":\"image/png\",\"size\":10}", caller);

        assertThat(r.statusCode()).isEqualTo(503);
        assertThat(r.headers().firstValue("Content-Type").orElse(""))
                .startsWith("application/problem+json");
        assertThat(r.body()).contains("/errors/storage-unavailable");
        assertThat(r.body()).doesNotContain("storage down");
    }

    @Test
    void a_service_principal_gets_403() throws Exception {
        HttpResponse<String> r = HttpClient.newHttpClient().send(
                request("POST", "/upload-url", "{\"content_type\":\"image/png\",\"size\":10}")
                        .header(IdentityHeaders.PRINCIPAL_TYPE, "service")
                        .header(IdentityHeaders.SERVICE_ID, "courses-service").build(),
                HttpResponse.BodyHandlers.ofString());

        assertThat(r.statusCode()).isEqualTo(403);
        assertThat(r.body()).contains("/errors/access-denied");
    }

    @Test
    void confirm_saves_the_banner_and_returns_me_with_a_url() throws Exception {
        String pending = "pending/banner/" + caller + "/" + UUID.randomUUID() + ".png";
        String finalKeyPattern = "banners/" + caller + "/[0-9a-f-]{36}\\.png";
        when(s3.headObject(any(HeadObjectRequest.class))).thenReturn(
                HeadObjectResponse.builder().contentType("image/png").contentLength(100L).build());
        when(s3.getObjectAsBytes(any(GetObjectRequest.class))).thenReturn(ResponseBytes.fromByteArray(
                GetObjectResponse.builder().build(), new byte[] {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A}));
        PresignedGetObjectRequest read = mock(PresignedGetObjectRequest.class);
        when(read.url()).thenReturn(URI.create("http://public:3900/b/read?sig=2").toURL());
        when(presigner.presignGetObject(any(GetObjectPresignRequest.class))).thenReturn(read);

        HttpResponse<String> r = send("PUT", "", "{\"key\":\"" + pending + "\"}", caller);

        assertThat(r.statusCode()).isEqualTo(200);
        JsonNode body = json.readTree(r.body());
        assertThat(body.get("banner_ref").asText()).matches(finalKeyPattern);
        assertThat(body.get("banner_url").asText()).isEqualTo("http://public:3900/b/read?sig=2");
        String bannerRef = body.get("banner_ref").asText();
        assertThat(users.findById(caller).orElseThrow().getBannerRef()).isEqualTo(bannerRef);

        // The key is random by design, so prove it is the object the storage really holds:
        // the pending upload was copied to it, and only then the pending object was deleted.
        ArgumentCaptor<CopyObjectRequest> copy = ArgumentCaptor.forClass(CopyObjectRequest.class);
        verify(s3).copyObject(copy.capture());
        assertThat(copy.getValue().sourceKey()).isEqualTo(pending);
        assertThat(copy.getValue().destinationKey()).isEqualTo(bannerRef);
        ArgumentCaptor<GetObjectRequest> signature = ArgumentCaptor.forClass(GetObjectRequest.class);
        verify(s3).getObjectAsBytes(signature.capture());
        assertThat(signature.getValue().key()).isEqualTo(bannerRef);
        ArgumentCaptor<DeleteObjectRequest> deleted = ArgumentCaptor.forClass(DeleteObjectRequest.class);
        verify(s3).deleteObject(deleted.capture());
        assertThat(deleted.getValue().key()).isEqualTo(pending);
    }

    @Test
    void confirm_still_returns_me_when_the_banner_read_url_cannot_be_signed() throws Exception {
        String pending = "pending/banner/" + caller + "/" + UUID.randomUUID() + ".png";
        String finalKeyPattern = "banners/" + caller + "/[0-9a-f-]{36}\\.png";
        when(s3.headObject(any(HeadObjectRequest.class))).thenReturn(
                HeadObjectResponse.builder().contentType("image/png").contentLength(100L).build());
        when(s3.getObjectAsBytes(any(GetObjectRequest.class))).thenReturn(ResponseBytes.fromByteArray(
                GetObjectResponse.builder().build(), new byte[] {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A}));
        when(presigner.presignGetObject(any(GetObjectPresignRequest.class)))
                .thenThrow(SdkClientException.create("storage down"));

        HttpResponse<String> r = send("PUT", "", "{\"key\":\"" + pending + "\"}", caller);

        assertThat(r.statusCode()).isEqualTo(200);
        JsonNode body = json.readTree(r.body());
        assertThat(body.get("banner_ref").asText()).matches(finalKeyPattern);
        assertThat(body.get("banner_url").isNull()).isTrue();
    }

    @Test
    void confirm_with_a_key_of_another_user_or_an_avatar_key_is_403() throws Exception {
        String foreign = "pending/banner/" + UUID.randomUUID() + "/" + UUID.randomUUID() + ".png";
        String avatar = "pending/" + caller + "/" + UUID.randomUUID() + ".png";

        for (String key : new String[] {foreign, avatar}) {
            HttpResponse<String> r = send("PUT", "", "{\"key\":\"" + key + "\"}", caller);

            assertThat(r.statusCode()).isEqualTo(403);
            assertThat(r.body()).contains("/errors/access-denied");
        }
    }

    @Test
    void confirm_of_an_object_that_was_never_uploaded_is_404() throws Exception {
        when(s3.headObject(any(HeadObjectRequest.class)))
                .thenThrow(NoSuchKeyException.builder().statusCode(404).build());

        HttpResponse<String> r = send("PUT", "",
                "{\"key\":\"pending/banner/" + caller + "/" + UUID.randomUUID() + ".png\"}", caller);

        assertThat(r.statusCode()).isEqualTo(404);
        assertThat(r.body()).contains("/errors/banner-not-uploaded");
    }

    @Test
    void confirm_without_a_key_is_a_validation_error() throws Exception {
        HttpResponse<String> r = send("PUT", "", "{\"key\":\"\"}", caller);

        assertThat(r.statusCode()).isEqualTo(400);
        assertThat(r.body()).contains("/errors/validation");
    }

    @Test
    void delete_is_204_and_idempotent() throws Exception {
        User u = users.findById(caller).orElseThrow();
        u.changeBanner("banners/" + caller + "/" + UUID.randomUUID() + ".png");
        users.saveAndFlush(u);

        assertThat(send("DELETE", "", null, caller).statusCode()).isEqualTo(204);
        assertThat(send("DELETE", "", null, caller).statusCode()).isEqualTo(204);

        assertThat(users.findById(caller).orElseThrow().getBannerRef()).isNull();
        verify(s3).deleteObject(any(DeleteObjectRequest.class));
    }

    private HttpRequest.Builder request(String method, String suffix, String body) {
        return HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + PATH + suffix))
                .header("Content-Type", "application/json")
                .method(method, body == null
                        ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
    }

    private HttpResponse<String> send(String method, String suffix, String body, UUID who)
            throws IOException, InterruptedException {
        return HttpClient.newHttpClient().send(
                request(method, suffix, body)
                        .header(IdentityHeaders.PRINCIPAL_TYPE, "user")
                        .header(IdentityHeaders.USER_ID, who.toString())
                        .header(IdentityHeaders.USER_ROLES, "STUDENT").build(),
                HttpResponse.BodyHandlers.ofString());
    }
}
