package ar.edu.utn.frc.tup.p4.usersservice.privacy.operations;

import ar.edu.utn.frc.tup.p4.usersservice.privacy.audit.PrivacyAuditService;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.audit.PrivacyScope;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.OperationsDtos.ServiceView;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.requests.PrivacyAdminService.Actor;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.security.PrivacyStrongConfirmation;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.security.PrivacyStrongConfirmation.Confirmation;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;

/**
 * The services the orchestrator waits for: who takes part, in which flows and how long to wait for an answer
 * before sending the order again. users itself is always part of it. Only the platform changes the list, with a
 * strong confirmation, and every change is audited.
 */
@SuppressWarnings({"PMD.CommentSize", "PMD.AvoidDuplicateLiterals"})
@Service
public class PrivacyServiceRegistry {

    /** Status: part of every execution and answering. */
    public static final String ENABLED = "ENABLED";

    /** Status: part of the list but not answering yet; the person is told it is pending. */
    public static final String PENDING = "PENDING_INTEGRATION";

    /** Status: left out. */
    public static final String DISABLED = "DISABLED";

    /** Name of this service, which cannot be disabled. */
    private static final String SELF = "users";

    /** Flows a service can take part in. */
    private static final Set<String> FLOWS = Set.of("ERASURE", "ACCESS", "RECTIFICATION", "HOLD", "OBJECTION");

    /** Statuses a caller may set. */
    private static final Set<String> STATUSES = Set.of(ENABLED, PENDING, DISABLED);

    /** JDBC access. */
    private final JdbcTemplate jdbc;

    /** Strong confirmation. */
    private final PrivacyStrongConfirmation confirmation;

    /** Audit chains. */
    private final PrivacyAuditService audit;

    /** Transactions. */
    private final TransactionTemplate transaction;

    /** Clock. */
    private final Clock clock;

    /**
     * @param jdbcTemplate JDBC access
     * @param strong       strong confirmation
     * @param auditService audit chains
     * @param transactions transaction manager
     * @param systemClock  clock
     */
    public PrivacyServiceRegistry(JdbcTemplate jdbcTemplate, PrivacyStrongConfirmation strong,
                                  PrivacyAuditService auditService, PlatformTransactionManager transactions,
                                  Clock systemClock) {
        this.jdbc = jdbcTemplate;
        this.confirmation = strong;
        this.audit = auditService;
        this.transaction = new TransactionTemplate(transactions);
        this.clock = systemClock;
    }

    /** @return the expected services, by name */
    public List<ServiceView> list() {
        return jdbc.query("SELECT service, integrated, enabled, flows, response_timeout_hours, updated_at FROM "
                + "privacy_expected_services ORDER BY service", (rs, n) -> new ServiceView(rs.getString("service"),
                status(rs.getBoolean("enabled"), rs.getBoolean("integrated")),
                List.of(rs.getString("flows").split(",")), rs.getInt("response_timeout_hours"),
                rs.getObject("updated_at", LocalDateTime.class).toInstant(ZoneOffset.UTC)));
    }

    /**
     * Creates or changes an expected service.
     *
     * @param actor      the platform administrator
     * @param service    the service name
     * @param status     ENABLED, PENDING_INTEGRATION or DISABLED
     * @param flows      flows it takes part in, or null to keep them
     * @param timeoutHours hours before the order is sent again, or null to keep it
     * @param confirmed  password and second factor
     * @return the service after the change
     */
    public ServiceView update(Actor actor, String service, String status, List<String> flows,
                              Integer timeoutHours, Confirmation confirmed) {
        if (!service.matches("[a-z][a-z0-9-]{1,39}") || !STATUSES.contains(status)
                || (flows != null && (flows.isEmpty() || !FLOWS.containsAll(flows)))) {
            throw ApiException.validation("Invalid service, status or flows");
        }
        if (SELF.equals(service) && !ENABLED.equals(status)) {
            throw ApiException.validation("users always takes part");
        }
        confirmation.require(actor.id(), PrivacyScope.PLATFORM, confirmed, null);
        transaction.executeWithoutResult(tx -> {
            LocalDateTime now = LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
            boolean integrated = ENABLED.equals(status);
            boolean enabled = !DISABLED.equals(status);
            jdbc.update("INSERT INTO privacy_expected_services (service, integrated, enabled, updated_at) "
                    + "VALUES (?, ?, ?, ?) ON DUPLICATE KEY UPDATE integrated = VALUES(integrated), "
                    + "enabled = VALUES(enabled), updated_at = VALUES(updated_at)", service, integrated, enabled,
                    now);
            if (flows != null) {
                jdbc.update("UPDATE privacy_expected_services SET flows = ? WHERE service = ?",
                        String.join(",", flows), service);
            }
            if (timeoutHours != null) {
                jdbc.update("UPDATE privacy_expected_services SET response_timeout_hours = ? WHERE service = ?",
                        timeoutHours, service);
            }
            audit.action(PrivacyScope.PLATFORM, "EXPECTED_SERVICE_CHANGED", actor.id(), null, service,
                    "status=" + status, null);
        });
        return list().stream().filter(view -> view.service().equals(service)).findFirst().orElseThrow();
    }

    private static String status(boolean enabled, boolean integrated) {
        if (!enabled) {
            return DISABLED;
        }
        return integrated ? ENABLED : PENDING;
    }
}
