package ar.edu.utn.frc.tup.p4.usersservice.privacy;

import ar.edu.utn.frc.tup.p4.usersservice.privacy.security.PrivacyStrongConfirmation;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.security.PrivacyStrongConfirmation.Confirmation;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Duration;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Password and a fresh second factor on every action; elevation for sensitive reads. */
class PrivacyStrongConfirmationIT extends AbstractPrivacyIT {

    @Autowired PrivacyStrongConfirmation confirmation;

    private Map<String, Object> bodyWith(String password, String code) {
        return Map.of("type", "ACCESS", "confirmation",
                Map.of("password", password, "two_factor_code", code));
    }

    @Test
    void every_action_verifies_the_second_factor_and_never_trusts_the_device() {
        Organization org = organization("conf-a");
        User student = person(org, Role.STUDENT);

        assertThat(fileRequest(student, "ACCESS", null).status()).isEqualTo(201);

        verify(ephemeral, atLeastOnce()).verifySecondFactor(student.getId(), CODE);
    }

    @Test
    void a_wrong_password_a_reused_code_and_a_missing_confirmation_are_refused() {
        Organization org = organization("conf-b");
        User student = person(org, Role.STUDENT);
        doThrow(ApiException.invalidCredentials()).when(ephemeral)
                .verifySecondFactor(any(), eq("USED"));

        Resp wrongPassword = call("POST", "/api/users/me/data-requests", student,
                bodyWith("bad", CODE));
        Resp reusedCode = call("POST", "/api/users/me/data-requests", student,
                bodyWith(PASSWORD, "USED"));
        Resp missing = call("POST", "/api/users/me/data-requests", student, Map.of("type", "ACCESS"));

        assertThat(wrongPassword.status()).isEqualTo(401);
        assertThat(wrongPassword.code()).isEqualTo("USERS_INVALID_CREDENTIALS");
        assertThat(reusedCode.status()).isEqualTo(401);
        assertThat(missing.status()).isEqualTo(400);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM data_requests WHERE user_id = ?",
                Integer.class, student.getId().toString())).isZero();
    }

    @Test
    void failed_attempts_are_audited_and_the_lock_answers_429() {
        Organization org = organization("conf-c");
        User student = person(org, Role.STUDENT);
        call("POST", "/api/users/me/data-requests", student, bodyWith("bad", CODE));
        when(ephemeral.checkRateLimit(any(), eq(student.getId().toString()), any(), anyInt()))
                .thenReturn(Optional.of(Duration.ofMinutes(5)));

        Resp locked = call("POST", "/api/users/me/data-requests", student, bodyWith(PASSWORD, CODE));

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM privacy_audit_entries WHERE actor_id = ? "
                + "AND action = 'CONFIRMATION_BAD_PASSWORD' AND outcome = 'DENIED'", Integer.class,
                student.getId().toString())).isEqualTo(1);
        assertThat(locked.status()).isEqualTo(429);
    }

    @Test
    void the_typed_scope_of_an_irreversible_action_must_match() {
        Organization org = organization("conf-d");
        User admin = person(org, Role.ADMIN);

        assertThatThrownBy(() -> confirmation.require(admin.getId(), org.getId().toString(),
                new Confirmation(PASSWORD, CODE, "DR-2026-000002"), "DR-2026-000001"))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).getCode().name())
                        .isEqualTo("USERS_PRIVACY_SCOPE_MISMATCH"));
        confirmation.require(admin.getId(), org.getId().toString(),
                new Confirmation(PASSWORD, CODE, " dr-2026-000001 "), "DR-2026-000001");
    }

    @Test
    void a_resolver_without_totp_is_refused() {
        Organization org = organization("conf-e");
        User student = person(org, Role.STUDENT);
        User admin = person(org, Role.ADMIN);
        String id = fileRequest(student, "ACCESS", null).body().path("id").asText();
        when(authPort.isTotpActive(admin.getId())).thenReturn(false);

        Resp review = call("POST", "/api/users/admin/privacy/data-requests/" + id + "/review", admin,
                withConfirmation(Map.of()));

        assertThat(review.status()).isEqualTo(403);
        assertThat(review.code()).isEqualTo("USERS_PRIVACY_TOTP_REQUIRED");
    }

    @Test
    void the_identity_needs_an_elevation_that_expires() {
        Organization org = organization("conf-f");
        User student = person(org, Role.STUDENT);
        User admin = person(org, Role.ADMIN);
        String id = fileRequest(student, "ACCESS", null).body().path("id").asText();
        String path = "/api/users/admin/privacy/data-requests/" + id;

        Resp plain = call("GET", path, admin, null);
        Resp elevation = call("POST", "/api/users/admin/privacy/elevation", admin,
                withConfirmation(Map.of()));
        Resp elevated = call("GET", path, admin, null);
        jdbc.update("UPDATE privacy_elevations SET expires_at = DATE_SUB(NOW(6), INTERVAL 1 MINUTE) "
                + "WHERE user_id = ?", admin.getId().toString());
        Resp expired = call("GET", path, admin, null);

        assertThat(plain.body().path("identity").isNull()).isTrue();
        assertThat(elevation.status()).isEqualTo(200);
        assertThat(elevated.body().path("identity").path("email").asText()).isEqualTo(student.getEmail());
        assertThat(expired.body().path("identity").isNull()).isTrue();
    }
}
