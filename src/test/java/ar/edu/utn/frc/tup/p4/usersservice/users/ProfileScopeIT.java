package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.support.FakeBackoffice;
import org.springframework.context.annotation.Import;
import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.IdentityHeaders;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.PublicRefCodec;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The scope of a service token is validated when it is issued, signed into the
 * token, checked against the destination by the gateway's ServiceAudienceFilter
 * and turned into a GrantedAuthority by GatewayIdentityFilter — and until now
 * NO endpoint ever read it. {@code grep hasAuthority src/main} returned nothing.
 *
 * <p>That was harmless only by accident: ScopeCatalog has exactly one issuable
 * scope, so every service token in existence carried the one this endpoint
 * wants. The check has to exist BEFORE the second scope does, not after.
 *
 * <p>RANDOM_PORT and a real socket, like SessionCookieIT: @PreAuthorize needs
 * the whole filter chain, and what is under test is precisely what the identity
 * headers produce in the SecurityContext.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(FakeBackoffice.Config.class)
class ProfileScopeIT extends AbstractIntegrationTest {

    @Autowired ar.edu.utn.frc.tup.p4.usersservice.users.permissions.FactoryPackSeeder packSeeder;
    @Autowired ar.edu.utn.frc.tup.p4.usersservice.users.permissions.InitialPackAssignment initialPacks;

    /** Gives the saved account the factory pack of its role, as account creation does. */
    private User withPack(User saved) {
        packSeeder.seed();
        initialPacks.forRole(saved.getId(), saved.getRole());
        return saved;
    }

    private static final UUID TUP_ID = UUID.fromString("00000000-0000-4000-8000-000000000001");

    @LocalServerPort int port;
    @Autowired UserRepository repo;
    @Autowired ObjectMapper objectMapper;
    @Autowired PublicRefCodec publicRefs;

    private UUID target;
    private UUID caller;
    private UUID professor;

    private UUID student;

    @BeforeEach
    void seedUsers() {
        target = persistActive("Ana", "Perez", "anaperez", Role.STUDENT);
        // A REAL caller: AccountGateInterceptor looks the person up by
        // X-User-Id on every authenticated request, so an invented UUID gets
        // invalid-credentials and the test would measure the gate, not the scope.
        // ADMIN: the full profile needs users.full-profile.read, which only the ADMIN pack holds. A
        // PROFESSOR or a STUDENT caller would make this fixture measure that rule instead of the scope.
        caller = persistActive("Beto", "Quiroga", "betoq", Role.ADMIN);
        professor = persistActive("Dani", "Lopez", "danil", Role.PROFESSOR);
        student = persistActive("Cami", "Diaz", "camid", Role.STUDENT);
    }

    private UUID persistActive(String firstNames, String lastNames, String github, Role role) {
        User u = User.createForOrganization(TUP_ID, firstNames, lastNames,
                "scope-" + UUID.randomUUID() + "@utn.edu.ar", "$2a$12$h", role, "v1");
        u.setLegajo("L" + UUID.randomUUID().toString().substring(0, 12));
        u.forceStatusForTest(AccountStatus.ACTIVE);
        u.completeOnboarding(true);
        u.clearFirstLogin();
        u.mirrorGithubUsername(github);
        return withPack(repo.saveAndFlush(u)).getId();
    }

    private HttpResponse<String> asService(String scopes) throws IOException, InterruptedException {
        return send(HttpRequest.newBuilder()
                .header(IdentityHeaders.PRINCIPAL_TYPE, "service")
                .header(IdentityHeaders.ORGANIZATION_ID, TUP_ID.toString())
                .header(IdentityHeaders.SERVICE_ID, "courses-service")
                .header(IdentityHeaders.SERVICE_SCOPES, scopes));
    }

    private JsonNode serviceProfile(String scopes) throws IOException, InterruptedException {
        HttpResponse<String> response = asService(scopes);
        assertThat(response.statusCode()).isEqualTo(200);
        return objectMapper.readTree(response.body());
    }

    private HttpResponse<String> asPerson() throws IOException, InterruptedException {
        return send(HttpRequest.newBuilder()
                .header(IdentityHeaders.PRINCIPAL_TYPE, "user")
                .header(IdentityHeaders.USER_ID, caller.toString())
                .header(IdentityHeaders.ORGANIZATION_ID, TUP_ID.toString())
                .header(IdentityHeaders.USER_ROLES, "ADMIN"));
    }

    private HttpResponse<String> asStudent() throws IOException, InterruptedException {
        return send(HttpRequest.newBuilder()
                .header(IdentityHeaders.PRINCIPAL_TYPE, "user")
                .header(IdentityHeaders.USER_ID, student.toString())
                .header(IdentityHeaders.ORGANIZATION_ID, TUP_ID.toString())
                .header(IdentityHeaders.USER_ROLES, "STUDENT"));
    }

    private HttpResponse<String> send(HttpRequest.Builder builder)
            throws IOException, InterruptedException {
        return send(builder, target.toString());
    }

    private HttpResponse<String> send(HttpRequest.Builder builder, String idOrRef)
            throws IOException, InterruptedException {
        return HttpClient.newHttpClient().send(
                builder.uri(URI.create("http://localhost:" + port + "/api/users/profile/" + idOrRef))
                        .GET().build(),
                HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void a_service_token_WITH_the_scope_reads_the_profile() throws Exception {
        assertThat(asService("MS,users.profile.read").statusCode()).isEqualTo(200);
    }

    @Test
    void a_service_with_both_scopes_gets_only_the_legajo_in_addition_to_the_base_profile() throws Exception {
        JsonNode body = serviceProfile("MS,users.profile.read,users.legajo.read");

        assertThat(body.get("legajo").asText()).isEqualTo(repo.findById(target).orElseThrow().getLegajo());
        assertThat(body.get("email").isNull()).isTrue();
        assertThat(body.get("account_status").isNull()).isTrue();
        assertThat(body.get("role").isNull()).isTrue();
        assertThat(body.get("created_at").isNull()).isTrue();
    }

    @Test
    void a_service_with_only_the_profile_scope_does_not_get_the_legajo() throws Exception {
        JsonNode body = serviceProfile("MS,users.profile.read");

        assertThat(body.get("legajo").isNull()).isTrue();
        assertThat(body.get("email").isNull()).isTrue();
        assertThat(body.get("account_status").isNull()).isTrue();
        assertThat(body.get("role").isNull()).isTrue();
        assertThat(body.get("created_at").isNull()).isTrue();
    }

    /**
     * ADMIN is the only caller that sees {@code role} and {@code created_at}; the
     * timestamp is serialized as ISO-8601 text, never as a numeric epoch.
     */
    @Test
    void an_ADMIN_sees_role_and_created_at_as_ISO_text() throws Exception {
        UUID admin = persistActive("Ada", "Root", "adaroot", Role.ADMIN);

        HttpResponse<String> response = send(HttpRequest.newBuilder()
                .header(IdentityHeaders.PRINCIPAL_TYPE, "user")
                .header(IdentityHeaders.ORGANIZATION_ID, TUP_ID.toString())
                .header(IdentityHeaders.USER_ID, admin.toString())
                .header(IdentityHeaders.USER_ROLES, "ADMIN"));

        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode body = objectMapper.readTree(response.body());
        assertThat(body.get("role").asText()).isEqualTo("STUDENT");
        assertThat(body.get("created_at").isTextual()).isTrue();
        // DATETIME(6) keeps microseconds: compare at that precision so a dropped nanosecond is not a failure.
        assertThat(Instant.parse(body.get("created_at").asText()).truncatedTo(ChronoUnit.MICROS))
                .isEqualTo(repo.findById(target).orElseThrow().getCreatedAt().truncatedTo(ChronoUnit.MICROS));
    }

    /**
     * The full profile is for a holder of {@code users.full-profile.read}, which only the ADMIN pack has. A
     * PROFESSOR reads the students of a cohort they teach through {@code GET /profile/{id}/cohorts/{cohortId}}.
     */
    @Test
    void a_PROFESSOR_over_HTTP_is_denied_the_full_profile() throws Exception {
        HttpResponse<String> response = send(HttpRequest.newBuilder()
                .header(IdentityHeaders.PRINCIPAL_TYPE, "user")
                .header(IdentityHeaders.ORGANIZATION_ID, TUP_ID.toString())
                .header(IdentityHeaders.USER_ID, professor.toString())
                .header(IdentityHeaders.USER_ROLES, "PROFESSOR"));

        assertThat(response.statusCode()).isEqualTo(403);
        assertThat(response.body()).contains("access-denied");
    }

    @Test
    void a_service_token_WITHOUT_the_profile_scope_is_denied_even_with_the_legajo_scope() throws Exception {
        HttpResponse<String> response = asService("MS,users.legajo.read");

        assertThat(response.statusCode()).isEqualTo(403);
        assertThat(response.body()).contains("access-denied");
        assertThat(response.headers().firstValue("Content-Type").orElse(""))
                .startsWith("application/problem+json");
    }

    /**
     * A service token carrying ONLY the MS role is still a service token: the
     * role says "I am a microservice", the scope says what it may ask for. The
     * two are different questions and MS must not answer the second one.
     */
    @Test
    void the_MS_role_alone_is_not_enough() throws Exception {
        assertThat(asService("MS").statusCode()).isEqualTo(403);
    }

    /**
     * The other half: a person reaches this endpoint with no scope at all, because people do not
     * have scopes; what they need is the permission. Adding the scope check must not lock them out.
     */
    @Test
    void a_person_still_reads_the_profile_without_any_scope() throws Exception {
        assertThat(asPerson().statusCode()).isEqualTo(200);
    }

    /**
     * CA2: a STUDENT is rejected outright, even though people otherwise need
     * no scope to reach this endpoint (DEC-36) — their own data is `/me`.
     */
    @Test
    void ca2_a_STUDENT_caller_is_denied() throws Exception {
        HttpResponse<String> response = asStudent();

        assertThat(response.statusCode()).isEqualTo(403);
        assertThat(response.body()).contains("access-denied");
    }

    /**
     * A public URL carries the opaque reference, not the id: the full profile must open with it,
     * for a person and for a service, exactly as it does with the id.
     */
    @Test
    void the_profile_opens_by_the_public_ref_like_by_the_id() throws Exception {
        String ref = publicRefs.encode(target);
        HttpRequest.Builder person = HttpRequest.newBuilder()
                .header(IdentityHeaders.PRINCIPAL_TYPE, "user")
                .header(IdentityHeaders.ORGANIZATION_ID, TUP_ID.toString())
                .header(IdentityHeaders.USER_ID, caller.toString())
                .header(IdentityHeaders.USER_ROLES, "ADMIN");

        HttpResponse<String> byRef = send(person, ref);

        assertThat(byRef.statusCode()).isEqualTo(200);
        JsonNode body = objectMapper.readTree(byRef.body());
        assertThat(body.get("id").asText()).isEqualTo(target.toString());
        assertThat(body.get("public_ref").asText()).isEqualTo(ref);
        assertThat(byRef.body()).isEqualTo(asPerson().body());
        assertThat(send(HttpRequest.newBuilder()
                .header(IdentityHeaders.PRINCIPAL_TYPE, "service")
                .header(IdentityHeaders.ORGANIZATION_ID, TUP_ID.toString())
                .header(IdentityHeaders.SERVICE_ID, "courses-service")
                .header(IdentityHeaders.SERVICE_SCOPES, "MS,users.profile.read"), ref).statusCode()).isEqualTo(200);
    }

    @Test
    void a_STUDENT_is_denied_by_the_public_ref_too_and_an_unknown_account_answers_alike() throws Exception {
        HttpRequest.Builder student = HttpRequest.newBuilder()
                .header(IdentityHeaders.PRINCIPAL_TYPE, "user")
                .header(IdentityHeaders.ORGANIZATION_ID, TUP_ID.toString())
                .header(IdentityHeaders.USER_ID, this.student.toString())
                .header(IdentityHeaders.USER_ROLES, "STUDENT");
        HttpRequest.Builder person = HttpRequest.newBuilder()
                .header(IdentityHeaders.PRINCIPAL_TYPE, "user")
                .header(IdentityHeaders.ORGANIZATION_ID, TUP_ID.toString())
                .header(IdentityHeaders.USER_ID, caller.toString())
                .header(IdentityHeaders.USER_ROLES, "ADMIN");

        assertThat(send(student, publicRefs.encode(target)).statusCode()).isEqualTo(403);
        // An account that does not exist answers the same by reference as by id (403, never a 404 that
        // would tell it apart); only text that is not a reference at all is a 404.
        int byUnknownId = send(person, UUID.randomUUID().toString()).statusCode();
        assertThat(send(person, publicRefs.encode(UUID.randomUUID())).statusCode()).isEqualTo(byUnknownId);
        assertThat(send(HttpRequest.newBuilder()
                .header(IdentityHeaders.PRINCIPAL_TYPE, "user")
                .header(IdentityHeaders.ORGANIZATION_ID, TUP_ID.toString())
                .header(IdentityHeaders.USER_ID, caller.toString())
                .header(IdentityHeaders.USER_ROLES, "ADMIN"), "not-a-reference").statusCode()).isEqualTo(404);
    }
}
