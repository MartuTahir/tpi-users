package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.shared.events.CohortInvitationProgressPayload;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.CohortInvitationsClassifiedPayload;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.CohortInvitationsRequestedPayload;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.NotificationEventPublisher;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Golden fixtures shared with Cursos. They pin the camelCase payload shape of
 * E1/E2/E3 and the E4 mail request, so a rename on our side fails here instead
 * of in the other team's consumer. The last test documents the known
 * Notificaciones casing mismatch (issue #96): it is NOT fixed here.
 */
class InvitationContractTest {

    private static final ObjectMapper CAMEL = JsonMapper.builder()
            .addModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
            .build();

    private JsonNode fixture(String name) throws Exception {
        try (InputStream in = getClass().getResourceAsStream("/contracts/" + name)) {
            return CAMEL.readTree(in);
        }
    }

    @Test
    void the_E1_fixture_binds_to_our_request_record() throws Exception {
        JsonNode root = fixture("cohort-invitations-requested.json");

        CohortInvitationsRequestedPayload batch =
                CAMEL.treeToValue(root.get("payload"), CohortInvitationsRequestedPayload.class);

        assertThat(root.get("producer").asText()).isEqualTo("tema-02-cursos-matricula");
        assertThat(batch.batchId()).isEqualTo(UUID.fromString("b1a2c3d4-e5f6-47a8-9b0c-1d2e3f4a5b6c"));
        assertThat(batch.courseName()).isEqualTo("Programacion IV");
        assertThat(batch.linkTtlSeconds()).isEqualTo(604800);
        assertThat(batch.resend()).isFalse();
        assertThat(batch.entries()).hasSize(2);
        assertThat(batch.entries().get(0).email()).isEqualTo("ana@utn.edu.ar");
    }

    @Test
    void the_E2_fixture_binds_to_our_classified_record_and_serializes_back_the_same_shape() throws Exception {
        JsonNode payload = fixture("cohort-invitations-classified.json").get("payload");

        CohortInvitationsClassifiedPayload classified =
                CAMEL.treeToValue(payload, CohortInvitationsClassifiedPayload.class);
        JsonNode serialized = CAMEL.readTree(CAMEL.writeValueAsString(classified));

        assertThat(classified.entries()).hasSize(3);
        assertThat(classified.entries().get(2).kind()).isEqualTo("SKIPPED");
        assertThat(classified.entries().get(2).reason()).isEqualTo("NOT_A_STUDENT");
        assertThat(classified.entries().get(2).expiresAt()).isNull();
        assertThat(serialized).isEqualTo(payload);
    }

    @Test
    void the_E3_fixture_binds_to_our_progress_record() throws Exception {
        JsonNode payload = fixture("cohort-invitation-progress.json").get("payload");

        CohortInvitationProgressPayload progress =
                CAMEL.treeToValue(payload, CohortInvitationProgressPayload.class);

        assertThat(progress.step()).isEqualTo("REDEEMED");
        assertThat(progress.userId()).isNotNull();
        assertThat(progress.rosterEntryId()).isEqualTo(
                UUID.fromString("11111111-2222-3333-4444-555555555555"));
    }

    @Test
    void the_E4_fixture_binds_to_our_mail_request_record() throws Exception {
        JsonNode payload = fixture("cohort-invitation-mail-requested.json").get("payload");

        NotificationEventPublisher.MailRequestedPayload mail =
                CAMEL.treeToValue(payload, NotificationEventPublisher.MailRequestedPayload.class);

        assertThat(mail.to()).isEqualTo("bruno@utn.edu.ar");
        assertThat(mail.correlationId())
                .isEqualTo("66666666-7777-8888-9999-000000000000");
        assertThat(mail.variables()).containsEntry("materia", "Programacion IV");
    }

    @Test
    void our_payloads_never_leak_snake_case_names() throws Exception {
        JsonNode classified = CAMEL.readTree(CAMEL.writeValueAsString(
                CAMEL.treeToValue(fixture("cohort-invitations-classified.json").get("payload"),
                        CohortInvitationsClassifiedPayload.class)));
        JsonNode mail = CAMEL.readTree(CAMEL.writeValueAsString(
                CAMEL.treeToValue(fixture("cohort-invitation-mail-requested.json").get("payload"),
                        NotificationEventPublisher.MailRequestedPayload.class)));

        assertThat(classified.toString())
                .contains("rosterEntryId").contains("expiresAt")
                .doesNotContain("roster_entry_id").doesNotContain("expires_at");
        assertThat(mail.toString()).contains("correlationId").doesNotContain("correlation_id");
    }

    @Test
    void with_a_snake_case_mapper_the_correlation_id_does_not_bind_documenting_issue_96() throws Exception {
        // tpi-notifications configures SNAKE_CASE globally (issue #96). This
        // pins the known mismatch as data; the fix belongs to Notifications,
        // not to Usuarios: our payloads stay camelCase like Cursos'.
        ObjectMapper snake = JsonMapper.builder()
                .addModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
                .disable(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
                .build();
        JsonNode payload = fixture("cohort-invitation-mail-requested.json").get("payload");

        NotificationEventPublisher.MailRequestedPayload mail =
                snake.treeToValue(payload, NotificationEventPublisher.MailRequestedPayload.class);

        assertThat(mail.to()).isEqualTo("bruno@utn.edu.ar");
        assertThat(mail.correlationId()).isNull();
    }
}
