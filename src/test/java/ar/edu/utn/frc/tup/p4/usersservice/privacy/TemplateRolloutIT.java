package ar.edu.utn.frc.tup.p4.usersservice.privacy;

import ar.edu.utn.frc.tup.p4.usersservice.privacy.automation.TemplateRolloutListener;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.automation.TemplateRolloutService;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.PrivacyEventPoisonException;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

import java.time.Duration;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** A template rollout is complete when every integrated service applied it, and fails when some stay silent. */
@TestPropertySource(properties = "users.privacy.events.consume-enabled=true")
class TemplateRolloutIT extends AbstractPrivacyIT {

    @Autowired TemplateRolloutListener listener;
    @Autowired TemplateRolloutService rollouts;

    @AfterEach
    void only_users_is_expected() {
        jdbc.update("DELETE FROM privacy_expected_services WHERE service IN ('course', 'market')");
    }

    private void integrated(String service) {
        jdbc.update("INSERT INTO privacy_expected_services (service, integrated, enabled, updated_at) VALUES "
                + "(?, TRUE, TRUE, NOW(6)) ON DUPLICATE KEY UPDATE integrated = TRUE, enabled = TRUE", service);
    }

    private String publishedTemplate(Organization org, int daysAgo) {
        String id = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO retention_templates (id, scope_key, version, status, created_by, published_at, "
                + "created_at) VALUES (?, ?, 1000 + FLOOR(RAND() * 100000), 'PUBLISHED', ?, "
                + "DATE_SUB(NOW(6), INTERVAL ? DAY), NOW(6))", id, org.getId().toString(), UUID.randomUUID().toString(),
                daysAgo);
        return id;
    }

    private static String applied(String producer, String templateId) {
        return """
               {"event_id":"%s","event_type":"RETENTION_TEMPLATE_APPLIED","event_version":1,
                "timestamp":"2026-11-08T12:00:00Z","producer":"%s","payload":{"template_id":"%s"}}
               """.formatted(UUID.randomUUID(), producer, templateId);
    }

    private int announced(String type, String templateId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM privacy_pending_events WHERE event_type = ? AND "
                + "payload LIKE ?", Integer.class, type, "%" + templateId + "%");
    }

    @Test
    void the_rollout_completes_once_when_every_integrated_service_applied_the_template() {
        integrated("course");
        integrated("market");
        String template = publishedTemplate(organization("rollout-a"), 0);

        listener.consume(applied("course-service", template));
        assertThat(announced("RETENTION_TEMPLATE_ROLLOUT_COMPLETED", template)).isZero();
        listener.consume(applied("market-service", template));
        listener.consume(applied("market-service", template));

        assertThat(announced("RETENTION_TEMPLATE_ROLLOUT_COMPLETED", template)).isEqualTo(1);
        assertThatThrownBy(() -> listener.consume(applied("billing-service", template)))
                .isInstanceOf(PrivacyEventPoisonException.class);
    }

    @Test
    void a_rollout_that_stays_incomplete_is_announced_as_failed_once() {
        integrated("course");
        integrated("market");
        String template = publishedTemplate(organization("rollout-b"), 10);
        listener.consume(applied("course-service", template));

        rollouts.failStale(Duration.ofDays(7));
        rollouts.failStale(Duration.ofDays(7));

        assertThat(announced("RETENTION_TEMPLATE_ROLLOUT_FAILED", template)).isEqualTo(1);
        assertThat(announced("RETENTION_TEMPLATE_ROLLOUT_COMPLETED", template)).isZero();
    }
}
