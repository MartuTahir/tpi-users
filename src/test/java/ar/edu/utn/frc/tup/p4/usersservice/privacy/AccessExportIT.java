package ar.edu.utn.frc.tup.p4.usersservice.privacy;

import ar.edu.utn.frc.tup.p4.usersservice.privacy.export.AccessExportService;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.IdentityHeaders;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.assertj.core.api.Assertions.assertThat;

/** The access right: a ZIP with the cover page, users.json, the service parts and a manifest. */
class AccessExportIT extends AbstractPrivacyIT {

    @Autowired AccessExportService exports;
    @Autowired InMemoryPrivacyStore.Memory store;

    @AfterEach
    void only_users_is_expected() {
        jdbc.update("DELETE FROM privacy_expected_services WHERE service = 'course'");
    }

    private String approvedAccess(User person, User admin) {
        String id = fileRequest(person, "ACCESS", null).body().path("id").asText();
        String path = "/api/users/admin/privacy/data-requests/" + id;
        call("POST", path + "/review", admin, withConfirmation(Map.of()));
        call("POST", path + "/decision", admin, withConfirmation(Map.of("decision", "APPROVE")));
        return id;
    }

    private Resp execute(String id, User admin) {
        return call("POST", "/api/users/admin/privacy/data-requests/" + id + "/execute", admin,
                Map.of("confirmation", confirmation()));
    }

    private HttpResponse<byte[]> download(User person, String requestId) throws Exception {
        Map<String, Object> body = Map.of("confirmation", confirmation());
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + "/api/users/me/data-requests/" + requestId + "/export"))
                .header(IdentityHeaders.PRINCIPAL_TYPE, "user")
                .header(IdentityHeaders.USER_ID, person.getId().toString())
                .header(IdentityHeaders.USER_ROLES, person.getRole().name())
                .header(IdentityHeaders.SESSION_ID, "session-" + person.getId())
                .header(IdentityHeaders.ORGANIZATION_ID, person.getOrganizationId().toString())
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build();
        return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofByteArray());
    }

    private HttpResponse<String> uploadPart(String executionId, String path, String serviceId, String part)
            throws Exception {
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + "/api/users/internal/privacy/executions/"
                        + executionId + "/export-parts/" + path))
                .header(IdentityHeaders.PRINCIPAL_TYPE, "service")
                .header(IdentityHeaders.SERVICE_ID, serviceId)
                .header(IdentityHeaders.SERVICE_SCOPES, "users.privacy-export.write")
                .header("Content-Type", "application/json")
                .PUT(HttpRequest.BodyPublishers.ofString(part, StandardCharsets.UTF_8)).build();
        return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
    }

    private static Map<String, String> unzip(byte[] zip) throws Exception {
        Map<String, String> files = new HashMap<>();
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip))) {
            for (ZipEntry entry = in.getNextEntry(); entry != null; entry = in.getNextEntry()) {
                files.put(entry.getName(), new String(in.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
        return files;
    }

    @Test
    void the_person_downloads_a_zip_with_only_their_own_data() throws Exception {
        Organization org = organization("export-a");
        User student = person(org, Role.STUDENT);
        User other = person(org, Role.STUDENT);
        User admin = person(org, Role.ADMIN);
        String id = approvedAccess(student, admin);

        Resp executed = execute(id, admin);

        assertThat(executed.status()).isEqualTo(200);
        assertThat(executed.body().path("status").asText()).isEqualTo("INFORMED");
        HttpResponse<byte[]> zip = download(student, id);
        assertThat(zip.statusCode()).isEqualTo(200);
        Map<String, String> files = unzip(zip.body());
        assertThat(files).containsKeys("README.txt", "users.json", "manifest.json");
        assertThat(files.get("users.json")).contains(student.getEmail())
                .doesNotContain("password_hash").doesNotContain(other.getEmail());
        assertThat(files.get("manifest.json")).contains("users.json");
        assertThat(download(other, id).statusCode()).isEqualTo(404);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM privacy_access_log WHERE action = "
                + "'EXPORT_DOWNLOADED' AND subject_user_id = ?", Integer.class, student.getId().toString()))
                .isEqualTo(1);
    }

    @Test
    void a_service_part_is_required_and_only_the_service_itself_can_upload_it() throws Exception {
        jdbc.update("INSERT INTO privacy_expected_services (service, integrated, enabled, updated_at) "
                + "VALUES ('course', TRUE, TRUE, NOW(6)) ON DUPLICATE KEY UPDATE integrated = TRUE, enabled = TRUE");
        Organization org = organization("export-b");
        User student = person(org, Role.STUDENT);
        User admin = person(org, Role.ADMIN);
        String id = approvedAccess(student, admin);
        assertThat(execute(id, admin).body().path("status").asText()).isEqualTo("IN_EXECUTION");
        String executionId = jdbc.queryForObject("SELECT id FROM privacy_executions WHERE data_request_id = ?",
                String.class, id);
        assertThat(download(student, id).statusCode()).isEqualTo(404);

        assertThat(uploadPart(executionId, "course", "market-service", "{}").statusCode()).isEqualTo(404);
        assertThat(uploadPart(executionId, "course", "course-service", "not json").statusCode()).isEqualTo(400);
        assertThat(uploadPart(executionId, "course", "course-service", "{\"enrollments\":[1]}").statusCode())
                .isEqualTo(204);

        Map<String, String> files = unzip(download(student, id).body());
        assertThat(files.get("parts/course.json")).contains("enrollments");
        assertThat(jdbc.queryForObject("SELECT status FROM data_requests WHERE id = ?", String.class, id))
                .isEqualTo("INFORMED");
    }

    @Test
    void exports_are_deleted_after_seven_days() throws Exception {
        Organization org = organization("export-c");
        User student = person(org, Role.STUDENT);
        User admin = person(org, Role.ADMIN);
        String id = approvedAccess(student, admin);
        execute(id, admin);
        String key = jdbc.queryForObject("SELECT object_key FROM privacy_exports WHERE data_request_id = ?",
                String.class, id);
        assertThat(store.has("users-privacy-exports", key)).isTrue();
        jdbc.update("UPDATE privacy_exports SET expires_at = DATE_SUB(NOW(6), INTERVAL 1 DAY) "
                + "WHERE data_request_id = ?", id);

        exports.deleteExpired();

        assertThat(store.has("users-privacy-exports", key)).isFalse();
        assertThat(download(student, id).statusCode()).isEqualTo(404);
        assertThat(UUID.fromString(id)).isNotNull();
    }

    @Test
    void the_cover_page_is_accented_and_in_the_language_of_the_request() throws Exception {
        Organization org = organization("export-d");
        User student = person(org, Role.STUDENT);
        User admin = person(org, Role.ADMIN);
        String spanish = approvedAccess(student, admin);
        execute(spanish, admin);
        String es = unzip(download(student, spanish).body()).get("README.txt");

        User other = person(org, Role.STUDENT);
        String portuguese = approvedAccess(other, admin);
        jdbc.update("UPDATE data_requests SET locale = 'pt' WHERE id = ?", portuguese);
        execute(portuguese, admin);
        String pt = unzip(download(other, portuguese).body()).get("README.txt");

        assertThat(es).contains("Respuesta a tu derecho de acceso").contains("Quién los recibe")
                .contains("De dónde los obtuvimos").contains("trámite pendiente");
        assertThat(pt).contains("Resposta ao seu direito de acesso").contains("Você consta")
                .contains("trâmite pendente").doesNotContain("Quién");
    }
}
