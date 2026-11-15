package ar.edu.utn.frc.tup.p4.usersservice.privacy;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** People search of the staff intake: scoped, minimal and always logged. */
class PeopleSearchIT extends AbstractPrivacyIT {

    private static final String PATH = "/api/users/staff/privacy/people";

    private User named(Organization organization, Role role, String last, String legajo) {
        User user = person(organization, role);
        jdbc.update("UPDATE users SET first_names = 'Ana', last_names = ?, legajo = ? WHERE id = ?",
                last, legajo, user.getId().toString());
        return user;
    }

    private long searchesLogged(User staff) {
        Long count = jdbc.queryForObject("SELECT COUNT(*) FROM privacy_access_log WHERE "
                + "action = 'PEOPLE_SEARCH' AND actor_id = ?", Long.class, staff.getId().toString());
        return count == null ? 0 : count;
    }

    @Test
    void professorFindsAStudentOfTheirOrganizationWithMinimalData() {
        Organization org = organization("search");
        User professor = person(org, Role.PROFESSOR);
        String last = "Zeta" + UUID.randomUUID().toString().substring(0, 6);
        User student = named(org, Role.STUDENT, last, "98765");

        Resp byName = call("GET", PATH + "?q=" + last, professor, null);

        assertThat(byName.status()).isEqualTo(200);
        assertThat(byName.body().path("total_elements").asLong()).isEqualTo(1);
        var hit = byName.body().path("content").get(0);
        assertThat(hit.path("user_id").asText()).isEqualTo(student.getId().toString());
        assertThat(hit.path("display_name").asText()).isEqualTo("Ana " + last);
        assertThat(hit.path("legajo").asText()).isEqualTo("98765");
        assertThat(hit.path("role").asText()).isEqualTo("STUDENT");
        assertThat(hit.path("masked_email").asText()).matches("p\\*\\*\\*@utn\\.edu\\.ar");
        assertThat(hit.has("email")).isFalse();
        assertThat(call("GET", PATH + "?q=98765", professor, null).body().path("total_elements").asLong())
                .isEqualTo(1);
    }

    @Test
    void doesNotFindPeopleOfAnotherOrganizationOrInactiveOnes() {
        Organization mine = organization("mine");
        Organization other = organization("other");
        User professor = person(mine, Role.PROFESSOR);
        String last = "Omega" + UUID.randomUUID().toString().substring(0, 6);
        named(other, Role.STUDENT, last, null);
        User gone = named(mine, Role.STUDENT, last, null);
        jdbc.update("UPDATE users SET account_status = 'DEACTIVATED' WHERE id = ?", gone.getId().toString());

        Resp found = call("GET", PATH + "?q=" + last, professor, null);

        assertThat(found.status()).isEqualTo(200);
        assertThat(found.body().path("total_elements").asLong()).isZero();
    }

    @Test
    void withoutPermissionItIsForbidden() {
        Organization org = organization("deny");
        User student = person(org, Role.STUDENT);

        assertThat(call("GET", PATH + "?q=Ana", student, null).status()).isEqualTo(403);
    }

    @Test
    void shortQueryIsRejected() {
        Organization org = organization("short");
        User professor = person(org, Role.PROFESSOR);

        assertThat(call("GET", PATH + "?q=a", professor, null).status()).isEqualTo(400);
    }

    @Test
    void everySearchIsLoggedWithOnlyTheCount() {
        Organization org = organization("log");
        User professor = person(org, Role.PROFESSOR);
        String last = "Secret" + UUID.randomUUID().toString().substring(0, 6);
        named(org, Role.STUDENT, last, null);

        call("GET", PATH + "?q=" + last, professor, null);

        assertThat(searchesLogged(professor)).isEqualTo(1);
        List<String> scopes = jdbc.queryForList("SELECT scope FROM privacy_access_log WHERE "
                + "action = 'PEOPLE_SEARCH' AND actor_id = ?", String.class, professor.getId().toString());
        assertThat(scopes).containsExactly("count=1");
        Long leaked = jdbc.queryForObject("SELECT COUNT(*) FROM privacy_access_log WHERE scope LIKE ?",
                Long.class, "%" + last + "%");
        assertThat(leaked).isZero();
    }
}
