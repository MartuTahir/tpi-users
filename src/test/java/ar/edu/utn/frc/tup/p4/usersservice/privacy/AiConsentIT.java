package ar.edu.utn.frc.tup.p4.usersservice.privacy;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Objections and the AI transfer consent: start off, change only with a strong confirmation, tell the services. */
class AiConsentIT extends AbstractPrivacyIT {

    private static final String BASE = "/api/users/me/privacy";

    @Test
    void a_person_starts_without_ai_consent_and_grants_then_revokes_it_with_a_confirmation() {
        Organization org = organization("ai-a");
        User student = person(org, Role.STUDENT);

        assertThat(call("GET", BASE + "/ai-consent", student, null).body().path("granted").asBoolean()).isFalse();
        Resp unconfirmed = call("PUT", BASE + "/ai-consent", student, Map.of("granted", true));
        assertThat(unconfirmed.status()).isEqualTo(400);

        Resp granted = call("PUT", BASE + "/ai-consent", student,
                Map.of("granted", true, "confirmation", confirmation()));
        assertThat(granted.body().path("granted").asBoolean()).isTrue();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM privacy_pending_events WHERE event_type = "
                + "'AI_TRANSFER_CONSENT_GRANTED' AND aggregate_id = ?", Integer.class,
                student.getId().toString())).isEqualTo(1);

        Resp revoked = call("PUT", BASE + "/ai-consent", student,
                Map.of("granted", false, "confirmation", confirmation()));
        assertThat(revoked.body().path("granted").asBoolean()).isFalse();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM privacy_pending_events WHERE event_type = "
                + "'AI_TRANSFER_CONSENT_REVOKED' AND aggregate_id = ?", Integer.class,
                student.getId().toString())).isEqualTo(1);
    }

    @Test
    void a_seeded_objection_is_applied_at_once_and_unknown_functions_are_refused() {
        Organization org = organization("ai-b");
        User student = person(org, Role.STUDENT);

        Resp applied = call("PUT", BASE + "/objections/RANKING_VISIBILITY", student,
                Map.of("active", true, "confirmation", confirmation()));

        assertThat(applied.status()).isEqualTo(200);
        assertThat(applied.body().path("active").asBoolean()).isTrue();
        assertThat(call("GET", BASE + "/objections/RANKING_VISIBILITY", student, null).body().path("active")
                .asBoolean()).isTrue();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM privacy_pending_events WHERE event_type = "
                + "'PROCESSING_OBJECTION_REQUESTED' AND aggregate_id = ?", Integer.class,
                student.getId().toString())).isEqualTo(1);
        Resp lifted = call("PUT", BASE + "/objections/RANKING_VISIBILITY", student,
                Map.of("active", false, "confirmation", confirmation()));
        assertThat(lifted.body().path("active").asBoolean()).isFalse();
        assertThat(call("GET", BASE + "/objections/NOT_A_FUNCTION", student, null).status()).isEqualTo(400);
    }
}
