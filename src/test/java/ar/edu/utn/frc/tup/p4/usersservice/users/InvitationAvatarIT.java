package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.support.FakeBackoffice;
import org.springframework.context.annotation.Import;
import ar.edu.utn.frc.tup.p4.usersservice.users.invitations.InvitationTokenSpec;
import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.TokenHashing;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.InvitationRegisterRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.invitations.InvitationFlowService;
import ar.edu.utn.frc.tup.p4.usersservice.users.invitations.InvitationKind;
import ar.edu.utn.frc.tup.p4.usersservice.users.invitations.InvitationTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.TermsVersionStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.TermsVersionRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import software.amazon.awssdk.core.ResponseBytes;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.CopyObjectRequest;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.PresignedPutObjectRequest;
import software.amazon.awssdk.services.s3.presigner.model.PutObjectPresignRequest;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * P-C acceptance for the invitation photo: the presigned URL is bound to the
 * token hash, the key of another token is 403, registration promotes the
 * pending object to {@code avatars/{userId}/} and a rolled-back registration
 * deletes the promoted object.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestPropertySource(properties = {"users.storage.access-key=test", "users.storage.secret-key=test"})
@Import(FakeBackoffice.Config.class)
class InvitationAvatarIT extends AbstractIntegrationTest {

    private static final java.util.UUID TUP_ID = java.util.UUID.fromString("00000000-0000-4000-8000-000000000001");

    private static final String BASE = "/api/users/public/invitations";
    private static final String PASSWORD = "Invitacion2026!";

    @LocalServerPort int port;
    @Autowired InvitationTokenService tokens;
    @Autowired InvitationFlowService flow;
    @Autowired TermsVersionRepository terms;
    @Autowired UserRepository repo;
    @Autowired OrganizationRepository organizations;
    @Autowired PlatformTransactionManager transactions;
    @Autowired ObjectMapper mapper;
    @MockitoBean S3Client s3;
    @MockitoBean S3Presigner presigner;

    private String uniqueEmail(String prefix) {
        return prefix + "-" + UUID.randomUUID() + "@frc.utn.edu.ar";
    }

    private Organization tup() {
        return organizations.findBySlugAndStatus("tup", Organization.Status.ACTIVE).orElseThrow();
    }

    private String issue(String email) {
        return tokens.issueOrReuse(new InvitationTokenSpec(UUID.randomUUID(), email, UUID.randomUUID(), InvitationKind.NEW,
                "Programacion IV", Duration.ofHours(72), false, TUP_ID)).secret();
    }

    private HttpResponse<String> post(String path, String body) throws Exception {
        return HttpClient.newHttpClient().send(HttpRequest.newBuilder()
                        .uri(URI.create("http://localhost:" + port + path))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(body))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private void presigned() throws Exception {
        PresignedPutObjectRequest signed = mock(PresignedPutObjectRequest.class);
        when(signed.url()).thenReturn(URI.create("http://public:3900/b/k?sig=1").toURL());
        when(signed.expiration()).thenReturn(Instant.now().plusSeconds(300));
        when(presigner.presignPutObject(any(PutObjectPresignRequest.class))).thenReturn(signed);
    }

    private JsonNode upload(String token) throws Exception {
        presigned();
        String body = "{\"token\":\"" + token + "\",\"content_type\":\"image/png\",\"size\":2048,"
                + "\"organization_slug\":\"tup\"}";
        HttpResponse<String> response = post(BASE + "/avatar-upload", body);
        assertThat(response.statusCode()).isEqualTo(200);
        return mapper.readTree(response.body());
    }

    private void headIsPng(long size) {
        when(s3.headObject(any(HeadObjectRequest.class))).thenReturn(
                HeadObjectResponse.builder().contentType("image/png").contentLength(size).build());
        // The promoted copy is sniffed: a real PNG signature, not the declared type, passes.
        when(s3.getObjectAsBytes(any(GetObjectRequest.class))).thenReturn(ResponseBytes.fromByteArray(
                GetObjectResponse.builder().build(), new byte[] {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A}));
    }

    /** Reads the live version dynamically; see RegistrationIT for why. */
    private String currentTermsVersion() {
        return terms.findByStatusAndDeletedAtIsNull(TermsVersionStatus.ACTIVE).orElseThrow().getVersionCode();
    }

    private String registerBody(String token, String legajo, String avatarKey) {
        return """
               {"token":"%s","first_names":"Ana","last_names":"Perez","legajo":"%s",
                "password":"%s","terms_version":"%s","avatar_key":"%s","organization_slug":"tup"}
               """.formatted(token, legajo, PASSWORD, currentTermsVersion(), avatarKey);
    }

    private String uniqueLegajo() {
        return "L" + UUID.randomUUID().toString().substring(0, 10);
    }

    @Test
    void the_upload_url_is_bound_to_the_token_hash() throws Exception {
        String token = issue(uniqueEmail("avatar-upload"));

        JsonNode body = upload(token);

        String hash = TokenHashing.sha256Base64Url(token);
        assertThat(body.get("key").asText())
                .matches("pending/invitation/" + java.util.regex.Pattern.quote(hash) + "/[0-9a-f-]{36}\\.png");
        assertThat(body.get("url").asText()).isEqualTo("http://public:3900/b/k?sig=1");
        assertThat(body.get("expires_at").asText()).isNotBlank();
    }

    @Test
    void register_promotes_the_upload_and_saves_it_on_the_account() throws Exception {
        String email = uniqueEmail("avatar-promote");
        String token = issue(email);
        String pendingKey = upload(token).get("key").asText();
        headIsPng(2048);

        HttpResponse<String> response = post(BASE + "/register", registerBody(token, uniqueLegajo(), pendingKey));

        assertThat(response.statusCode()).isEqualTo(200);
        User created = repo.findByOrganizationIdAndEmailIn(tup().getId(), List.of(email)).stream().findFirst().orElseThrow();
        assertThat(created.getAvatarRef()).matches("avatars/" + created.getId() + "/[0-9a-f-]{36}\\.png");
        verify(s3).copyObject(argThat((CopyObjectRequest request) ->
                pendingKey.equals(request.sourceKey())
                        && created.getAvatarRef().equals(request.destinationKey())));
        verify(s3).deleteObject(argThat((DeleteObjectRequest request) ->
                pendingKey.equals(request.key())));
    }

    @Test
    void a_key_of_another_token_is_403() throws Exception {
        String foreignToken = issue(uniqueEmail("avatar-foreign"));
        String foreignKey = upload(foreignToken).get("key").asText();
        String email = uniqueEmail("avatar-victim");
        String token = issue(email);
        headIsPng(2048);

        HttpResponse<String> response = post(BASE + "/register", registerBody(token, uniqueLegajo(), foreignKey));

        assertThat(response.statusCode()).isEqualTo(403);
        assertThat(response.body()).contains("/errors/access-denied");
        assertThat(repo.findByOrganizationIdAndEmailIn(tup().getId(), List.of(email))).isEmpty();
    }

    @Test
    void a_rolled_back_registration_deletes_the_promoted_object() throws Exception {
        String email = uniqueEmail("avatar-rollback");
        String token = issue(email);
        String pendingKey = upload(token).get("key").asText();
        headIsPng(2048);
        InvitationRegisterRequest request = new InvitationRegisterRequest(token, "Ana", "Perez",
                uniqueLegajo(), PASSWORD, currentTermsVersion(), pendingKey, "tup");

        assertThatThrownBy(() -> new TransactionTemplate(transactions).executeWithoutResult(status -> {
            flow.register(request, tup().getId());
            throw new IllegalStateException("forced failure after the promotion");
        })).isInstanceOf(IllegalStateException.class);

        assertThat(repo.findByOrganizationIdAndEmailIn(tup().getId(), List.of(email))).isEmpty();
        verify(s3).deleteObject(argThat((DeleteObjectRequest request1) ->
                request1.key().startsWith("avatars/")));
    }
}
