package ar.edu.utn.frc.tup.p4.usersservice.privacy;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Erasure batches: preview, two approvers, quarantine, typed number, daily limit, one request per person. */
@TestPropertySource(properties = "users.privacy.batches.daily-limit=3")
class DataBatchIT extends AbstractPrivacyIT {

    private static final String BASE = "/api/users/admin/privacy/data-batches";

    private Resp create(User admin, List<User> people, String reason) {
        Map<String, Object> body = new HashMap<>();
        body.put("user_ids", people.stream().map(u -> u.getId().toString()).toList());
        body.put("reason", reason);
        body.put("confirmation", confirmation());
        return call("POST", BASE, admin, body);
    }

    private Resp approve(User admin, String id) {
        return call("POST", BASE + "/" + id + "/approve", admin, Map.of("confirmation", confirmation()));
    }

    private Resp execute(User admin, String id, String typed) {
        Map<String, Object> confirmation = confirmation();
        if (typed != null) {
            confirmation.put("typed_scope", typed);
        }
        return call("POST", BASE + "/" + id + "/execute", admin, Map.of("confirmation", confirmation));
    }

    private Organization organizationWithPeople(String prefix, int students, User[] admins) {
        Organization org = organization(prefix);
        for (int i = 0; i < admins.length; i++) {
            admins[i] = person(org, Role.ADMIN);
        }
        for (int i = 0; i < students; i++) {
            person(org, Role.STUDENT);
        }
        return org;
    }

    private List<User> students(Organization org, int count) {
        return users.findAll().stream().filter(u -> org.getId().equals(u.getOrganizationId())
                && u.getRole() == Role.STUDENT).limit(count).toList();
    }

    @Test
    void a_batch_needs_two_different_approvers_a_quarantine_and_the_typed_number() {
        User[] admins = new User[3];
        Organization org = organizationWithPeople("batch-a", 4, admins);
        List<User> chosen = students(org, 2);

        Resp created = create(admins[0], chosen, "closing cohort");

        assertThat(created.status()).isEqualTo(200);
        String id = created.body().path("id").asText();
        String number = created.body().path("number").asText();
        assertThat(created.body().path("status").asText()).isEqualTo("PENDING_APPROVAL");
        assertThat(execute(admins[0], id, number).code()).isEqualTo("USERS_DATA_BATCH_INVALID_STATE");
        assertThat(approve(admins[0], id).body().path("approvals").asInt()).isEqualTo(1);
        assertThat(approve(admins[0], id).code()).isEqualTo("USERS_DATA_BATCH_INVALID_STATE");
        assertThat(approve(admins[1], id).body().path("status").asText()).isEqualTo("QUARANTINE");

        assertThat(execute(admins[2], id, null).code()).isEqualTo("USERS_PRIVACY_SCOPE_MISMATCH");
        Resp executed = execute(admins[2], id, number);

        assertThat(executed.status()).isEqualTo(200);
        assertThat(executed.body().path("status").asText()).isEqualTo("COMPLETED");
        for (User student : chosen) {
            assertThat(jdbc.queryForObject("SELECT anonymized_at IS NOT NULL FROM users WHERE id = ?",
                    Boolean.class, student.getId().toString())).isTrue();
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM data_requests WHERE user_id = ? AND type = "
                    + "'ERASURE' AND channel = 'STAFF_WRITTEN'", Integer.class, student.getId().toString()))
                    .isEqualTo(1);
        }
    }

    @Test
    void a_member_cannot_approve_and_the_whole_institution_is_refused() {
        User[] admins = new User[2];
        Organization org = organizationWithPeople("batch-b", 3, admins);

        assertThat(create(admins[0], students(org, 3), "everybody").code())
                .isEqualTo("USERS_DATA_BATCH_INVALID_STATE");
        Resp created = create(admins[0], students(org, 2), "two of three");
        assertThat(created.status()).isEqualTo(200);
        User member = students(org, 2).get(0);
        assertThat(approve(member, created.body().path("id").asText()).status()).isEqualTo(403);
    }

    @Test
    void a_person_under_a_hold_is_flagged_in_the_preview_and_the_daily_limit_applies() {
        User[] admins = new User[2];
        Organization org = organizationWithPeople("batch-c", 8, admins);
        List<User> all = students(org, 6);
        Map<String, Object> hold = new HashMap<>();
        hold.put("user_id", all.get(0).getId().toString());
        hold.put("reason_code", "AUDIT");
        hold.put("justification", "audit");
        hold.put("confirmation", confirmation());
        call("POST", "/api/users/admin/privacy/retention-holds", admins[0], hold);

        Resp withHold = create(admins[0], all.subList(0, 2), "with a hold");

        assertThat(withHold.body().path("members").get(0).path("under_hold").asBoolean()
                || withHold.body().path("members").get(1).path("under_hold").asBoolean()).isTrue();

        Resp first = create(admins[0], all.subList(2, 4), "first");
        Resp second = create(admins[0], all.subList(4, 6), "second");
        for (Resp batch : List.of(first, second)) {
            String id = batch.body().path("id").asText();
            approve(admins[0], id);
            approve(admins[1], id);
        }
        String firstNumber = first.body().path("number").asText();
        String secondNumber = second.body().path("number").asText();
        assertThat(execute(admins[0], first.body().path("id").asText(), firstNumber).status()).isEqualTo(200);

        Resp limited = execute(admins[0], second.body().path("id").asText(), secondNumber);

        assertThat(limited.code()).isEqualTo("USERS_DATA_BATCH_DAILY_LIMIT");
    }
}
