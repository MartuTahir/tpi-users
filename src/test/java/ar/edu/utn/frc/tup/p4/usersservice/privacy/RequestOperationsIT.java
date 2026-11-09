package ar.edu.utn.frc.tup.p4.usersservice.privacy;

import ar.edu.utn.frc.tup.p4.usersservice.privacy.execution.PrivacyExecutionService;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.IdentityHeaders;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Inventory, preview, executions and manual steps, audit export, template history, services and restores. */
class RequestOperationsIT extends AbstractPrivacyIT {

    private static final String ORG = "/api/users/admin/privacy";
    private static final String PLATFORM = "/api/users/platform/privacy";

    @Autowired PrivacyExecutionService execution;

    @AfterEach
    void only_users_is_expected() {
        jdbc.update("DELETE FROM privacy_expected_services WHERE service IN ('course', 'market')");
    }

    private String approved(User person, User admin, String type, String channel) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", type);
        body.put("reason", "reason");
        if (channel != null) {
            body.put("response_channel", channel);
        }
        String id = call("POST", "/api/users/me/data-requests", person, withConfirmation(body)).body().path("id")
                .asText();
        call("POST", ORG + "/data-requests/" + id + "/review", admin, withConfirmation(Map.of()));
        call("POST", ORG + "/data-requests/" + id + "/decision", admin,
                withConfirmation(Map.of("decision", "APPROVE")));
        return id;
    }

    private Resp execute(String id, User admin, boolean typed) {
        Map<String, Object> confirmation = confirmation();
        if (typed) {
            confirmation.put("typed_scope", jdbc.queryForObject("SELECT number FROM data_requests WHERE id = ?",
                    String.class, id));
        }
        return call("POST", ORG + "/data-requests/" + id + "/execute", admin, Map.of("confirmation", confirmation));
    }

    private void courseIsExpected() {
        jdbc.update("INSERT INTO privacy_expected_services (service, integrated, enabled, updated_at) "
                + "VALUES ('course', TRUE, TRUE, NOW(6)) ON DUPLICATE KEY UPDATE integrated = TRUE, enabled = TRUE");
    }

    private Resp step(String path, User admin, Object extra) {
        Map<String, Object> body = new HashMap<>();
        body.put("confirmation", confirmation());
        if (extra != null) {
            body.put("note", extra);
        }
        return call("POST", path, admin, body);
    }

    @Test
    void the_inventory_lists_what_the_request_reaches_and_a_hold_changes_the_proposal() {
        Organization org = organization("ops-a");
        User student = person(org, Role.STUDENT);
        User admin = person(org, Role.ADMIN);
        User stranger = person(organization("ops-b"), Role.ADMIN);
        String id = approved(student, admin, "ERASURE", null);

        Resp plain = call("GET", ORG + "/data-requests/" + id + "/inventory", admin, null);

        assertThat(plain.status()).isEqualTo(200);
        assertThat(plain.body().path("entries").toString()).contains("users.identity");
        assertThat(plain.body().path("proposal").path("decision").asText()).isEqualTo("APPROVE");
        assertThat(call("GET", ORG + "/data-requests/" + id + "/inventory", stranger, null).status())
                .isEqualTo(404);

        Map<String, Object> hold = new HashMap<>();
        hold.put("user_id", student.getId().toString());
        hold.put("reason_code", "AUDIT");
        hold.put("justification", "audit");
        hold.put("confirmation", confirmation());
        call("POST", ORG + "/retention-holds", admin, hold);

        Resp held = call("GET", ORG + "/data-requests/" + id + "/inventory", admin, null);
        assertThat(held.body().path("proposal").path("decision").asText()).isEqualTo("APPROVE_PARTIAL");
        assertThat(held.body().path("holds")).hasSize(1);
        assertThat(held.body().path("entries").get(0).path("blocked_by_hold").asBoolean()).isTrue();
    }

    @Test
    void the_preview_counts_without_changing_anything() {
        Organization org = organization("ops-c");
        User student = person(org, Role.STUDENT);
        User admin = person(org, Role.ADMIN);
        String id = approved(student, admin, "ERASURE", null);
        jdbc.update("INSERT INTO login_history (id, user_id, logged_in_at, ip_address, created_at, updated_at, "
                + "lock_version) VALUES (?, ?, NOW(6), '127.0.0.1', NOW(6), NOW(6), 0)", UUID.randomUUID().toString(),
                student.getId().toString());

        Resp preview = call("POST", ORG + "/data-requests/" + id + "/preview", admin, null);

        assertThat(preview.status()).isEqualTo(200);
        boolean counted = false;
        for (JsonNode line : preview.body().path("lines")) {
            if ("login_history".equals(line.path("target").asText()) && line.path("rows").asInt() >= 1) {
                counted = true;
            }
        }
        assertThat(counted).isTrue();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM login_history WHERE user_id = ?", Integer.class,
                student.getId().toString())).isEqualTo(1);
    }

    @Test
    void a_silent_service_can_be_resent_timed_out_and_justified_until_the_request_closes() {
        courseIsExpected();
        Organization org = organization("ops-d");
        User student = person(org, Role.STUDENT);
        User admin = person(org, Role.ADMIN);
        String id = approved(student, admin, "ERASURE", null);
        assertThat(execute(id, admin, true).status()).isEqualTo(200);

        Resp listed = call("GET", ORG + "/data-requests/" + id + "/executions", admin, null);
        JsonNode first = listed.body().get(0);
        String executionId = first.path("id").asText();
        assertThat(first.path("expected_services").toString()).contains("users").contains("course");
        assertThat(first.path("responses").get(0).path("status").asText()).isEqualTo("EXECUTED");

        assertThat(step(ORG + "/data-requests/" + id + "/executions/" + executionId + "/resend", admin, null)
                .status()).isEqualTo(200);
        for (int i = 0; i <= PrivacyExecutionService.MAX_RESENDS; i++) {
            execution.sweepTimeouts(Duration.ZERO);
        }
        Resp attention = call("GET", ORG + "/data-requests/" + id + "/executions", admin, null);
        assertThat(attention.body().get(0).path("status").asText()).isEqualTo("ATTENTION");
        String responseId = executionId + ":course:EXECUTION";
        assertThat(attention.body().get(0).toString()).contains("TIMED_OUT");

        Map<String, Object> justification = new HashMap<>();
        justification.put("code", "MANUAL_ACTION");
        justification.put("note", "the service confirmed by mail");
        justification.put("confirmation", confirmation());
        Resp justified = call("POST", ORG + "/data-requests/" + id + "/responses/" + responseId + "/justification",
                admin, justification);

        assertThat(justified.status()).isEqualTo(200);
        assertThat(justified.body().get(0).path("status").asText()).isEqualTo("COMPLETED");
        assertThat(jdbc.queryForObject("SELECT status FROM data_requests WHERE id = ?", String.class, id))
                .isEqualTo("INFORMED");
        assertThat(call("POST", ORG + "/data-requests/" + id + "/responses/" + executionId + ":zzz:EXECUTION"
                + "/justification", admin, justification).status()).isEqualTo(404);
    }

    @Test
    void the_external_recipients_step_is_registered_and_closes_its_task() {
        Organization org = organization("ops-e");
        User student = person(org, Role.STUDENT);
        User admin = person(org, Role.ADMIN);
        String id = approved(student, admin, "ERASURE", null);
        Integer tasksBefore = jdbc.queryForObject("SELECT COUNT(*) FROM privacy_admin_tasks WHERE task_type = "
                + "'EXTERNAL_RECIPIENT_NOTICE' AND reference_id = ? AND status = 'OPEN'", Integer.class, id);

        Resp done = step(ORG + "/data-requests/" + id + "/external-recipients-notified", admin, "told the providers");

        assertThat(tasksBefore).isEqualTo(1);
        assertThat(done.status()).isEqualTo(204);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM data_request_followups WHERE data_request_id = ? "
                + "AND kind = 'EXTERNAL_RECIPIENTS_NOTIFIED'", Integer.class, id)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM privacy_admin_tasks WHERE task_type = "
                + "'EXTERNAL_RECIPIENT_NOTICE' AND reference_id = ? AND status = 'OPEN'", Integer.class, id)).isZero();
    }

    @Test
    void an_answer_by_the_official_channel_waits_for_the_delivery_and_the_informed_step() {
        Organization org = organization("ops-f");
        User student = person(org, Role.STUDENT);
        User admin = person(org, Role.ADMIN);
        String id = approved(student, admin, "ACCESS", "OFFICIAL_CHANNEL");

        assertThat(execute(id, admin, false).body().path("status").asText()).isEqualTo("CONFIRMED_BY_ALL");
        assertThat(step(ORG + "/data-requests/" + id + "/informed", admin, null).code())
                .isEqualTo("USERS_DATA_REQUEST_INVALID_STATE");
        assertThat(step(ORG + "/data-requests/" + id + "/delivery", admin, "handed over in person").status())
                .isEqualTo(204);
        Resp informed = step(ORG + "/data-requests/" + id + "/informed", admin, null);

        assertThat(informed.status()).isEqualTo(200);
        assertThat(informed.body().path("status").asText()).isEqualTo("INFORMED");
    }

    @Test
    void a_screen_request_has_nothing_to_deliver() {
        Organization org = organization("ops-g");
        User student = person(org, Role.STUDENT);
        User admin = person(org, Role.ADMIN);
        String id = approved(student, admin, "ACCESS", null);
        execute(id, admin, false);

        assertThat(step(ORG + "/data-requests/" + id + "/delivery", admin, null).status()).isEqualTo(409);
    }

    @Test
    void the_audit_export_needs_an_elevation_is_csv_and_is_itself_logged() throws Exception {
        Organization org = organization("ops-h");
        User admin = person(org, Role.ADMIN);

        assertThat(rawGet(ORG + "/audit/export", admin).statusCode()).isEqualTo(403);
        call("POST", ORG + "/elevation", admin, withConfirmation(Map.of()));
        HttpResponse<String> csv = rawGet(ORG + "/audit/export?table=AUDIT", admin);

        assertThat(csv.statusCode()).isEqualTo(200);
        assertThat(csv.headers().firstValue("Content-Type").orElse("")).startsWith("text/csv");
        assertThat(csv.body()).startsWith("seq,created_at,action,actor_id,subject_user_id,scope,outcome");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM privacy_access_log WHERE action = 'AUDIT_EXPORTED' "
                + "AND actor_id = ?", Integer.class, admin.getId().toString())).isEqualTo(1);
    }

    @Test
    void the_versions_of_a_template_and_their_differences() {
        User superAdmin = superAdmin();
        String older = template(2001, 100);
        String newer = template(2002, 200);

        Resp versions = call("GET", PLATFORM + "/retention/template/versions", superAdmin, (UUID) null, null);
        Resp diff = call("GET", PLATFORM + "/retention/template/versions/2001/diff/2002", superAdmin, (UUID) null,
                null);

        assertThat(versions.status()).isEqualTo(200);
        assertThat(versions.body().toString()).contains("2001").contains("2002");
        assertThat(diff.body().path("changes").path("users.identity").path("from").asInt()).isEqualTo(100);
        assertThat(diff.body().path("changes").path("users.identity").path("to").asInt()).isEqualTo(200);
        assertThat(call("GET", PLATFORM + "/retention/template/versions/2001/diff/9999", superAdmin, (UUID) null,
                null).status()).isGreaterThanOrEqualTo(400);
        jdbc.update("DELETE FROM retention_template_terms WHERE template_id IN (?, ?)", older, newer);
        jdbc.update("DELETE FROM retention_templates WHERE id IN (?, ?)", older, newer);
    }

    @Test
    void the_platform_manages_the_expected_services_with_a_confirmation() {
        User superAdmin = superAdmin();
        User orgAdmin = person(organization("ops-i"), Role.ADMIN);
        Map<String, Object> body = new HashMap<>();
        body.put("status", "ENABLED");
        body.put("flows", java.util.List.of("ERASURE", "ACCESS"));
        body.put("response_timeout_hours", 2);
        body.put("confirmation", confirmation());

        Resp changed = call("PUT", PLATFORM + "/services/market", superAdmin, (UUID) null, body);

        assertThat(changed.status()).isEqualTo(200);
        assertThat(changed.body().path("status").asText()).isEqualTo("ENABLED");
        assertThat(changed.body().path("response_timeout_hours").asInt()).isEqualTo(2);
        assertThat(call("GET", PLATFORM + "/services", superAdmin, (UUID) null, null).body().toString())
                .contains("market").contains("users");
        body.put("status", "DISABLED");
        assertThat(call("PUT", PLATFORM + "/services/users", superAdmin, (UUID) null, body).status()).isEqualTo(400);
        body.put("status", "NONSENSE");
        assertThat(call("PUT", PLATFORM + "/services/market", superAdmin, (UUID) null, body).status()).isEqualTo(400);
        body.put("status", "ENABLED");
        assertThat(call("PUT", ORG.replace("admin", "platform") + "/services/market", orgAdmin, body).status())
                .isEqualTo(403);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM privacy_audit_entries WHERE action = "
                + "'EXPECTED_SERVICE_CHANGED' AND actor_id = ?", Integer.class, superAdmin.getId().toString()))
                .isEqualTo(1);
    }

    @Test
    void the_restores_can_be_listed_and_read() {
        User superAdmin = superAdmin();
        Map<String, Object> confirmation = confirmation();
        confirmation.put("typed_scope", "RESTORE");
        call("POST", PLATFORM + "/restores", superAdmin, (UUID) null, Map.of("confirmation", confirmation));

        Resp list = call("GET", PLATFORM + "/restores", superAdmin, (UUID) null, null);
        String id = list.body().get(0).path("id").asText();

        assertThat(list.status()).isEqualTo(200);
        assertThat(call("GET", PLATFORM + "/restores/" + id, superAdmin, (UUID) null, null).body().path("status")
                .asText()).isEqualTo("COMPLETED");
        assertThat(call("GET", PLATFORM + "/restores/" + UUID.randomUUID(), superAdmin, (UUID) null, null).status())
                .isEqualTo(404);
    }

    @Test
    void request_rows_say_whether_they_are_the_callers_own() {
        Organization org = organization("ops-j");
        User student = person(org, Role.STUDENT);
        User admin = person(org, Role.ADMIN);
        String id = approved(student, admin, "ACCESS", null);

        Resp detail = call("GET", ORG + "/data-requests/" + id, admin, null);

        assertThat(detail.body().path("request").has("is_own")).isTrue();
        assertThat(detail.body().path("request").path("is_own").asBoolean()).isFalse();
    }

    private String template(int version, int days) {
        String id = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO retention_templates (id, scope_key, version, status, created_by, published_at, "
                + "created_at) VALUES (?, 'PLATFORM', ?, 'ARCHIVED', ?, NOW(6), NOW(6))", id, version,
                UUID.randomUUID().toString());
        jdbc.update("INSERT INTO retention_template_terms (template_id, data_key, term_days, trigger_event, "
                + "action) SELECT ?, data_key, ?, trigger_event, action FROM privacy_data_catalog WHERE data_key = "
                + "'users.identity'", id, days);
        return id;
    }

    private HttpResponse<String> rawGet(String path, User caller) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder().uri(URI.create("http://localhost:" + port + path))
                .header(IdentityHeaders.PRINCIPAL_TYPE, "user")
                .header(IdentityHeaders.USER_ID, caller.getId().toString())
                .header(IdentityHeaders.USER_ROLES, caller.getRole().name())
                .header(IdentityHeaders.SESSION_ID, "session-" + caller.getId())
                .header(IdentityHeaders.ORGANIZATION_ID, caller.getOrganizationId().toString());
        return HttpClient.newHttpClient().send(request.GET().build(), HttpResponse.BodyHandlers.ofString());
    }
}
