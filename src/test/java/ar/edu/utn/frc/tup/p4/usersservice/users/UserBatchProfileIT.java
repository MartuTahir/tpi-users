package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.config.ScopeCatalog;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.IdentityHeaders;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.EmailWhitelist;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.UserProfileDetails;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.EmailWhitelistRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserProfileDetailsRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class UserBatchProfileIT extends AbstractIntegrationTest {

    private static final String PATH = "/api/users/by-emails";
    private static final int MAX_BODY_BYTES = 262_144;
    private static final UUID TUP_ID = UUID.fromString("00000000-0000-4000-8000-000000000001");

    @LocalServerPort
    int port;

    @Autowired
    UserRepository userRepository;

    @Autowired
    EmailWhitelistRepository whitelistRepository;

    @Autowired
    OrganizationRepository organizationRepository;

    @Autowired
    UserProfileDetailsRepository profileDetailsRepository;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @Autowired
    ObjectMapper objectMapper;

    @Autowired
    ScopeCatalog scopeCatalog;

    private UUID personCallerId;

    @BeforeEach
    void seedPersonCaller() {
        User caller = User.create(
                "Caller",
                "Professor",
                "caller-" + UUID.randomUUID() + "@utn.edu.ar",
                "$2a$04$abcdefghijklmnopqrstuuW9f0Y5dO5W6E9d5J3g7V8x9Z0a1b2c3",
                Role.PROFESSOR,
                "v1");
        caller.forceStatusForTest(AccountStatus.ACTIVE);
        caller.completeOnboarding(true);
        caller.clearFirstLogin();
        personCallerId = userRepository.saveAndFlush(caller).getId();
    }

    @Test
    void security_enforces_401_for_no_identity_403_for_person_or_wrong_scope_and_200_for_roster_scope()
            throws Exception {
        HttpResponse<String> unauthenticated = sendJson("{\"emails\":[]}");
        assertProblem(unauthenticated, 401, "https://tpi.utn.frc/errors/not-authenticated");

        HttpResponse<String> person = sendJson("{\"emails\":[]}",
                IdentityHeaders.PRINCIPAL_TYPE, "user",
                IdentityHeaders.USER_ID, personCallerId.toString(),
                IdentityHeaders.ORGANIZATION_ID, TUP_ID.toString(),
                IdentityHeaders.USER_ROLES, "PROFESSOR");
        assertProblem(person, 403, "https://tpi.utn.frc/errors/access-denied");

        HttpResponse<String> serviceWithoutScope = sendAsService("MS,users.profile.read", "{\"emails\":[]}");
        assertProblem(serviceWithoutScope, 403, "https://tpi.utn.frc/errors/access-denied");

        HttpResponse<String> serviceWithOnlyMsRole = sendAsService("MS", "{\"emails\":[]}");
        assertProblem(serviceWithOnlyMsRole, 403, "https://tpi.utn.frc/errors/access-denied");

        HttpResponse<String> authorized = sendAsService("MS,users.roster.read", "{\"emails\":[]}");
        assertThat(authorized.statusCode()).isEqualTo(200);
        assertThat(authorized.body()).isEqualTo("[]");
        assertThat(scopeCatalog.audienceFor("users.roster.read")).isEqualTo("users-service");
    }

    @Test
    void structural_and_media_type_errors_return_problem_json_with_expected_types() throws Exception {
        HttpRequest unsupportedMediaReq = HttpRequest.newBuilder(uri(PATH))
                .header("Content-Type", "text/plain")
                .header(IdentityHeaders.PRINCIPAL_TYPE, "service")
                .header(IdentityHeaders.SERVICE_ID, "course-service")
                .header(IdentityHeaders.ORGANIZATION_ID, TUP_ID.toString())
                .header(IdentityHeaders.SERVICE_SCOPES, "MS,users.roster.read")
                .POST(HttpRequest.BodyPublishers.ofString("emails=a@utn.edu.ar"))
                .build();
        HttpResponse<String> unsupportedMedia = HttpClient.newHttpClient()
                .send(unsupportedMediaReq, HttpResponse.BodyHandlers.ofString());
        assertProblem(unsupportedMedia, 415, "https://tpi.utn.frc/errors/unsupported-media-type");

        HttpResponse<String> malformedJson = sendAsService("MS,users.roster.read", "{not-valid-json");
        assertProblem(malformedJson, 400, "https://tpi.utn.frc/errors/validation");

        HttpResponse<String> missingEmails = sendAsService("MS,users.roster.read", "{}");
        assertProblem(missingEmails, 400, "https://tpi.utn.frc/errors/validation");

        HttpResponse<String> nullEmails = sendAsService("MS,users.roster.read", "{\"emails\":null}");
        assertProblem(nullEmails, 400, "https://tpi.utn.frc/errors/validation");

        HttpResponse<String> nullElement = sendAsService(
                "MS,users.roster.read", "{\"emails\":[\"valid@utn.edu.ar\",null]}");
        JsonNode nullElementProblem = assertProblem(nullElement, 400, "https://tpi.utn.frc/errors/validation");
        assertThat(nullElementProblem.get("detail").asText()).contains("emails[1]");
    }

    @Test
    void element_count_and_body_byte_limits_are_enforced_including_chunked_transfer() throws Exception {
        List<String> fiveHundred = new ArrayList<>(500);
        for (int i = 0; i < 500; i++) {
            fiveHundred.add("limit500-" + i + "-" + UUID.randomUUID() + "@utn.edu.ar");
        }
        HttpResponse<String> ok500 = sendAsService(
                "MS,users.roster.read", objectMapper.writeValueAsString(Map.of("emails", fiveHundred)));
        assertThat(ok500.statusCode()).isEqualTo(200);
        assertThat(objectMapper.readTree(ok500.body()).size()).isEqualTo(500);

        List<String> fiveHundredOne = new ArrayList<>(fiveHundred);
        fiveHundredOne.add("limit501@utn.edu.ar");
        HttpResponse<String> fail501 = sendAsService(
                "MS,users.roster.read", objectMapper.writeValueAsString(Map.of("emails", fiveHundredOne)));
        assertProblem(fail501, 400, "https://tpi.utn.frc/errors/validation");

        byte[] exact256KiB = paddedJsonBody(MAX_BODY_BYTES);
        HttpResponse<String> okExactCap = sendBytesAsService(exact256KiB, false);
        assertThat(okExactCap.statusCode()).isEqualTo(200);

        byte[] overByOneByte = paddedJsonBody(MAX_BODY_BYTES + 1);
        HttpResponse<String> failOverByOne = sendBytesAsService(overByOneByte, false);
        assertProblem(failOverByOne, 413, "https://tpi.utn.frc/errors/validation");

        HttpResponse<String> failChunkedOver = sendBytesAsService(overByOneByte, true);
        assertProblem(failChunkedOver, 413, "https://tpi.utn.frc/errors/validation");
    }

    @Test
    void classifies_registered_invited_not_found_and_invalid_in_first_occurrence_order() throws Exception {
        String tag = UUID.randomUUID().toString().substring(0, 8);
        String studentEmail = "ana+" + tag + "@utn.edu.ar";
        String adminEmail = "admin-" + tag + "@utn.edu.ar";
        String pendingCourseEmail = "pending-" + tag + "@utn.edu.ar";
        String invitedEmail = "invited-" + tag + "@utn.edu.ar";
        String deletedUserOnlyEmail = "deleted-only-" + tag + "@utn.edu.ar";
        String deletedUserWhitelistedEmail = "deleted-wl-" + tag + "@utn.edu.ar";
        String deletedWhitelistEmail = "deleted-wl-only-" + tag + "@utn.edu.ar";
        String unknownEmail = "missing-" + tag + "@utn.edu.ar";

        User student = saveUser("Ana", "Pérez", studentEmail, Role.STUDENT, AccountStatus.ACTIVE);
        User admin = saveUser("Ada", "Lovelace", adminEmail, Role.ADMIN, AccountStatus.ACTIVE);
        User pendingCourse = saveUser("Beto", "Gómez", pendingCourseEmail, Role.STUDENT, AccountStatus.PENDING_COURSE);

        User deletedOnly = saveUser("Gone", "User", deletedUserOnlyEmail, Role.STUDENT, AccountStatus.ACTIVE);
        deletedOnly.deactivate();
        userRepository.saveAndFlush(deletedOnly);

        User deletedButInvited = saveUser(
                "Gone", "Invited", deletedUserWhitelistedEmail, Role.PROFESSOR, AccountStatus.ACTIVE);
        deletedButInvited.deactivate();
        userRepository.saveAndFlush(deletedButInvited);

        // Registered user who also has an active whitelist row -> REGISTERED wins over INVITED.
        whitelistRepository.saveAndFlush(
                EmailWhitelist.createForOrganization(TUP_ID, studentEmail, Role.STUDENT, admin.getId()));
        whitelistRepository.saveAndFlush(
                EmailWhitelist.createForOrganization(TUP_ID, invitedEmail, Role.PROFESSOR, admin.getId()));
        whitelistRepository.saveAndFlush(
                EmailWhitelist.createForOrganization(
                        TUP_ID, deletedUserWhitelistedEmail, Role.PROFESSOR, admin.getId()));

        EmailWhitelist deletedWl = whitelistRepository.saveAndFlush(
                EmailWhitelist.createForOrganization(TUP_ID, deletedWhitelistEmail, Role.GESTOR, admin.getId()));
        deletedWl.remove();
        whitelistRepository.saveAndFlush(deletedWl);

        // The last login comes from user_profile_details.last_access_at, which the
        // login_history purge (#131) never touches.
        saveLastAccessAt(student.getId(), Instant.parse("2026-10-05T20:15:30Z"));

        String valid254 = "a".repeat(64) + "@" + "b".repeat(60) + "."
                + "c".repeat(60) + "." + "d".repeat(60) + ".edu.ar";
        String invalid255 = valid254 + "x";

        List<String> requestEmails = List.of(
                "  leading@utn.edu.ar",
                studentEmail.toUpperCase(java.util.Locale.ROOT),
                invitedEmail.toUpperCase(java.util.Locale.ROOT),
                studentEmail,
                adminEmail,
                pendingCourseEmail,
                deletedUserOnlyEmail,
                deletedUserWhitelistedEmail,
                deletedWhitelistEmail,
                unknownEmail,
                "a@b",
                valid254,
                invalid255,
                "");

        HttpResponse<String> response = sendAsService(
                "MS,users.roster.read",
                objectMapper.writeValueAsString(Map.of("emails", requestEmails)));

        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode array = objectMapper.readTree(response.body());
        assertThat(array.size()).isEqualTo(13);

        assertNonRegisteredRow(array.get(0), "  leading@utn.edu.ar", "INVALID");

        JsonNode studentNode = array.get(1);
        assertExactWireKeys(studentNode);
        assertThat(studentNode.get("user_id").asText()).isEqualTo(student.getId().toString());
        assertThat(studentNode.get("email").asText()).isEqualTo(studentEmail);
        assertThat(studentNode.get("first_name").asText()).isEqualTo("Ana");
        assertThat(studentNode.get("last_name").asText()).isEqualTo("Pérez");
        assertThat(studentNode.get("full_name").asText()).isEqualTo("Ana Pérez");
        assertThat(studentNode.get("role").asText()).isEqualTo("STUDENT");
        assertThat(studentNode.get("account_status").asText()).isEqualTo("ACTIVE");
        assertThat(studentNode.get("last_login_at").asText()).isEqualTo("2026-10-05T20:15:30Z");
        assertThat(studentNode.get("status").asText()).isEqualTo("REGISTERED");

        assertNonRegisteredRow(array.get(2), invitedEmail, "INVITED");

        JsonNode adminNode = array.get(3);
        assertThat(adminNode.get("user_id").asText()).isEqualTo(admin.getId().toString());
        assertThat(adminNode.get("role").asText()).isEqualTo("ADMIN");
        assertThat(adminNode.get("account_status").asText()).isEqualTo("ACTIVE");
        assertThat(adminNode.get("last_login_at").isNull()).isTrue();
        assertThat(adminNode.get("status").asText()).isEqualTo("REGISTERED");

        JsonNode pendingNode = array.get(4);
        assertThat(pendingNode.get("user_id").asText()).isEqualTo(pendingCourse.getId().toString());
        assertThat(pendingNode.get("account_status").asText()).isEqualTo("PENDING_COURSE");
        assertThat(pendingNode.get("status").asText()).isEqualTo("REGISTERED");

        assertNonRegisteredRow(array.get(5), deletedUserOnlyEmail, "NOT_FOUND");
        assertNonRegisteredRow(array.get(6), deletedUserWhitelistedEmail, "INVITED");
        assertNonRegisteredRow(array.get(7), deletedWhitelistEmail, "NOT_FOUND");
        assertNonRegisteredRow(array.get(8), unknownEmail, "NOT_FOUND");
        assertNonRegisteredRow(array.get(9), "a@b", "NOT_FOUND");
        assertNonRegisteredRow(array.get(10), valid254, "NOT_FOUND");
        assertNonRegisteredRow(array.get(11), invalid255, "INVALID");
        assertNonRegisteredRow(array.get(12), "", "INVALID");
    }

    @Test
    void course_batch_is_limited_to_the_asserted_organization_when_email_exists_in_another_organization() throws Exception {
        Organization organizationB = organizationRepository.saveAndFlush(
                Organization.create("batch-org-b-" + UUID.randomUUID().toString().substring(0, 8), "Organization B"));
        String sharedEmail = "shared-" + UUID.randomUUID() + "@utn.edu.ar";
        String bOnlyInvite = "invite-b-" + UUID.randomUUID() + "@utn.edu.ar";
        User tupUser = saveUser("TUP", "User", sharedEmail, Role.STUDENT, AccountStatus.ACTIVE);
        User otherOrganizationUser = userRepository.saveAndFlush(User.createForOrganization(
                organizationB.getId(), "Other", "User", sharedEmail,
                "$2a$04$abcdefghijklmnopqrstuuW9f0Y5dO5W6E9d5J3g7V8x9Z0a1b2c3", Role.STUDENT, "v1"));
        whitelistRepository.saveAndFlush(EmailWhitelist.createForOrganization(
                organizationB.getId(), bOnlyInvite, Role.PROFESSOR, UUID.randomUUID()));

        HttpResponse<String> response = sendAsService("MS,users.roster.read",
                objectMapper.writeValueAsString(Map.of("emails", List.of(sharedEmail, bOnlyInvite))));

        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode rows = objectMapper.readTree(response.body());
        assertThat(rows.get(0).get("user_id").asText()).isEqualTo(tupUser.getId().toString());
        assertThat(rows.get(0).get("user_id").asText()).isNotEqualTo(otherOrganizationUser.getId().toString());
        assertThat(rows.get(0).get("status").asText()).isEqualTo("REGISTERED");
        assertNonRegisteredRow(rows.get(1), bOnlyInvite, "NOT_FOUND");
    }

    @Test
    void a_batch_from_a_service_without_organization_is_rejected_not_scoped_to_tup() throws Exception {
        HttpResponse<String> response = sendJson("{\"emails\":[\"someone@utn.edu.ar\"]}",
                IdentityHeaders.PRINCIPAL_TYPE, "service",
                IdentityHeaders.SERVICE_ID, "course-service",
                IdentityHeaders.SERVICE_SCOPES, "MS,users.roster.read");

        assertProblem(response, 403, "https://tpi.utn.frc/errors/organization-required");
    }

    @Test
    void openApi_documents_by_emails_endpoint_scope_and_415_response() throws Exception {
        HttpRequest req = HttpRequest.newBuilder(uri("/api/users/public/v3/api-docs")).GET().build();
        HttpResponse<String> res = HttpClient.newHttpClient().send(req, HttpResponse.BodyHandlers.ofString());

        assertThat(res.statusCode()).isEqualTo(200);
        JsonNode spec = objectMapper.readTree(res.body());
        JsonNode postOp = spec.at("/paths/~1api~1users~1by-emails/post");
        assertThat(postOp.isMissingNode()).isFalse();
        assertThat(postOp.get("security").toString()).contains("serviceToken");
        assertThat(postOp.get("description").asText())
                .contains("users.roster.read", "last_login_at", "REGISTERED", "INVITED", "NOT_FOUND", "INVALID");
        assertThat(postOp.at("/responses/415").isMissingNode()).isFalse();
    }

    private User saveUser(String firstNames, String lastNames, String email, Role role, AccountStatus status) {
        User user = User.createForOrganization(
                TUP_ID,
                firstNames,
                lastNames,
                email,
                "$2a$04$abcdefghijklmnopqrstuuW9f0Y5dO5W6E9d5J3g7V8x9Z0a1b2c3",
                role,
                "v1");
        user.forceStatusForTest(status);
        return userRepository.saveAndFlush(user);
    }

    private static void assertNonRegisteredRow(JsonNode node, String expectedEmail, String expectedStatus) {
        assertExactWireKeys(node);
        assertThat(node.get("email").asText()).isEqualTo(expectedEmail);
        assertThat(node.get("status").asText()).isEqualTo(expectedStatus);
        assertThat(node.get("user_id").isNull()).isTrue();
        assertThat(node.get("first_name").isNull()).isTrue();
        assertThat(node.get("last_name").isNull()).isTrue();
        assertThat(node.get("full_name").isNull()).isTrue();
        assertThat(node.get("role").isNull()).isTrue();
        assertThat(node.get("account_status").isNull()).isTrue();
        assertThat(node.get("last_login_at").isNull()).isTrue();
    }

    private static void assertExactWireKeys(JsonNode node) {
        assertThat(node.properties().stream().map(Map.Entry::getKey).toList())
                .containsExactlyInAnyOrder(
                        "user_id",
                        "email",
                        "first_name",
                        "last_name",
                        "full_name",
                        "role",
                        "account_status",
                        "last_login_at",
                        "status");
    }

    private JsonNode assertProblem(HttpResponse<String> response, int expectedStatus, String expectedType)
            throws IOException {
        assertThat(response.statusCode()).isEqualTo(expectedStatus);
        assertThat(response.headers().firstValue("Content-Type").orElse(""))
                .startsWith("application/problem+json");
        JsonNode body = objectMapper.readTree(response.body());
        assertThat(body.get("type").asText()).isEqualTo(expectedType);
        assertThat(body.get("status").asInt()).isEqualTo(expectedStatus);
        return body;
    }

    private static byte[] paddedJsonBody(int totalBytes) {
        byte[] prefix = "{\"emails\":[\"pad@utn.edu.ar\"]".getBytes(StandardCharsets.UTF_8);
        byte[] suffix = "}".getBytes(StandardCharsets.UTF_8);
        byte[] result = new byte[totalBytes];
        System.arraycopy(prefix, 0, result, 0, prefix.length);
        Arrays.fill(result, prefix.length, totalBytes - suffix.length, (byte) ' ');
        result[totalBytes - 1] = suffix[0];
        return result;
    }

    private HttpResponse<String> sendBytesAsService(byte[] payload, boolean chunked)
            throws IOException, InterruptedException {
        HttpRequest.BodyPublisher publisher = chunked
                ? HttpRequest.BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(payload))
                : HttpRequest.BodyPublishers.ofByteArray(payload);
        HttpRequest request = HttpRequest.newBuilder(uri(PATH))
                .header("Content-Type", "application/json")
                .header(IdentityHeaders.PRINCIPAL_TYPE, "service")
                .header(IdentityHeaders.SERVICE_ID, "course-service")
                .header(IdentityHeaders.SERVICE_SCOPES, "MS,users.roster.read")
                .header(IdentityHeaders.ORGANIZATION_ID, TUP_ID.toString())
                .POST(publisher)
                .build();
        return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> sendAsService(String scopes, String jsonBody)
            throws IOException, InterruptedException {
        return sendJson(jsonBody,
                IdentityHeaders.PRINCIPAL_TYPE, "service",
                IdentityHeaders.SERVICE_ID, "course-service",
                IdentityHeaders.ORGANIZATION_ID, TUP_ID.toString(),
                IdentityHeaders.SERVICE_SCOPES, scopes);
    }

    private void saveLastAccessAt(UUID userId, Instant at) {
        UserProfileDetails details = UserProfileDetails.create(userId);
        details.recordAccess(at);
        profileDetailsRepository.saveAndFlush(details);
    }

    private HttpResponse<String> sendJson(String jsonBody, String... headers)
            throws IOException, InterruptedException {
        HttpRequest.Builder builder = HttpRequest.newBuilder(uri(PATH))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(jsonBody));
        for (int i = 0; i < headers.length; i += 2) {
            builder.header(headers[i], headers[i + 1]);
        }
        return HttpClient.newHttpClient().send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private URI uri(String path) {
        return URI.create("http://localhost:" + port + path);
    }
}
