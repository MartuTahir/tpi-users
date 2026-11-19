package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.IdentityHeaders;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.aopalliance.intercept.MethodInterceptor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import software.amazon.awssdk.core.ResponseBytes;
import software.amazon.awssdk.services.s3.S3Client;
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
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * /api/users/me/avatar over HTTP: status codes, validation and the error
 * {@code type}. The storage is mocked here; the real one is AvatarStorageIT.
 * RANDOM_PORT because the account gates need the whole filter chain.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestPropertySource(properties = {"users.storage.access-key=test", "users.storage.secret-key=test"})
class AvatarControllerIT extends AbstractIntegrationTest {
    private static final java.util.UUID TUP_ID = java.util.UUID.fromString("00000000-0000-4000-8000-000000000001");

    private static final String PATH = "/api/users/me/avatar";

    @LocalServerPort int port;
    @Autowired UserRepository users;
    @Autowired ObjectMapper json;
    @MockitoBean S3Client s3;
    @MockitoBean S3Presigner presigner;

    private UUID caller;

    /**
     * Runs a test-supplied action right before the next {@code UserRepository.save}, so a
     * test can commit a competing change between the service's read and its save.
     */
    @TestConfiguration(proxyBeanMethods = false)
    static class BeforeSaveHook {
        static volatile Runnable beforeSave;

        @Bean
        static BeanPostProcessor beforeSaveHookProcessor() {
            return new BeanPostProcessor() {
                @Override
                public Object postProcessAfterInitialization(Object bean, String beanName) {
                    if (!(bean instanceof UserRepository)) {
                        return bean;
                    }
                    ProxyFactory factory = new ProxyFactory(bean);
                    factory.addAdvice((MethodInterceptor) invocation -> {
                        Runnable hook = beforeSave;
                        if (hook != null && "save".equals(invocation.getMethod().getName())) {
                            beforeSave = null;
                            hook.run();
                        }
                        return invocation.proceed();
                    });
                    return factory.getProxy();
                }
            };
        }
    }

    @AfterEach
    void clearHook() {
        BeforeSaveHook.beforeSave = null;
    }

    @BeforeEach
    void seed() {
        User u = User.create("Ana", "Perez", "avatar-" + UUID.randomUUID() + "@utn.edu.ar",
                "$2a$12$h", Role.STUDENT, "v1");
        u.forceStatusForTest(AccountStatus.ACTIVE);
        u.completeOnboarding(true);
        u.clearFirstLogin();
        caller = users.saveAndFlush(u).getId();
    }

    @Test
    void upload_url_returns_the_url_key_and_expiry() throws Exception {
        PresignedPutObjectRequest signed = mock(PresignedPutObjectRequest.class);
        when(signed.url()).thenReturn(URI.create("http://public:3900/b/k?sig=1").toURL());
        when(signed.expiration()).thenReturn(Instant.now().plusSeconds(300));
        when(presigner.presignPutObject(any(PutObjectPresignRequest.class))).thenReturn(signed);

        HttpResponse<String> r = send("POST", "/upload-url", "{\"content_type\":\"image/png\",\"size\":2048}", caller);

        assertThat(r.statusCode()).isEqualTo(200);
        JsonNode body = json.readTree(r.body());
        assertThat(body.get("url").asText()).isEqualTo("http://public:3900/b/k?sig=1");
        assertThat(body.get("key").asText()).matches("pending/" + caller + "/[0-9a-f-]{36}\\.png");
        assertThat(Instant.parse(body.get("expires_at").asText())).isAfter(Instant.now());
    }

    @Test
    void upload_url_rejects_missing_fields_with_validation() throws Exception {
        for (String bad : new String[] {"{\"size\":10}", "{\"content_type\":\"image/png\",\"size\":0}",
            "{\"content_type\":\" \",\"size\":10}"}) {
            HttpResponse<String> r = send("POST", "/upload-url", bad, caller);

            assertThat(r.statusCode()).isEqualTo(400);
            assertThat(r.body()).contains("/errors/validation");
        }
    }

    @Test
    void upload_url_rejects_a_disallowed_type_and_an_oversize_file() throws Exception {
        HttpResponse<String> type = send("POST", "/upload-url", "{\"content_type\":\"image/gif\",\"size\":10}", caller);
        HttpResponse<String> size = send("POST", "/upload-url",
                "{\"content_type\":\"image/png\",\"size\":" + (5 * 1024 * 1024 + 1) + "}", caller);

        assertThat(type.statusCode()).isEqualTo(400);
        assertThat(type.body()).contains("/errors/invalid-avatar");
        assertThat(size.statusCode()).isEqualTo(400);
        assertThat(size.body()).contains("/errors/invalid-avatar");
    }

    @Test
    void a_service_principal_gets_403() throws Exception {
        HttpResponse<String> r = HttpClient.newHttpClient().send(
                request("POST", "/upload-url", "{\"content_type\":\"image/png\",\"size\":10}")
                        .header(IdentityHeaders.PRINCIPAL_TYPE, "service")
                        .header(IdentityHeaders.ORGANIZATION_ID, TUP_ID.toString())
                        .header(IdentityHeaders.SERVICE_ID, "courses-service").build(),
                HttpResponse.BodyHandlers.ofString());

        assertThat(r.statusCode()).isEqualTo(403);
        assertThat(r.body()).contains("/errors/access-denied");
    }

    @Test
    void confirm_saves_the_avatar_and_returns_me_with_a_url() throws Exception {
        String pending = "pending/" + caller + "/" + UUID.randomUUID() + ".png";
        String key = "avatars/" + pending.substring("pending/".length());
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
        assertThat(body.get("avatar_ref").asText()).isEqualTo(key);
        assertThat(body.get("avatar_url").asText()).isEqualTo("http://public:3900/b/read?sig=2");
        assertThat(users.findById(caller).orElseThrow().getAvatarRef()).isEqualTo(key);
    }

    @Test
    void delete_that_loses_a_real_version_conflict_answers_409_and_keeps_the_object() throws Exception {
        String original = "avatars/" + caller + "/" + UUID.randomUUID() + ".png";
        String winner = "avatars/" + caller + "/" + UUID.randomUUID() + ".png";
        User u = users.findById(caller).orElseThrow();
        u.changeAvatar(original);
        users.saveAndFlush(u);
        // Another request commits between the read and the save of the DELETE, so the
        // save runs with a stale lock_version and the database rejects it.
        BeforeSaveHook.beforeSave = () -> {
            User concurrent = users.findById(caller).orElseThrow();
            concurrent.changeAvatar(winner);
            users.saveAndFlush(concurrent);
        };

        HttpResponse<String> r = send("DELETE", "", null, caller);

        assertThat(r.statusCode()).isEqualTo(409);
        assertThat(r.headers().firstValue("Content-Type").orElse("")).startsWith("application/problem+json");
        assertThat(r.body()).contains("/errors/avatar-conflict");
        assertThat(users.findById(caller).orElseThrow().getAvatarRef()).isEqualTo(winner);
        verify(s3, never()).deleteObject(any(DeleteObjectRequest.class));
    }

    @Test
    void confirm_with_a_key_of_another_user_is_403() throws Exception {
        String foreign = "pending/" + UUID.randomUUID() + "/" + UUID.randomUUID() + ".png";

        HttpResponse<String> r = send("PUT", "", "{\"key\":\"" + foreign + "\"}", caller);

        assertThat(r.statusCode()).isEqualTo(403);
        assertThat(r.body()).contains("/errors/access-denied");
    }

    @Test
    void confirm_of_an_object_that_was_never_uploaded_is_400() throws Exception {
        when(s3.headObject(any(HeadObjectRequest.class)))
                .thenThrow(NoSuchKeyException.builder().statusCode(404).build());

        HttpResponse<String> r = send("PUT", "",
                "{\"key\":\"pending/" + caller + "/" + UUID.randomUUID() + ".png\"}", caller);

        assertThat(r.statusCode()).isEqualTo(400);
        assertThat(r.body()).contains("/errors/avatar-not-uploaded");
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
        u.changeAvatar("avatars/" + caller + "/" + UUID.randomUUID() + ".png");
        users.saveAndFlush(u);

        assertThat(send("DELETE", "", null, caller).statusCode()).isEqualTo(204);
        assertThat(send("DELETE", "", null, caller).statusCode()).isEqualTo(204);

        assertThat(users.findById(caller).orElseThrow().getAvatarRef()).isNull();
        org.mockito.Mockito.verify(s3).deleteObject(any(DeleteObjectRequest.class));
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
