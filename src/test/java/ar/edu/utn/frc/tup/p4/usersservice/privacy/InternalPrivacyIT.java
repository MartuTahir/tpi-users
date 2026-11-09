package ar.edu.utn.frc.tup.p4.usersservice.privacy;

import ar.edu.utn.frc.tup.p4.usersservice.shared.security.IdentityHeaders;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** The read endpoints for the other services need their own scope. */
class InternalPrivacyIT extends AbstractPrivacyIT {

    private HttpResponse<String> get(String path, String scope) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + "/api/users/internal/privacy/" + path))
                .header(IdentityHeaders.PRINCIPAL_TYPE, "service")
                .header(IdentityHeaders.SERVICE_ID, "course-service");
        if (scope != null) {
            request.header(IdentityHeaders.SERVICE_SCOPES, scope);
        }
        return HttpClient.newHttpClient().send(request.GET().build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void active_holds_are_listed_for_a_service_with_the_scope() throws Exception {
        Organization org = organization("internal-a");
        User student = person(org, Role.STUDENT);
        User admin = person(org, Role.ADMIN);
        Map<String, Object> body = new HashMap<>();
        body.put("user_id", student.getId().toString());
        body.put("reason_code", "AUDIT");
        body.put("justification", "audit in progress");
        body.put("confirmation", confirmation());
        assertThat(call("POST", "/api/users/admin/privacy/retention-holds", admin, body).status()).isEqualTo(200);

        HttpResponse<String> allowed = get("retention-holds/active", "users.retention-holds.read");

        assertThat(allowed.statusCode()).isEqualTo(200);
        assertThat(allowed.body()).contains(student.getId().toString());
        assertThat(get("retention-holds/active", null).statusCode()).isEqualTo(403);
        assertThat(get("retention-holds/active", "users.privacy-export.write").statusCode()).isEqualTo(403);
    }

    @Test
    void the_template_of_an_institution_needs_its_scope() throws Exception {
        Organization org = organization("internal-b");

        HttpResponse<String> allowed = get("retention-templates/" + org.getId() + "/current",
                "users.retention-templates.read");

        assertThat(allowed.statusCode()).isEqualTo(200);
        assertThat(allowed.body()).contains("terms");
        assertThat(get("retention-templates/" + org.getId() + "/current", "users.retention-holds.read")
                .statusCode()).isEqualTo(403);
    }
}
