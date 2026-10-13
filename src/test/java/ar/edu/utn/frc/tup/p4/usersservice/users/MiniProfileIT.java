package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.IdentityHeaders;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.UserProfileDetails;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserProfileDetailsRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.GetObjectPresignRequest;
import software.amazon.awssdk.services.s3.presigner.model.PresignedGetObjectRequest;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;

/**
 * GET /api/users/profile/{id}/mini over HTTP. The reason it exists next to
 * {@code /profile/{id}}: a STUDENT is rejected there (CA2 of US #224) and must
 * be able to open someone's card here, with nothing a role could unlock.
 * RANDOM_PORT because the account gates and @PreAuthorize need the whole chain.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestPropertySource(properties = {"users.storage.access-key=test", "users.storage.secret-key=test"})
class MiniProfileIT extends AbstractIntegrationTest {

    @LocalServerPort int port;
    @Autowired UserRepository users;
    @Autowired UserProfileDetailsRepository details;
    @Autowired ObjectMapper json;
    @MockitoBean S3Client s3;
    @MockitoBean S3Presigner presigner;

    private UUID student;
    private UUID target;

    @BeforeEach
    void seed() throws Exception {
        student = persist("Cami", "Diaz", Role.STUDENT, AccountStatus.ACTIVE);
        target = persist("Ana", "Perez", Role.STUDENT, AccountStatus.ACTIVE);
        PresignedGetObjectRequest read = mock(PresignedGetObjectRequest.class);
        when(read.url()).thenReturn(URI.create("http://public:3900/b/read?sig=2").toURL());
        when(presigner.presignGetObject(any(GetObjectPresignRequest.class))).thenReturn(read);
    }

    private UUID persist(String first, String last, Role role, AccountStatus status) {
        User u = User.create(first, last, "mini-" + UUID.randomUUID() + "@utn.edu.ar", "$2a$12$h", role, "v1");
        u.setLegajo("L" + UUID.randomUUID().toString().substring(0, 12));
        u.forceStatusForTest(status);
        u.completeOnboarding(true);
        u.clearFirstLogin();
        return users.saveAndFlush(u).getId();
    }

    @Test
    void a_student_opens_the_card_of_another_account() throws Exception {
        User u = users.findById(target).orElseThrow();
        u.mirrorGithubUsername("anaperez");
        u.changeAvatar("avatars/" + target + "/" + UUID.randomUUID() + ".png");
        u.changeBanner("banners/" + target + "/" + UUID.randomUUID() + ".webp");
        users.saveAndFlush(u);
        UserProfileDetails d = UserProfileDetails.create(target);
        d.updateDetails(null, null, null, "Backend and coffee", null);
        details.saveAndFlush(d);

        HttpResponse<String> r = asPerson(student, "STUDENT", target);

        assertThat(r.statusCode()).isEqualTo(200);
        JsonNode body = json.readTree(r.body());
        assertThat(body.get("id").asText()).isEqualTo(target.toString());
        assertThat(body.get("first_names").asText()).isEqualTo("Ana");
        assertThat(body.get("last_names").asText()).isEqualTo("Perez");
        assertThat(body.get("github_username").asText()).isEqualTo("anaperez");
        assertThat(body.get("avatar_ref").asText()).startsWith("avatars/" + target);
        assertThat(body.get("avatar_url").asText()).isEqualTo("http://public:3900/b/read?sig=2");
        assertThat(body.get("banner_ref").asText()).startsWith("banners/" + target);
        assertThat(body.get("banner_url").asText()).isEqualTo("http://public:3900/b/read?sig=2");
        assertThat(body.get("description").asText()).isEqualTo("Backend and coffee");
    }

    @Test
    void the_card_carries_only_the_display_fields_whoever_asks() throws Exception {
        UUID admin = persist("Root", "Admin", Role.ADMIN, AccountStatus.ACTIVE);
        List<String> expected = List.of("id", "first_names", "last_names", "github_username", "avatar_ref",
                "avatar_url", "banner_ref", "banner_url", "description");

        for (HttpResponse<String> r : List.of(asPerson(student, "STUDENT", target),
                asPerson(admin, "ADMIN", target))) {
            assertThat(r.statusCode()).isEqualTo(200);
            List<String> names = new ArrayList<>();
            json.readTree(r.body()).fieldNames().forEachRemaining(names::add);
            // No e-mail, legajo, status or role - not even for an ADMIN.
            assertThat(names).containsExactlyInAnyOrderElementsOf(expected);
        }
    }

    @Test
    void an_account_without_banner_avatar_github_or_description_gets_nulls() throws Exception {
        HttpResponse<String> r = asPerson(student, "STUDENT", target);

        assertThat(r.statusCode()).isEqualTo(200);
        JsonNode body = json.readTree(r.body());
        for (String field : List.of("github_username", "avatar_ref", "avatar_url", "banner_ref", "banner_url",
                "description")) {
            assertThat(body.get(field).isNull()).as(field).isTrue();
        }
        assertThat(body.get("first_names").asText()).isEqualTo("Ana");
    }

    @Test
    void storage_failure_keeps_image_references_and_returns_null_urls() throws Exception {
        User u = users.findById(target).orElseThrow();
        u.changeAvatar("avatars/" + target + "/avatar.png");
        u.changeBanner("banners/" + target + "/banner.webp");
        users.saveAndFlush(u);
        reset(presigner);
        when(presigner.presignGetObject(any(GetObjectPresignRequest.class)))
                .thenThrow(SdkClientException.create("storage down"));

        HttpResponse<String> r = asPerson(student, "STUDENT", target);

        assertThat(r.statusCode()).isEqualTo(200);
        JsonNode body = json.readTree(r.body());
        assertThat(body.get("avatar_ref").asText()).startsWith("avatars/" + target);
        assertThat(body.get("banner_ref").asText()).startsWith("banners/" + target);
        assertThat(body.get("avatar_url").isNull()).isTrue();
        assertThat(body.get("banner_url").isNull()).isTrue();
    }

    @Test
    void a_missing_a_deactivated_and_a_not_yet_active_account_answer_the_same_404() throws Exception {
        User gone = users.findById(persist("Gus", "Gone", Role.STUDENT, AccountStatus.ACTIVE)).orElseThrow();
        gone.deactivate();
        users.saveAndFlush(gone);
        UUID pending = persist("Pia", "Pending", Role.STUDENT, AccountStatus.PENDING_COURSE);

        List<HttpResponse<String>> answers = List.of(asPerson(student, "STUDENT", UUID.randomUUID()),
                asPerson(student, "STUDENT", gone.getId()), asPerson(student, "STUDENT", pending));

        for (HttpResponse<String> r : answers) {
            assertThat(r.statusCode()).isEqualTo(404);
            assertThat(r.headers().firstValue("Content-Type").orElse("")).startsWith("application/problem+json");
            assertThat(json.readTree(r.body()).get("type").asText()).endsWith("/errors/route-not-found");
        }
        // Same problem body for the three: the response must not say which one it was.
        assertThat(answers.stream().map(r -> r.body().replaceAll("\"(instance|detail)\":\"[^\"]*\"", "")).distinct())
                .hasSize(1);
    }

    @Test
    void a_service_with_the_profile_scope_reads_the_card_and_one_without_it_gets_403() throws Exception {
        HttpResponse<String> allowed = asService("users.profile.read", target);
        HttpResponse<String> denied = asService("something.else", target);

        assertThat(allowed.statusCode()).isEqualTo(200);
        assertThat(denied.statusCode()).isEqualTo(403);
        assertThat(denied.body()).contains("/errors/access-denied");
    }

    @Test
    void the_full_profile_endpoint_stays_closed_to_a_student() throws Exception {
        HttpResponse<String> r = HttpClient.newHttpClient().send(
                HttpRequest.newBuilder().uri(URI.create("http://localhost:" + port + "/api/users/profile/" + target))
                        .header(IdentityHeaders.PRINCIPAL_TYPE, "user")
                        .header(IdentityHeaders.USER_ID, student.toString())
                        .header(IdentityHeaders.USER_ROLES, "STUDENT").GET().build(),
                HttpResponse.BodyHandlers.ofString());

        assertThat(r.statusCode()).isEqualTo(403);
    }

    private HttpResponse<String> asPerson(UUID caller, String role, UUID id) throws IOException, InterruptedException {
        return send(HttpRequest.newBuilder()
                .header(IdentityHeaders.PRINCIPAL_TYPE, "user")
                .header(IdentityHeaders.USER_ID, caller.toString())
                .header(IdentityHeaders.USER_ROLES, role), id);
    }

    private HttpResponse<String> asService(String scopes, UUID id) throws IOException, InterruptedException {
        return send(HttpRequest.newBuilder()
                .header(IdentityHeaders.PRINCIPAL_TYPE, "service")
                .header(IdentityHeaders.SERVICE_ID, "courses-service")
                .header(IdentityHeaders.SERVICE_SCOPES, scopes), id);
    }

    private HttpResponse<String> send(HttpRequest.Builder builder, UUID id) throws IOException, InterruptedException {
        return HttpClient.newHttpClient().send(
                builder.uri(URI.create("http://localhost:" + port + "/api/users/profile/" + id + "/mini"))
                        .GET().build(),
                HttpResponse.BodyHandlers.ofString());
    }
}
