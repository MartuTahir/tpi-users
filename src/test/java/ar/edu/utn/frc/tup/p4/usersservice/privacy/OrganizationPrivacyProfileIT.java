package ar.edu.utn.frc.tup.p4.usersservice.privacy;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** The privacy profile: responsible party, data contact and the optional AAIP registration. */
class OrganizationPrivacyProfileIT extends AbstractPrivacyIT {

    private Map<String, Object> profile(String registration) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("role", "CONTROLLER");
        body.put("legal_name", "UTN FRC Test");
        body.put("address", "Maestro Lopez s/n");
        body.put("data_contact", "datos@utn.example");
        body.put("aaip_registration", registration);
        return body;
    }

    @Test
    void without_a_registration_the_legend_says_it_is_pending_and_with_one_it_does_not() {
        Organization org = organization("prof-a");
        User student = person(org, Role.STUDENT);
        User admin = person(org, Role.ADMIN);

        Resp before = call("GET", "/api/users/me/privacy/overview", student, null);
        Resp saved = call("PUT", "/api/users/admin/privacy/profile", admin,
                withConfirmation(profile("RNBD-123")));
        Resp after = call("GET", "/api/users/me/privacy/overview", student, null);

        assertThat(before.body().path("aaip_status").asText()).isEqualTo("NOT_REGISTERED");
        assertThat(before.body().path("profile").path("legal_name").asText()).isEqualTo("prof-a");
        assertThat(saved.status()).isEqualTo(200);
        assertThat(after.body().path("aaip_status").asText()).isEqualTo("REGISTERED");
        assertThat(after.body().path("profile").path("aaip_registration").asText()).isEqualTo("RNBD-123");
        assertThat(after.body().path("profile").path("data_contact").asText()).isEqualTo("datos@utn.example");
    }

    @Test
    void only_the_permission_holder_changes_the_profile_and_the_change_is_audited() {
        Organization org = organization("prof-b");
        User admin = person(org, Role.ADMIN);
        User professor = person(org, Role.PROFESSOR);

        assertThat(call("PUT", "/api/users/admin/privacy/profile", professor,
                withConfirmation(profile(null))).status()).isEqualTo(403);
        assertThat(call("PUT", "/api/users/admin/privacy/profile", admin,
                withConfirmation(profile(null))).status()).isEqualTo(200);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM privacy_audit_entries WHERE chain_key = ? "
                + "AND action = 'PROFILE_CHANGED'", Integer.class, "audit:" + org.getId())).isEqualTo(1);
    }

    @Test
    void an_invalid_role_is_refused() {
        Organization org = organization("prof-c");
        User admin = person(org, Role.ADMIN);
        Map<String, Object> body = profile(null);
        body.put("role", "OWNER");

        assertThat(call("PUT", "/api/users/admin/privacy/profile", admin, withConfirmation(body)).status())
                .isEqualTo(400);
    }

    @Test
    void the_public_endpoint_serves_the_terms_and_the_contact_without_a_session() throws Exception {
        Organization org = organization("prof-d");
        User admin = person(org, Role.ADMIN);
        call("PUT", "/api/users/admin/privacy/profile", admin, withConfirmation(profile(null)));

        HttpResponse<String> response = HttpClient.newHttpClient().send(HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + "/api/users/public/organizations/"
                        + org.getSlug() + "/retention-terms")).GET().build(),
                HttpResponse.BodyHandlers.ofString());

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("datos@utn.example").contains("users.login_history")
                .contains("\"organization_slug\":\"" + org.getSlug() + "\"");
    }
}
