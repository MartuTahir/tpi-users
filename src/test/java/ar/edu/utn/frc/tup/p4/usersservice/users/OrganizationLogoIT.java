package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.IdentityHeaders;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.UserPermissionGrant;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.FactoryPackSeeder;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationBrandingAuditRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserPermissionGrantRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import software.amazon.awssdk.core.ResponseBytes;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.PresignedPutObjectRequest;
import software.amazon.awssdk.services.s3.presigner.model.PutObjectPresignRequest;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Organization logo upload over HTTP: the platform write flow, the public read and the branding interplay. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestPropertySource(properties = {"users.storage.access-key=test", "users.storage.secret-key=test"})
class OrganizationLogoIT extends AbstractIntegrationTest {

    private static final String BASE = "/api/users/platform/organizations";
    private static final String EXTERNAL = "https://cdn.example.edu/logo.png";
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A};

    @LocalServerPort int port;
    @Autowired OrganizationRepository organizations;
    @Autowired OrganizationBrandingAuditRepository brandingAudit;
    @Autowired UserRepository users;
    @Autowired UserPermissionGrantRepository grants;
    @Autowired FactoryPackSeeder seeder;
    @Autowired ObjectMapper mapper;
    @MockitoBean S3Client s3;
    @MockitoBean S3Presigner presigner;

    @BeforeEach
    void seedPacks() {
        seeder.seed();
    }

    @Test
    void anUploadUrlIsIssuedUnderPendingOrganizationsForAWriterOnly() throws Exception {
        UUID writer = platformAccount(Set.of("platform.organization.write"));
        PresignedPutObjectRequest signed = mock(PresignedPutObjectRequest.class);
        when(signed.url()).thenReturn(URI.create("http://public:3900/b/k?sig=1").toURL());
        when(signed.expiration()).thenReturn(Instant.now().plusSeconds(60));
        when(presigner.presignPutObject(any(PutObjectPresignRequest.class))).thenReturn(signed);

        HttpResponse<String> ok = call(writer, "POST", BASE + "/logo/upload-url",
                "{\"content_type\":\"image/png\",\"size\":2048}");

        assertThat(ok.statusCode()).isEqualTo(200);
        JsonNode body = mapper.readTree(ok.body());
        assertThat(body.path("url").asText()).isEqualTo("http://public:3900/b/k?sig=1");
        assertThat(body.path("key").asText()).matches("pending/organizations/" + writer + "/[0-9a-f-]{36}[.]png");
        assertThat(body.has("expires_at")).isTrue();

        UUID reader = platformAccount(Set.of("platform.organization.read"));
        assertThat(call(reader, "POST", BASE + "/logo/upload-url",
                "{\"content_type\":\"image/png\",\"size\":2048}").statusCode()).isEqualTo(403);
        assertThat(call(null, "POST", BASE + "/logo/upload-url",
                "{\"content_type\":\"image/png\",\"size\":2048}").statusCode()).isIn(401, 403);
    }

    @Test
    void anUploadOverTwoMebibytesOrOfAnotherTypeIsAnInvalidLogo() throws Exception {
        UUID writer = platformAccount(Set.of("platform.organization.write"));

        HttpResponse<String> big = call(writer, "POST", BASE + "/logo/upload-url",
                "{\"content_type\":\"image/png\",\"size\":" + (2 * 1024 * 1024 + 1) + "}");
        HttpResponse<String> svg = call(writer, "POST", BASE + "/logo/upload-url",
                "{\"content_type\":\"image/svg+xml\",\"size\":10}");

        assertThat(big.statusCode()).isEqualTo(400);
        assertThat(big.body()).contains("/errors/invalid-logo");
        assertThat(svg.statusCode()).isEqualTo(400);
        assertThat(svg.body()).contains("/errors/invalid-logo");
    }

    @Test
    void confirmingServesTheLogoPubliclyAndReplacingItDeletesThePreviousObject() throws Exception {
        UUID writer = platformAccount(Set.of("platform.organization.write", "platform.organization.read"));
        String slug = slug();
        UUID id = createOrganization(writer, slug, "");
        storedPng();

        String firstPending = pendingKey(writer);
        HttpResponse<String> first = call(writer, "PUT", BASE + "/" + id + "/logo",
                "{\"key\":\"" + firstPending + "\"}");

        assertThat(first.statusCode()).isEqualTo(200);
        Organization stored = organizations.findById(id).orElseThrow();
        String firstRef = stored.getLogoRef();
        assertThat(firstRef).matches("organizations/" + id + "/logo-[0-9a-f-]{36}[.]png");
        String version = firstRef.substring(firstRef.indexOf("logo-") + 5, firstRef.lastIndexOf('.'));
        String logoPath = "/api/users/public/organizations/" + slug + "/logo/" + version;
        assertThat(mapper.readTree(first.body()).path("logo_url").asText()).isEqualTo(logoPath);
        verify(s3).deleteObject(deleteOf(firstPending));
        assertThat(brandingAudit.findAll().stream().filter(row -> row.getOrganizationId().equals(id)).count())
                .isEqualTo(1);

        JsonNode pub = mapper.readTree(call(null, "GET", "/api/users/public/organizations/" + slug, null).body());
        assertThat(pub.path("logo_url").asText()).isEqualTo(logoPath);
        JsonNode detail = mapper.readTree(call(writer, "GET", BASE + "/" + id, null).body());
        assertThat(detail.path("logo_url").asText()).isEqualTo(logoPath);

        String secondPending = pendingKey(writer);
        assertThat(call(writer, "PUT", BASE + "/" + id + "/logo", "{\"key\":\"" + secondPending + "\"}")
                .statusCode()).isEqualTo(200);
        String secondRef = organizations.findById(id).orElseThrow().getLogoRef();
        assertThat(secondRef).isNotEqualTo(firstRef);
        verify(s3).deleteObject(deleteOf(firstRef));
        assertThat(brandingAudit.findAll().stream().filter(row -> row.getOrganizationId().equals(id))
                .anyMatch(row -> firstRef.equals(row.getPreviousBranding().logoUrl()))).isTrue();
    }

    @Test
    void thePublicReadStreamsTheCurrentVersionWithImmutableCachingAndNosniff() throws Exception {
        UUID writer = platformAccount(Set.of("platform.organization.write"));
        String slug = slug();
        UUID id = createOrganization(writer, slug, "");
        storedPng();
        call(writer, "PUT", BASE + "/" + id + "/logo", "{\"key\":\"" + pendingKey(writer) + "\"}");
        String ref = organizations.findById(id).orElseThrow().getLogoRef();
        String version = ref.substring(ref.indexOf("logo-") + 5, ref.lastIndexOf('.'));
        String path = "/api/users/public/organizations/" + slug + "/logo/" + version;
        when(s3.headObject(any(HeadObjectRequest.class))).thenReturn(HeadObjectResponse.builder()
                .contentType("image/png").contentLength((long) PNG.length).build());
        when(s3.getObject(any(GetObjectRequest.class))).thenAnswer(call -> new ResponseInputStream<>(
                GetObjectResponse.builder().contentType("image/png").contentLength((long) PNG.length).build(),
                new ByteArrayInputStream(PNG)));

        HttpResponse<byte[]> get = raw(null, "GET", path, null);
        assertThat(get.statusCode()).isEqualTo(200);
        assertThat(get.body()).isEqualTo(PNG);
        assertThat(get.headers().firstValue("Content-Type")).contains("image/png");
        assertThat(get.headers().firstValue("Cache-Control")).contains("public, max-age=31536000, immutable");
        assertThat(get.headers().firstValue("ETag")).contains("\"" + version + "\"");
        assertThat(get.headers().firstValue("X-Content-Type-Options")).contains("nosniff");

        HttpResponse<byte[]> head = raw(null, "HEAD", path, null);
        assertThat(head.statusCode()).isEqualTo(200);
        assertThat(head.body()).isEmpty();
        assertThat(head.headers().firstValue("Content-Type")).contains("image/png");

        Mockito.clearInvocations(s3);
        HttpResponse<byte[]> conditional = raw(null, "GET", path, null, "If-None-Match", "\"" + version + "\"");
        assertThat(conditional.statusCode()).isEqualTo(304);
        assertThat(conditional.body()).isEmpty();
        // Answered from the database: the storage is not asked anything.
        Mockito.verifyNoInteractions(s3);
    }

    @Test
    void thePublicReadIs404ForAStaleVersionAMissingLogoAndASuspendedOrganization() throws Exception {
        UUID writer = platformAccount(Set.of("platform.organization.write", "platform.organization.suspend"));
        String slug = slug();
        UUID id = createOrganization(writer, slug, "");
        String someVersion = UUID.randomUUID().toString();
        assertThat(raw(null, "GET", "/api/users/public/organizations/" + slug + "/logo/" + someVersion, null)
                .statusCode()).isEqualTo(404);

        storedPng();
        call(writer, "PUT", BASE + "/" + id + "/logo", "{\"key\":\"" + pendingKey(writer) + "\"}");
        assertThat(raw(null, "GET", "/api/users/public/organizations/" + slug + "/logo/" + someVersion, null)
                .statusCode()).isEqualTo(404);
        assertThat(raw(null, "HEAD", "/api/users/public/organizations/" + slug + "/logo/" + someVersion, null)
                .statusCode()).isEqualTo(404);
        assertThat(raw(null, "GET", "/api/users/public/organizations/nope-" + slug + "/logo/" + someVersion, null)
                .statusCode()).isEqualTo(404);

        String ref = organizations.findById(id).orElseThrow().getLogoRef();
        String version = ref.substring(ref.indexOf("logo-") + 5, ref.lastIndexOf('.'));
        assertThat(call(writer, "POST", BASE + "/" + id + "/suspend", null).statusCode()).isEqualTo(204);
        assertThat(raw(null, "GET", "/api/users/public/organizations/" + slug + "/logo/" + version, null)
                .statusCode()).isEqualTo(404);
    }

    @Test
    void confirmingRequiresWriteOwnershipOfTheKeyAndAnExistingOrganization() throws Exception {
        UUID writer = platformAccount(Set.of("platform.organization.write"));
        UUID id = createOrganization(writer, slug(), "");
        String path = BASE + "/" + id + "/logo";

        UUID reader = platformAccount(Set.of("platform.organization.read"));
        assertThat(call(reader, "PUT", path, "{\"key\":\"" + pendingKey(reader) + "\"}").statusCode())
                .isEqualTo(403);
        assertThat(call(writer, "PUT", path, "{\"key\":\"" + pendingKey(UUID.randomUUID()) + "\"}").statusCode())
                .isEqualTo(403);
        assertThat(call(writer, "PUT", BASE + "/" + UUID.randomUUID() + "/logo",
                "{\"key\":\"" + pendingKey(writer) + "\"}").statusCode()).isEqualTo(404);
        assertThat(call(writer, "PUT", path, "{\"key\":\"\"}").statusCode()).isEqualTo(400);
        assertThat(organizations.findById(id).orElseThrow().getLogoRef()).isNull();
        verify(s3, never()).copyObject(any(software.amazon.awssdk.services.s3.model.CopyObjectRequest.class));
    }

    @Test
    void anObjectThatIsNotAnImageIsRejectedAndNothingIsSaved() throws Exception {
        UUID writer = platformAccount(Set.of("platform.organization.write"));
        UUID id = createOrganization(writer, slug(), "");
        when(s3.headObject(any(HeadObjectRequest.class))).thenReturn(
                HeadObjectResponse.builder().contentType("image/png").contentLength(100L).build());
        when(s3.getObjectAsBytes(any(GetObjectRequest.class))).thenReturn(ResponseBytes.fromByteArray(
                GetObjectResponse.builder().build(), "<svg xmlns=\"http://www.w3.org/2000/svg\"/>".getBytes()));

        HttpResponse<String> response = call(writer, "PUT", BASE + "/" + id + "/logo",
                "{\"key\":\"" + pendingKey(writer) + "\"}");

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(response.body()).contains("/errors/invalid-logo");
        assertThat(organizations.findById(id).orElseThrow().getLogoRef()).isNull();
    }

    @Test
    void anObjectOverTwoMebibytesIsRejectedOnConfirm() throws Exception {
        UUID writer = platformAccount(Set.of("platform.organization.write"));
        UUID id = createOrganization(writer, slug(), "");
        when(s3.headObject(any(HeadObjectRequest.class))).thenReturn(HeadObjectResponse.builder()
                .contentType("image/png").contentLength(3L * 1024 * 1024).build());

        HttpResponse<String> response = call(writer, "PUT", BASE + "/" + id + "/logo",
                "{\"key\":\"" + pendingKey(writer) + "\"}");

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(response.body()).contains("/errors/invalid-logo");
    }

    @Test
    void deletingRemovesTheLogoAndTheObjectAndIsIdempotent() throws Exception {
        UUID writer = platformAccount(Set.of("platform.organization.write", "platform.organization.read"));
        String slug = slug();
        UUID id = createOrganization(writer, slug, "");
        storedPng();
        call(writer, "PUT", BASE + "/" + id + "/logo", "{\"key\":\"" + pendingKey(writer) + "\"}");
        String ref = organizations.findById(id).orElseThrow().getLogoRef();
        String path = BASE + "/" + id + "/logo";

        assertThat(call(writer, "DELETE", path, null).statusCode()).isEqualTo(204);
        assertThat(call(writer, "DELETE", path, null).statusCode()).isEqualTo(204);

        assertThat(organizations.findById(id).orElseThrow().getLogoRef()).isNull();
        verify(s3).deleteObject(deleteOf(ref));
        JsonNode pub = mapper.readTree(call(null, "GET", "/api/users/public/organizations/" + slug, null).body());
        assertThat(pub.path("logo_url").isNull()).isTrue();

        UUID reader = platformAccount(Set.of("platform.organization.read"));
        assertThat(call(reader, "DELETE", path, null).statusCode()).isEqualTo(403);
        assertThat(call(writer, "DELETE", BASE + "/" + UUID.randomUUID() + "/logo", null).statusCode())
                .isEqualTo(404);
    }

    @Test
    void deletingAnExternalLogoUrlClearsIt() throws Exception {
        UUID writer = platformAccount(Set.of("platform.organization.write"));
        UUID id = createOrganization(writer, slug(), "\"logo_url\":\"" + EXTERNAL + "\"");

        assertThat(call(writer, "DELETE", BASE + "/" + id + "/logo", null).statusCode()).isEqualTo(204);

        assertThat(organizations.findById(id).orElseThrow().getLogoUrl()).isNull();
        verify(s3, never()).deleteObject(any(DeleteObjectRequest.class));
    }

    @Test
    void brandingWithoutALogoUrlKeepsTheUploadedLogoAndAnExternalUrlReplacesIt() throws Exception {
        UUID writer = platformAccount(Set.of("platform.organization.write"));
        UUID id = createOrganization(writer, slug(), "");
        storedPng();
        call(writer, "PUT", BASE + "/" + id + "/logo", "{\"key\":\"" + pendingKey(writer) + "\"}");
        String ref = organizations.findById(id).orElseThrow().getLogoRef();

        HttpResponse<String> kept = call(writer, "PUT", BASE + "/" + id + "/branding",
                "{\"display_name\":\"New Name\",\"primary_color\":\"#fff\"}");
        assertThat(kept.statusCode()).isEqualTo(200);
        assertThat(organizations.findById(id).orElseThrow().getLogoRef()).isEqualTo(ref);
        assertThat(mapper.readTree(kept.body()).path("logo_url").asText()).contains("/logo/");

        HttpResponse<String> nulled = call(writer, "PUT", BASE + "/" + id + "/branding",
                "{\"display_name\":\"New Name\",\"logo_url\":null}");
        assertThat(nulled.statusCode()).isEqualTo(200);
        assertThat(organizations.findById(id).orElseThrow().getLogoRef()).isEqualTo(ref);

        HttpResponse<String> replaced = call(writer, "PUT", BASE + "/" + id + "/branding",
                "{\"logo_url\":\"" + EXTERNAL + "\"}");
        assertThat(replaced.statusCode()).isEqualTo(200);
        assertThat(mapper.readTree(replaced.body()).path("logo_url").asText()).isEqualTo(EXTERNAL);
        Organization after = organizations.findById(id).orElseThrow();
        assertThat(after.getLogoRef()).isNull();
        assertThat(after.getLogoUrl()).isEqualTo(EXTERNAL);
        verify(s3).deleteObject(deleteOf(ref));
    }

    @Test
    void createWithALogoKeyPromotesItInTheSameTransaction() throws Exception {
        UUID writer = platformAccount(Set.of("platform.organization.write"));
        String slug = slug();
        storedPng();
        String pending = pendingKey(writer);

        HttpResponse<String> created = call(writer, "POST", BASE, createBody(slug, "\"logo_key\":\"" + pending + "\""));

        assertThat(created.statusCode()).isEqualTo(201);
        JsonNode body = mapper.readTree(created.body());
        Organization stored = organizations.findById(UUID.fromString(body.path("id").asText())).orElseThrow();
        assertThat(stored.getLogoRef()).matches("organizations/" + stored.getId() + "/logo-[0-9a-f-]{36}[.]png");
        assertThat(body.path("logo_url").asText()).startsWith("/api/users/public/organizations/" + slug + "/logo/");
        verify(s3).deleteObject(deleteOf(pending));
    }

    @Test
    void createWithAForeignOrInvalidLogoKeyCreatesNothing() throws Exception {
        UUID writer = platformAccount(Set.of("platform.organization.write"));
        String slug = slug();

        HttpResponse<String> foreign = call(writer, "POST", BASE,
                createBody(slug, "\"logo_key\":\"" + pendingKey(UUID.randomUUID()) + "\""));
        assertThat(foreign.statusCode()).isEqualTo(403);
        assertThat(organizations.findBySlugAndStatus(slug, Organization.Status.ACTIVE)).isEmpty();

        when(s3.headObject(any(HeadObjectRequest.class))).thenReturn(HeadObjectResponse.builder()
                .contentType("image/png").contentLength(3L * 1024 * 1024).build());
        HttpResponse<String> tooBig = call(writer, "POST", BASE,
                createBody(slug, "\"logo_key\":\"" + pendingKey(writer) + "\""));
        assertThat(tooBig.statusCode()).isEqualTo(400);
        assertThat(organizations.findBySlugAndStatus(slug, Organization.Status.ACTIVE)).isEmpty();
    }

    @Test
    void createWithBothAnExternalUrlAndALogoKeyIsRejected() throws Exception {
        UUID writer = platformAccount(Set.of("platform.organization.write"));
        String slug = slug();

        HttpResponse<String> response = call(writer, "POST", BASE,
                createBody(slug, "\"logo_url\":\"" + EXTERNAL + "\",\"logo_key\":\"" + pendingKey(writer) + "\""));

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(organizations.findBySlugAndStatus(slug, Organization.Status.ACTIVE)).isEmpty();
    }

    private void storedPng() {
        when(s3.headObject(any(HeadObjectRequest.class))).thenReturn(
                HeadObjectResponse.builder().contentType("image/png").contentLength(100L).build());
        when(s3.getObjectAsBytes(any(GetObjectRequest.class))).thenReturn(
                ResponseBytes.fromByteArray(GetObjectResponse.builder().build(), PNG));
    }

    private static DeleteObjectRequest deleteOf(String key) {
        return DeleteObjectRequest.builder().bucket("users-avatars").key(key).build();
    }

    private static String pendingKey(UUID actor) {
        return "pending/organizations/" + actor + "/" + UUID.randomUUID() + ".png";
    }

    private UUID createOrganization(UUID actor, String slug, String extra) throws Exception {
        HttpResponse<String> created = call(actor, "POST", BASE, createBody(slug, extra));
        assertThat(created.statusCode()).isEqualTo(201);
        return UUID.fromString(mapper.readTree(created.body()).path("id").asText());
    }

    private UUID platformAccount(Set<String> permissions) {
        User user = User.createForOrganization(null, "Test", "Account",
                "logo-" + UUID.randomUUID() + "@utn.edu.ar", "$2a$12$h", Role.ADMIN, "v1");
        user.forceStatusForTest(AccountStatus.ACTIVE);
        user.completeOnboarding(true);
        user.clearFirstLogin();
        UUID id = users.saveAndFlush(user).getId();
        for (String permission : permissions) {
            grants.saveAndFlush(UserPermissionGrant.of(id, permission, UserPermissionGrant.Effect.ALLOW, null,
                    Instant.now()));
        }
        return id;
    }

    private HttpResponse<String> call(UUID caller, String method, String path, String body)
            throws IOException, InterruptedException {
        return HttpClient.newHttpClient().send(build(caller, method, path, body).build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<byte[]> raw(UUID caller, String method, String path, String body, String... headers)
            throws IOException, InterruptedException {
        HttpRequest.Builder request = build(caller, method, path, body);
        for (int i = 0; i < headers.length; i += 2) {
            request.header(headers[i], headers[i + 1]);
        }
        return HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
    }

    private HttpRequest.Builder build(UUID caller, String method, String path, String body) {
        HttpRequest.BodyPublisher publisher = body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body);
        HttpRequest.Builder request = HttpRequest.newBuilder().uri(URI.create("http://localhost:" + port + path))
                .method(method, publisher);
        if (caller != null) {
            request.header(IdentityHeaders.PRINCIPAL_TYPE, "user").header(IdentityHeaders.USER_ID, caller.toString())
                    .header(IdentityHeaders.USER_ROLES, "ADMIN");
        }
        if (body != null) {
            request.header(HttpHeaders.CONTENT_TYPE, "application/json");
        }
        return request;
    }

    private static String createBody(String slug, String extra) {
        return "{\"slug\":\"" + slug + "\",\"name\":\"Org " + slug + "\",\"initial_admin_email\":\"admin-"
                + UUID.randomUUID() + "@utn.edu.ar\"" + (extra.isEmpty() ? "" : "," + extra) + "}";
    }

    private static String slug() {
        return "o" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
    }
}
