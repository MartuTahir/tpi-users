package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.config.ScopeCatalog;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.IdentityHeaders;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserProfileDetailsRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.PublicRefCodec;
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

    private static final UUID TUP_ID = UUID.fromString("00000000-0000-4000-8000-000000000001");

    @LocalServerPort int port;
    @Autowired UserRepository users;
    @Autowired OrganizationRepository organizations;
    @Autowired UserProfileDetailsRepository details;
    @Autowired ObjectMapper json;
    @Autowired ScopeCatalog scopeCatalog;
    @Autowired PublicRefCodec publicRefs;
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
        return persist(TUP_ID, first, last, role, status);
    }

    private UUID persist(UUID organizationId, String first, String last, Role role, AccountStatus status) {
        User u = User.createForOrganization(organizationId, first, last,
                "mini-" + UUID.randomUUID() + "@utn.edu.ar", "$2a$12$h", role, "v1");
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
        details.saveAndFlush(UserProfileDetailsFixtures.complete(target));

        HttpResponse<String> r = asPerson(student, "STUDENT", target);

        assertThat(r.statusCode()).isEqualTo(200);
        JsonNode body = json.readTree(r.body());
        assertThat(body.get("id").asText()).isEqualTo(target.toString());
        assertThat(body.get("first_names").asText()).isEqualTo("Ana");
        assertThat(body.get("last_names").asText()).isEqualTo("Perez");
        assertThat(body.get("github_username").asText()).isEqualTo("anaperez");
        assertThat(body.get("avatar_url").asText()).isEqualTo("http://public:3900/b/read?sig=2");
        assertThat(body.get("banner_url").asText()).isEqualTo("http://public:3900/b/read?sig=2");
        assertThat(body.get("description").asText()).isEqualTo("Backend and coffee");
        assertThat(body.get("country").asText()).isEqualTo("AR");
        assertThat(body.get("city").asText()).isEqualTo("Cordoba");
        assertThat(body.get("time_zone").asText()).isEqualTo("America/Argentina/Cordoba");
        assertThat(body.get("workplace").asText()).isEqualTo("Techforb");
        assertThat(body.get("social_links")).hasSize(2);
        assertThat(body.get("social_links").get(0).asText()).isEqualTo("https://www.linkedin.com/in/anaperez");
    }

    @Test
    void the_card_opens_by_the_public_ref_and_by_the_id_alike() throws Exception {
        HttpResponse<String> byRef = asPersonByRef(student, "STUDENT", publicRefs.encode(target));
        HttpResponse<String> byId = asPerson(student, "STUDENT", target);

        assertThat(byRef.statusCode()).isEqualTo(200);
        JsonNode card = json.readTree(byRef.body());
        assertThat(card.get("id").asText()).isEqualTo(target.toString());
        assertThat(card.get("public_ref").asText()).isEqualTo(publicRefs.encode(target)).hasSize(22);
        assertThat(byRef.body()).isEqualTo(byId.body());
    }

    @Test
    void a_reference_that_stands_for_no_account_answers_the_same_404_as_a_missing_id() throws Exception {
        List<HttpResponse<String>> answers = List.of(
                asPerson(student, "STUDENT", UUID.randomUUID()),
                asPersonByRef(student, "STUDENT", publicRefs.encode(UUID.randomUUID())),
                asPersonByRef(student, "STUDENT", "AAAAAAAAAAAAAAAAAAAAAA"),
                asPersonByRef(student, "STUDENT", "not-a-reference"));

        for (HttpResponse<String> r : answers) {
            assertThat(r.statusCode()).isEqualTo(404);
            assertThat(json.readTree(r.body()).get("type").asText()).endsWith("/errors/route-not-found");
        }
    }

    @Test
    void the_card_carries_only_the_display_fields_whoever_asks() throws Exception {
        UUID admin = persist("Root", "Admin", Role.ADMIN, AccountStatus.ACTIVE);
        // The e-mail flag is on, so a leak would show up as an extra key.
        details.saveAndFlush(UserProfileDetailsFixtures.complete(target));
        List<String> expected = List.of("id", "public_ref", "first_names", "last_names", "github_username",
                "avatar_url", "banner_url", "description", "country", "city", "time_zone",
                "workplace", "social_links");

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
        for (String field : List.of("github_username", "avatar_url", "banner_url", "description",
                "country", "city", "time_zone", "workplace")) {
            assertThat(body.get(field).isNull()).as(field).isTrue();
        }
        assertThat(body.get("social_links").isArray()).isTrue();
        assertThat(body.get("social_links")).isEmpty();
        assertThat(body.get("first_names").asText()).isEqualTo("Ana");
    }

    @Test
    void storage_failure_returns_null_urls_without_exposing_image_references() throws Exception {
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
        assertThat(body.has("avatar_ref")).isFalse();
        assertThat(body.has("banner_ref")).isFalse();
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
        // Request-specific fields are removed so all cross-organization misses remain indistinguishable.
        assertThat(answers.stream().map(r -> r.body()
                .replaceAll("\"(instance|detail|timestamp)\":\"[^\"]*\"", "")).distinct())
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
    void batch_mini_profiles_accept_a_person_and_a_service_with_the_dedicated_scope() throws Exception {
        User user = users.findById(target).orElseThrow();
        user.mirrorGithubUsername("anaperez");
        user.changeAvatar("avatars/" + target + "/avatar.png");
        users.saveAndFlush(user);

        HttpResponse<String> person = postAsPerson(student, idsBody(List.of(target)));
        HttpResponse<String> service = postAsService("users.profile.mini.read", idsBody(List.of(target)));
        HttpResponse<String> denied = postAsService("users.profile.read", idsBody(List.of(target)));

        assertThat(person.statusCode()).isEqualTo(200);
        assertThat(service.statusCode()).isEqualTo(200);
        assertProblem(denied, 403, "access-denied");
        assertThat(scopeCatalog.audienceFor("users.profile.mini.read")).isEqualTo("users-service");
    }

    @Test
    void batch_mini_profiles_only_find_accounts_of_the_callers_organization() throws Exception {
        Organization other = organizations.saveAndFlush(
                Organization.create("mini-org-" + UUID.randomUUID().toString().substring(0, 8), "Mini B"));
        UUID foreign = persist(other.getId(), "Bea", "Otra", Role.STUDENT, AccountStatus.ACTIVE);
        UUID foreignCaller = persist(other.getId(), "Leo", "Otra", Role.STUDENT, AccountStatus.ACTIVE);
        String body = idsBody(List.of(target, foreign));

        JsonNode tupPerson = json.readTree(postAsPerson(student, body).body());
        JsonNode otherPerson = json.readTree(postAsPerson(foreignCaller, other.getId(), body).body());
        JsonNode tupService = json.readTree(postAsService("users.profile.mini.read", body).body());
        HttpResponse<String> assertedService =
                postAsService("users.profile.mini.read", "?organization_id=" + other.getId(), body);
        HttpResponse<String> wrongContext = postAsPerson(foreignCaller, TUP_ID, body);

        assertThat(tupPerson.get(0).get("found").asBoolean()).isTrue();
        assertThat(tupPerson.get(1).get("found").asBoolean()).isFalse();
        assertThat(fields(tupPerson.get(1))).containsExactlyInAnyOrder("id", "found");
        assertThat(otherPerson.get(0).get("found").asBoolean()).isFalse();
        assertThat(otherPerson.get(1).get("found").asBoolean()).isTrue();
        assertThat(tupService.get(0).get("found").asBoolean()).isTrue();
        assertThat(tupService.get(1).get("found").asBoolean()).isFalse();
        assertThat(assertedService.statusCode()).isEqualTo(200);
        JsonNode asserted = json.readTree(assertedService.body());
        assertThat(asserted.get(0).get("found").asBoolean()).isFalse();
        assertThat(asserted.get(1).get("found").asBoolean()).isTrue();
        assertProblem(wrongContext, 404, "route-not-found");
    }

    @Test
    void batch_mini_profiles_from_a_service_without_organization_are_rejected_not_scoped_to_tup() throws Exception {
        assertProblem(postAsService("users.profile.mini.read", "", idsBody(List.of(target))), 403,
                "organization-required");
    }

    @Test
    void the_single_card_from_a_service_without_organization_is_rejected_not_scoped_to_tup() throws Exception {
        HttpResponse<String> response = send(HttpRequest.newBuilder()
                .header(IdentityHeaders.PRINCIPAL_TYPE, "service")
                .header(IdentityHeaders.SERVICE_ID, "courses-service")
                .header(IdentityHeaders.SERVICE_SCOPES, "users.profile.read"), target);

        assertProblem(response, 403, "organization-required");
    }

    @Test
    void the_batch_scope_alone_opens_neither_the_single_card_nor_the_full_profile() throws Exception {
        HttpResponse<String> singleCard = asService("users.profile.mini.read", target);
        HttpResponse<String> fullProfile = HttpClient.newHttpClient().send(HttpRequest.newBuilder()
                .header(IdentityHeaders.PRINCIPAL_TYPE, "service")
                .header(IdentityHeaders.SERVICE_ID, "courses-service")
                .header(IdentityHeaders.ORGANIZATION_ID, TUP_ID.toString())
                .header(IdentityHeaders.SERVICE_SCOPES, "users.profile.mini.read")
                .uri(URI.create("http://localhost:" + port + "/api/users/profile/" + target))
                .GET().build(), HttpResponse.BodyHandlers.ofString());

        assertProblem(singleCard, 403, "access-denied");
        assertProblem(fullProfile, 403, "access-denied");
    }

    @Test
    void batch_response_has_exact_found_and_not_found_shapes_and_hides_inactive_accounts() throws Exception {
        User user = users.findById(target).orElseThrow();
        user.mirrorGithubUsername("anaperez");
        user.changeAvatar("avatars/" + target + "/avatar.png");
        users.saveAndFlush(user);
        UUID noImages = persist("No", "Image", Role.STUDENT, AccountStatus.ACTIVE);
        UUID pending = persist("Pia", "Pending", Role.STUDENT, AccountStatus.PENDING_EMAIL);
        User deleted = users.findById(persist("Gus", "Gone", Role.STUDENT, AccountStatus.ACTIVE)).orElseThrow();
        deleted.deactivate();
        users.saveAndFlush(deleted);
        UUID missing = UUID.randomUUID();

        HttpResponse<String> response = postAsPerson(student,
                idsBody(List.of(target, missing, pending, deleted.getId(), noImages)));

        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode rows = json.readTree(response.body());
        assertThat(rows).hasSize(5);
        assertThat(rows.get(0).get("id").asText()).isEqualTo(target.toString());
        assertThat(rows.get(0).get("found").asBoolean()).isTrue();
        assertThat(fields(rows.get(0))).containsExactlyInAnyOrder("id", "found", "first_names", "last_names",
                "github_username", "avatar_url");
        assertThat(rows.get(0).get("github_username").asText()).isEqualTo("anaperez");
        assertThat(rows.get(0).get("avatar_url").asText()).isEqualTo("http://public:3900/b/read?sig=2");

        for (int index : List.of(1, 2, 3)) {
            JsonNode row = rows.get(index);
            assertThat(row.get("found").asBoolean()).isFalse();
            assertThat(fields(row)).containsExactlyInAnyOrder("id", "found");
        }
        assertThat(rows.get(1).get("id").asText()).isEqualTo(missing.toString());
        assertThat(rows.get(2).get("id").asText()).isEqualTo(pending.toString());
        assertThat(rows.get(3).get("id").asText()).isEqualTo(deleted.getId().toString());
        assertThat(rows.get(4).get("id").asText()).isEqualTo(noImages.toString());
        assertThat(rows.get(4).get("found").asBoolean()).isTrue();
        assertThat(fields(rows.get(4))).containsExactlyInAnyOrder("id", "found", "first_names", "last_names",
                "github_username", "avatar_url");
        assertThat(rows.get(4).get("github_username").isNull()).isTrue();
        assertThat(rows.get(4).get("avatar_url").isNull()).isTrue();
    }

    @Test
    void batch_accepts_two_hundred_ids_and_rejects_invalid_lists_as_problem_json() throws Exception {
        List<UUID> twoHundred = java.util.stream.IntStream.range(0, 200)
                .mapToObj(index -> UUID.randomUUID()).toList();
        HttpResponse<String> success = postAsService("users.profile.mini.read", idsBody(twoHundred));

        assertThat(success.statusCode()).isEqualTo(200);
        assertThat(json.readTree(success.body())).hasSize(200);
        assertProblem(postAsService("users.profile.mini.read", idsBody(java.util.stream.IntStream.range(0, 201)
                .mapToObj(index -> UUID.randomUUID()).toList())), 400, "validation");
        assertProblem(postAsService("users.profile.mini.read", "{\"user_ids\":[]}"), 400, "validation");
        assertProblem(postAsService("users.profile.mini.read", "{\"user_ids\":[null]}"), 400, "validation");
        assertProblem(postAsService("users.profile.mini.read", "{\"user_ids\":[\"not-a-uuid\"]}"),
                400, "validation");
        assertProblem(postAsService("users.profile.mini.read", "{\"user_ids\": "), 400, "validation");
    }

    @Test
    void batch_post_and_single_profile_get_routes_do_not_collide() throws Exception {
        HttpResponse<String> get = asPerson(student, "STUDENT", target);
        HttpResponse<String> post = postAsPerson(student, idsBody(List.of(target)));

        assertThat(get.statusCode()).isEqualTo(200);
        assertThat(json.readTree(get.body()).get("id").asText()).isEqualTo(target.toString());
        assertThat(post.statusCode()).isEqualTo(200);
        assertThat(json.readTree(post.body()).isArray()).isTrue();
    }

    @Test
    void the_full_profile_endpoint_stays_closed_to_a_student() throws Exception {
        HttpResponse<String> r = HttpClient.newHttpClient().send(
                HttpRequest.newBuilder().uri(URI.create("http://localhost:" + port + "/api/users/profile/" + target))
                        .header(IdentityHeaders.PRINCIPAL_TYPE, "user")
                        .header(IdentityHeaders.USER_ID, student.toString())
                        .header(IdentityHeaders.ORGANIZATION_ID, TUP_ID.toString())
                        .header(IdentityHeaders.USER_ROLES, "STUDENT").GET().build(),
                HttpResponse.BodyHandlers.ofString());

        assertThat(r.statusCode()).isEqualTo(403);
    }

    private HttpResponse<String> asPerson(UUID caller, String role, UUID id) throws IOException, InterruptedException {
        return send(HttpRequest.newBuilder()
                .header(IdentityHeaders.PRINCIPAL_TYPE, "user")
                .header(IdentityHeaders.USER_ID, caller.toString())
                .header(IdentityHeaders.ORGANIZATION_ID, TUP_ID.toString())
                .header(IdentityHeaders.USER_ROLES, role), id);
    }

    private HttpResponse<String> asPersonByRef(UUID caller, String role, String ref) throws IOException, InterruptedException {
        return send(HttpRequest.newBuilder()
                .header(IdentityHeaders.PRINCIPAL_TYPE, "user")
                .header(IdentityHeaders.USER_ID, caller.toString())
                .header(IdentityHeaders.ORGANIZATION_ID, TUP_ID.toString())
                .header(IdentityHeaders.USER_ROLES, role), ref);
    }

    private HttpResponse<String> asService(String scopes, UUID id) throws IOException, InterruptedException {
        return send(HttpRequest.newBuilder()
                .header(IdentityHeaders.PRINCIPAL_TYPE, "service")
                .header(IdentityHeaders.SERVICE_ID, "courses-service")
                .header(IdentityHeaders.ORGANIZATION_ID, TUP_ID.toString())
                .header(IdentityHeaders.SERVICE_SCOPES, scopes), id);
    }

    private HttpResponse<String> send(HttpRequest.Builder builder, Object id) throws IOException, InterruptedException {
        return HttpClient.newHttpClient().send(
                builder.uri(URI.create("http://localhost:" + port + "/api/users/profile/" + id + "/mini"))
                .GET().build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> postAsPerson(UUID caller, String body) throws IOException, InterruptedException {
        return postAsPerson(caller, TUP_ID, body);
    }

    // The gateway always injects the person's organization context.
    private HttpResponse<String> postAsPerson(UUID caller, UUID organizationId, String body)
            throws IOException, InterruptedException {
        return sendPost(HttpRequest.newBuilder()
                .header(IdentityHeaders.PRINCIPAL_TYPE, "user")
                .header(IdentityHeaders.USER_ID, caller.toString())
                .header(IdentityHeaders.ORGANIZATION_ID, organizationId.toString())
                .header(IdentityHeaders.USER_ROLES, "STUDENT"), "", body);
    }

    private HttpResponse<String> postAsService(String scopes, String body) throws IOException, InterruptedException {
        return postAsService(scopes, "?organization_id=" + TUP_ID, body);
    }

    private HttpResponse<String> postAsService(String scopes, String query, String body)
            throws IOException, InterruptedException {
        // The signed header carries the organization the query asserts; no query means no organization at all.
        HttpRequest.Builder builder = HttpRequest.newBuilder()
                .header(IdentityHeaders.PRINCIPAL_TYPE, "service")
                .header(IdentityHeaders.SERVICE_ID, "courses-service")
                .header(IdentityHeaders.SERVICE_SCOPES, scopes);
        if (query.startsWith("?organization_id=")) {
            builder.header(IdentityHeaders.ORGANIZATION_ID, query.substring("?organization_id=".length()));
        }
        return sendPost(builder, query, body);
    }

    private HttpResponse<String> sendPost(HttpRequest.Builder builder, String query, String body)
            throws IOException, InterruptedException {
        return HttpClient.newHttpClient().send(
                builder.uri(URI.create("http://localhost:" + port + "/api/users/profile/mini/by-ids" + query))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(body)).build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private String idsBody(List<UUID> ids) {
        return "{\"user_ids\":[" + ids.stream().map(id -> "\"" + id + "\"")
                .collect(java.util.stream.Collectors.joining(",")) + "]}";
    }

    private List<String> fields(JsonNode object) {
        List<String> names = new ArrayList<>();
        object.fieldNames().forEachRemaining(names::add);
        return names;
    }

    private void assertProblem(HttpResponse<String> response, int status, String typeSuffix) throws IOException {
        assertThat(response.statusCode()).isEqualTo(status);
        assertThat(response.headers().firstValue("Content-Type").orElse(""))
                .startsWith("application/problem+json");
        assertThat(json.readTree(response.body()).get("type").asText()).endsWith("/" + typeSuffix);
    }
}
