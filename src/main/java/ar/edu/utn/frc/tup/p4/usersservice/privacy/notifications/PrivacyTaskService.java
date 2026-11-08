package ar.edu.utn.frc.tup.p4.usersservice.privacy.notifications;

import ar.edu.utn.frc.tup.p4.privacy.wire.PrivacyEventTypes;
import ar.edu.utn.frc.tup.p4.privacy.wire.TaskIssuedPayload;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.audit.PrivacyScope;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.requests.ResolutionTier;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.EmailType;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.NotificationEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Tasks for admins ("My pending items"): one row per task and one per
 * recipient, a {@code PRIVACY_TASK_ISSUED} event with the recipient ids and a
 * mail with no identity. When one admin completes it, the others see it close.
 */
@SuppressWarnings({"PMD.CommentSize", "PMD.FieldDeclarationsShouldBeAtStartOfClass"})
@Service
public class PrivacyTaskService {

    /** Open task. */
    public static final String OPEN = "OPEN";

    /** Task completed by one of its recipients. */
    public static final String COMPLETED = "COMPLETED";

    /** Task made obsolete. */
    public static final String CANCELLED = "CANCELLED";

    /** Locale of the notices to admins. */
    private static final String ADMIN_LOCALE = "es";

    /** JDBC access. */
    private final JdbcTemplate jdbc;

    /** Event publisher. */
    private final PrivacyEventPublisher events;

    /** Mail requests. */
    private final NotificationEventPublisher mails;

    /** Accounts, to find the e-mail of a recipient. */
    private final UserRepository users;

    /** Clock. */
    private final Clock clock;

    /**
     * A task as an admin sees it.
     *
     * @param id          task id
     * @param taskType    DATA_REQUEST_REVIEW, PEER_REVIEW, ...
     * @param referenceId what it is about (request id)
     * @param status      OPEN, COMPLETED or CANCELLED
     * @param urgent      the deadline passed
     * @param dueAt       deadline, or null
     * @param createdAt   when it was issued
     */
    public record TaskView(String id, String taskType, String referenceId, String status,
                           boolean urgent, Instant dueAt, Instant createdAt) { }

    /**
     * @param jdbcTemplate JDBC access
     * @param publisher    event publisher
     * @param mailSender   mail requests
     * @param userRepository accounts
     * @param timeSource   clock
     */
    public PrivacyTaskService(JdbcTemplate jdbcTemplate, PrivacyEventPublisher publisher,
                              NotificationEventPublisher mailSender, UserRepository userRepository,
                              Clock timeSource) {
        this.jdbc = jdbcTemplate;
        this.events = publisher;
        this.mails = mailSender;
        this.users = userRepository;
        this.clock = timeSource;
    }

    /**
     * Issues a task to the given admins. With no recipients nothing is
     * stored: the caller raises RESOLVER_UNAVAILABLE instead.
     *
     * @param scopeKey    organization id or PLATFORM
     * @param taskType    kind of task
     * @param referenceId what it is about
     * @param number      request number, for the mail
     * @param tier        who resolves
     * @param recipients  admins that must act (ids only)
     * @param dueAt       deadline, or null
     * @param urgent      whether the deadline already passed
     * @return the task id, or null when there was nobody to tell
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID issue(String scopeKey, String taskType, UUID referenceId, String number,
                      ResolutionTier tier, List<UUID> recipients, Instant dueAt, boolean urgent) {
        if (recipients.isEmpty()) {
            return null;
        }
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO privacy_admin_tasks (id, scope_key, task_type, reference_id, "
                + "resolver_tier, status, urgent, due_at, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                id.toString(), scopeKey, taskType, referenceId.toString(), tier.name(), OPEN, urgent,
                utc(dueAt), utc(clock.instant()));
        for (UUID recipient : recipients) {
            jdbc.update("INSERT INTO privacy_admin_task_recipients (task_id, user_id) VALUES (?, ?)",
                    id.toString(), recipient.toString());
            users.findById(recipient).ifPresent(user -> mails.send(EmailType.PRIVACY_TASK_NOTICE,
                    recipient, user.getEmail(), noticeVariables(taskType, number, dueAt)));
        }
        events.publish(PrivacyEventTypes.TASK_ISSUED, referenceId, PrivacyScope.organization(scopeKey),
                new TaskIssuedPayload(id.toString(), taskType, referenceId.toString(), scopeKey,
                        tier.name(), recipients.stream().map(UUID::toString).toList(),
                        dueAt == null ? null : dueAt.toString()));
        return id;
    }

    /**
     * Closes every open task about a reference (somebody resolved it), so it
     * leaves the pending list of the other recipients.
     *
     * @param referenceId what the tasks are about
     * @param completedBy who resolved it, or null when it became obsolete
     * @param scopeKey    organization id or PLATFORM
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void closeFor(UUID referenceId, UUID completedBy, String scopeKey) {
        List<String> open = jdbc.queryForList("SELECT id FROM privacy_admin_tasks "
                + "WHERE reference_id = ? AND status = ?", String.class, referenceId.toString(), OPEN);
        for (String taskId : open) {
            jdbc.update("UPDATE privacy_admin_tasks SET status = ?, completed_by = ?, closed_at = ? "
                    + "WHERE id = ?", completedBy == null ? CANCELLED : COMPLETED,
                    completedBy == null ? null : completedBy.toString(), utc(clock.instant()), taskId);
            Map<String, Object> payload = closePayload(taskId, referenceId, completedBy);
            events.publish(completedBy == null ? PrivacyEventTypes.TASK_CANCELLED
                            : PrivacyEventTypes.TASK_COMPLETED, referenceId,
                    PrivacyScope.organization(scopeKey), payload);
        }
    }

    /**
     * @param referenceId what the task is about
     * @param taskType    kind of task
     * @return whether such a task is still open
     */
    public boolean hasOpen(UUID referenceId, String taskType) {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM privacy_admin_tasks WHERE "
                + "reference_id = ? AND task_type = ? AND status = ?", Integer.class,
                referenceId.toString(), taskType, OPEN);
        return count != null && count > 0;
    }

    /**
     * @param userId the admin
     * @param openOnly only open tasks
     * @return the admin's tasks, newest first
     */
    public List<TaskView> mine(UUID userId, boolean openOnly) {
        return jdbc.query("SELECT t.id, t.task_type, t.reference_id, t.status, t.urgent, t.due_at, "
                + "t.created_at FROM privacy_admin_tasks t JOIN privacy_admin_task_recipients r "
                + "ON r.task_id = t.id WHERE r.user_id = ?" + (openOnly ? " AND t.status = 'OPEN'" : "")
                + " ORDER BY t.created_at DESC", (rs, row) -> new TaskView(rs.getString("id"),
                rs.getString("task_type"), rs.getString("reference_id"), rs.getString("status"),
                rs.getBoolean("urgent"), instant(rs.getObject("due_at", LocalDateTime.class)),
                instant(rs.getObject("created_at", LocalDateTime.class))), userId.toString());
    }

    private static Map<String, Object> closePayload(String taskId, UUID referenceId, UUID completedBy) {
        Map<String, Object> payload = new HashMap<>();
        payload.put("task_id", taskId);
        payload.put("reference_id", referenceId.toString());
        payload.put("completed_by", completedBy == null ? null : completedBy.toString());
        return payload;
    }

    private static Map<String, Object> noticeVariables(String taskType, String number, Instant dueAt) {
        Map<String, Object> variables = new HashMap<>();
        variables.put("taskType", taskType);
        variables.put("number", number);
        variables.put("dueAt", dueAt == null ? "" : dueAt.toString());
        variables.put("locale", ADMIN_LOCALE);
        return variables;
    }

    private static LocalDateTime utc(Instant instant) {
        return instant == null ? null : LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    private static Instant instant(LocalDateTime value) {
        return value == null ? null : value.toInstant(ZoneOffset.UTC);
    }
}
