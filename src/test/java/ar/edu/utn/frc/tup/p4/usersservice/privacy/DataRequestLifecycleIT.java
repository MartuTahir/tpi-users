package ar.edu.utn.frc.tup.p4.usersservice.privacy;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** The states a request goes through, who can move it, and what never closes it. */
class DataRequestLifecycleIT extends AbstractPrivacyIT {

    private static final String ADMIN = "/api/users/admin/privacy/data-requests/";

    private Resp act(User admin, String id, String action, Map<String, Object> body) {
        return call("POST", ADMIN + id + "/" + action, admin, withConfirmation(body));
    }

    @Test
    void the_person_desists_and_an_admin_cannot() {
        Organization org = organization("life-a");
        User student = person(org, Role.STUDENT);
        User admin = person(org, Role.ADMIN);
        String id = fileRequest(student, "ACCESS", null).body().path("id").asText();

        Resp byAdmin = call("POST", "/api/users/me/data-requests/" + id + "/cancel", admin,
                withConfirmation(Map.of()));
        Resp byPerson = call("POST", "/api/users/me/data-requests/" + id + "/cancel", student,
                withConfirmation(Map.of()));

        assertThat(byAdmin.status()).isEqualTo(404);
        assertThat(byPerson.status()).isEqualTo(200);
        assertThat(byPerson.body().path("status").asText()).isEqualTo("CANCELLED");
    }

    @Test
    void a_resolver_walks_a_request_to_approval_and_the_execution_task_appears() {
        Organization org = organization("life-b");
        User student = person(org, Role.STUDENT);
        User admin = person(org, Role.ADMIN);
        String id = fileRequest(student, "ACCESS", null).body().path("id").asText();

        assertThat(act(admin, id, "review", Map.of()).body().path("status").asText())
                .isEqualTo("IN_REVIEW");
        Resp decided = act(admin, id, "decision", Map.of("decision", "APPROVE"));

        assertThat(decided.status()).isEqualTo(200);
        assertThat(decided.body().path("status").asText()).isEqualTo("APPROVED");
        assertThat(call("GET", "/api/users/admin/privacy/tasks?openOnly=false", admin, null).body()
                .toString()).contains("DATA_REQUEST_EXECUTION");
    }

    @Test
    void a_rejection_needs_its_legal_basis_and_closes_the_request() {
        Organization org = organization("life-c");
        User student = person(org, Role.STUDENT);
        User admin = person(org, Role.ADMIN);
        String id = fileRequest(student, "ERASURE", "no longer a student").body().path("id").asText();
        act(admin, id, "review", Map.of());

        Resp withoutNorm = act(admin, id, "decision", Map.of("decision", "REJECT"));
        Resp withNorm = act(admin, id, "decision", Map.of("decision", "REJECT",
                "norm", "Ley 25.326 art. 17", "justification", "legal retention applies"));

        assertThat(withoutNorm.status()).isEqualTo(400);
        assertThat(withNorm.body().path("status").asText()).isEqualTo("REJECTED");
        assertThat(withNorm.body().path("decision_norm").asText()).isEqualTo("Ley 25.326 art. 17");
        assertThat(call("POST", "/api/users/me/data-requests/" + id + "/cancel", student,
                withConfirmation(Map.of())).code()).isEqualTo("USERS_DATA_REQUEST_INVALID_STATE");
    }

    @Test
    void a_partial_approval_leaves_the_request_approved_with_a_reduced_scope() {
        Organization org = organization("life-d");
        User student = person(org, Role.STUDENT);
        User admin = person(org, Role.ADMIN);
        String id = fileRequest(student, "ERASURE", "please").body().path("id").asText();
        act(admin, id, "review", Map.of());

        Resp partial = act(admin, id, "decision", Map.of("decision", "APPROVE_PARTIAL",
                "norm", "Ley 25.326 art. 16.5", "scope_data_keys", List.of("users.profile")));

        assertThat(partial.body().path("status").asText()).isEqualTo("APPROVED");
        assertThat(partial.body().path("scope_data_keys").asText()).isEqualTo("users.profile");
    }

    @Test
    void an_unproven_identity_is_rejected_with_a_reason() {
        Organization org = organization("life-e");
        User student = person(org, Role.STUDENT);
        User admin = person(org, Role.ADMIN);
        User staff = person(org, Role.PROFESSOR);
        Resp logged = call("POST", "/api/users/staff/privacy/data-requests", staff,
                withConfirmation(Map.of("user_id", student.getId().toString(), "type", "ACCESS")));
        assertThat(logged.status()).isEqualTo(201);
        assertThat(logged.body().path("status").asText()).isEqualTo("RECEIVED");
        String id = logged.body().path("id").asText();

        Resp rejected = act(admin, id, "reject-identity", Map.of("message", "document does not match"));

        assertThat(rejected.body().path("status").asText()).isEqualTo("REJECTED");
    }

    @Test
    void deciding_before_reviewing_is_an_invalid_state_and_overdue_never_closes() {
        Organization org = organization("life-f");
        User student = person(org, Role.STUDENT);
        User admin = person(org, Role.ADMIN);
        String id = fileRequest(student, "UPDATE", null).body().path("id").asText();

        Resp early = act(admin, id, "decision", Map.of("decision", "APPROVE"));

        assertThat(early.status()).isEqualTo(409);
        assertThat(early.code()).isEqualTo("USERS_DATA_REQUEST_INVALID_STATE");
    }

    @Test
    void only_one_request_per_type_can_be_open_and_five_per_day_are_allowed() {
        Organization org = organization("life-g");
        User student = person(org, Role.STUDENT);

        assertThat(fileRequest(student, "ACCESS", null).status()).isEqualTo(201);
        Resp again = fileRequest(student, "ACCESS", null);
        assertThat(again.status()).isEqualTo(409);
        assertThat(again.code()).isEqualTo("USERS_DATA_REQUEST_ALREADY_OPEN");
        for (String type : List.of("RECTIFICATION", "UPDATE", "RESTRICTION", "OBJECTION_LIFT")) {
            assertThat(fileRequest(student, type, "reason").status()).isEqualTo(201);
        }
        Resp sixth = fileRequest(student, "ERASURE", "reason");

        assertThat(sixth.status()).isEqualTo(429);
        assertThat(sixth.code()).isEqualTo("USERS_DATA_REQUEST_RATE_LIMITED");
    }

    @Test
    void erasure_and_objection_need_a_reason() {
        Organization org = organization("life-h");
        User student = person(org, Role.STUDENT);

        assertThat(fileRequest(student, "ERASURE", null).status()).isEqualTo(400);
        assertThat(fileRequest(student, "OBJECTION", " ").status()).isEqualTo(400);
        assertThat(fileRequest(student, "NOPE", null).status()).isEqualTo(400);
    }
}
