package ar.edu.utn.frc.tup.p4.usersservice.privacy;

import ar.edu.utn.frc.tup.p4.usersservice.privacyevents.PrivacyRectificationListener;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.PrivacyEventPoisonException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.IdentityHeaders;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Rectification: values encrypted, never in events, data under review while open, services fetch by request id. */
@TestPropertySource(properties = "users.privacy.events.consume-enabled=true")
class RectificationIT extends AbstractPrivacyIT {

    @Autowired PrivacyRectificationListener listener;

    private String file(User person, List<Map<String, String>> items) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", "RECTIFICATION");
        body.put("items", items);
        Resp filed = call("POST", "/api/users/me/data-requests", person, withConfirmation(body));
        assertThat(filed.status()).isEqualTo(201);
        return filed.body().path("id").asText();
    }

    private static Map<String, String> item(String key, String field, String value) {
        Map<String, String> item = new LinkedHashMap<>();
        item.put("data_key", key);
        item.put("field_name", field);
        item.put("new_value", value);
        return item;
    }

    private void approve(String id, User admin) {
        String path = "/api/users/admin/privacy/data-requests/" + id;
        call("POST", path + "/review", admin, withConfirmation(Map.of()));
        call("POST", path + "/decision", admin, withConfirmation(Map.of("decision", "APPROVE")));
    }

    private Resp execute(String id, User admin) {
        return call("POST", "/api/users/admin/privacy/data-requests/" + id + "/execute", admin,
                Map.of("confirmation", confirmation()));
    }

    private HttpResponse<String> fetchAsService(String requestId, String serviceId) throws Exception {
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + "/api/users/internal/privacy/rectifications/"
                        + requestId))
                .header(IdentityHeaders.PRINCIPAL_TYPE, "service")
                .header(IdentityHeaders.SERVICE_ID, serviceId)
                .header(IdentityHeaders.SERVICE_SCOPES, "users.privacy-rectification.read").GET().build();
        return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void users_applies_its_own_fields_and_the_data_is_under_review_only_while_the_request_is_open() {
        Organization org = organization("rect-a");
        User student = person(org, Role.STUDENT);
        User admin = person(org, Role.ADMIN);
        String id = file(student, List.of(item("users.identity", "first_names", "Nuevo Nombre")));
        String uid = student.getId().toString();
        assertThat(jdbc.queryForObject("SELECT data_under_review_at IS NOT NULL FROM users WHERE id = ?",
                Boolean.class, uid)).isTrue();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM privacy_pending_events WHERE payload LIKE ?",
                Integer.class, "%Nuevo Nombre%")).isZero();
        approve(id, admin);

        Resp executed = execute(id, admin);

        assertThat(executed.body().path("status").asText()).isEqualTo("INFORMED");
        assertThat(jdbc.queryForObject("SELECT first_names FROM users WHERE id = ?", String.class, uid))
                .isEqualTo("Nuevo Nombre");
        assertThat(jdbc.queryForObject("SELECT data_under_review_at IS NULL FROM users WHERE id = ?",
                Boolean.class, uid)).isTrue();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM data_request_items WHERE data_request_id = ? AND "
                + "status = 'APPLIED' AND new_value_enc IS NOT NULL", Integer.class, id)).isEqualTo(1);
    }

    @Test
    void another_service_fetches_its_values_by_request_id_and_answers_per_item() throws Exception {
        Organization org = organization("rect-b");
        User student = person(org, Role.STUDENT);
        User admin = person(org, Role.ADMIN);
        String id = file(student, List.of(item("course.enrollment", "full_name", "Ana Perez")));
        approve(id, admin);
        assertThat(execute(id, admin).body().path("status").asText()).isEqualTo("IN_EXECUTION");
        String executionId = jdbc.queryForObject("SELECT id FROM privacy_executions WHERE data_request_id = ?",
                String.class, id);

        HttpResponse<String> mine = fetchAsService(id, "course-service");
        assertThat(mine.statusCode()).isEqualTo(200);
        JsonNode items = json.readTree(mine.body());
        assertThat(items.get(0).path("new_value").asText()).isEqualTo("Ana Perez");
        assertThat(fetchAsService(id, "market-service").statusCode()).isEqualTo(404);

        String itemId = items.get(0).path("item_id").asText();
        String answer = """
                {"event_id":"%s","event_type":"DATA_RECTIFIED","event_version":1,
                 "timestamp":"2026-11-08T12:00:00Z","producer":"course-service",
                 "payload":{"execution_id":"%s","status":"EXECUTED",
                            "items":[{"item_id":"%s","status":"APPLIED"}]}}
                """.formatted(UUID.randomUUID(), executionId, itemId);
        assertThatThrownBy(() -> listener.consume(answer.replace("course-service", "market-service")))
                .isInstanceOf(PrivacyEventPoisonException.class);

        listener.consume(answer);

        assertThat(jdbc.queryForObject("SELECT status FROM data_requests WHERE id = ?", String.class, id))
                .isEqualTo("INFORMED");
        assertThat(jdbc.queryForObject("SELECT status FROM data_request_items WHERE id = ?", String.class, itemId))
                .isEqualTo("APPLIED");
        assertThat(fetchAsService(id, "course-service").statusCode()).isEqualTo(404);
    }

    @Test
    void desisting_clears_the_review_mark() {
        Organization org = organization("rect-c");
        User student = person(org, Role.STUDENT);
        String id = file(student, List.of(item("users.identity", "last_names", "Otro")));

        Resp cancelled = call("POST", "/api/users/me/data-requests/" + id + "/cancel", student,
                withConfirmation(Map.of()));

        assertThat(cancelled.status()).isEqualTo(200);
        assertThat(jdbc.queryForObject("SELECT data_under_review_at IS NULL FROM users WHERE id = ?",
                Boolean.class, student.getId().toString())).isTrue();
    }

    @Test
    void a_rectification_without_items_is_refused() {
        Organization org = organization("rect-d");
        User student = person(org, Role.STUDENT);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", "RECTIFICATION");

        assertThat(call("POST", "/api/users/me/data-requests", student, withConfirmation(body)).status())
                .isEqualTo(400);
    }

    @Test
    void an_item_needs_a_data_key_with_a_service_and_a_name() {
        Organization org = organization("rect-e");
        User student = person(org, Role.STUDENT);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", "RECTIFICATION");
        body.put("items", List.of(item("users", "first_names", "Nuevo")));

        assertThat(call("POST", "/api/users/me/data-requests", student, withConfirmation(body)).status())
                .isEqualTo(400);
    }

    @Test
    void a_changed_name_is_announced_to_the_directory() {
        Organization org = organization("rect-f");
        User student = person(org, Role.STUDENT);
        User admin = person(org, Role.ADMIN);
        String id = file(student, List.of(item("users.identity", "last_names", "Apellido Nuevo")));
        approve(id, admin);

        execute(id, admin);

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM outbox_events WHERE event_type = 'USER_UPSERTED' "
                + "AND aggregate_id = ? AND payload LIKE '%Apellido Nuevo%'", Integer.class,
                student.getId().toString())).isPositive();
    }
}
