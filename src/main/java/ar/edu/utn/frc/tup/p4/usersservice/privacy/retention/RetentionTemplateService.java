package ar.edu.utn.frc.tup.p4.usersservice.privacy.retention;

import ar.edu.utn.frc.tup.p4.usersservice.privacy.audit.PrivacyAuditService;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.audit.PrivacyScope;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.OperationsDtos.TemplateDiff;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.OperationsDtos.TemplateVersionView;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos.FloorBody;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos.TemplateResponse;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos.TermBody;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.notifications.PrivacyEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.notifications.PrivacyTaskService;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.requests.ResolutionTier;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.requests.ResolverPolicy;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.retention.RetentionFloorPolicy.Floor;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.UsersErrorCode;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.AdministratorGuard;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.LastOrgAdminRule;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.HashMap;
import java.util.Objects;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Versioned retention templates, per organization or for the platform. A
 * draft is validated against the platform floors; a category C term below the
 * recommended one needs a justification and a second admin of the
 * organization before it can be published (never replaced by a super admin).
 * Publishing is switched off until PP-12 (notifying members) is resolved.
 */
// Javadoc keeps one line per @param.
@SuppressWarnings({"PMD.CommentSize", "PMD.GodClass", "PMD.CouplingBetweenObjects", "PMD.AvoidDuplicateLiterals",
        "PMD.AvoidInstantiatingObjectsInLoops"})
@Service
public class RetentionTemplateService {

    /** Template draft. */
    public static final String DRAFT = "DRAFT";

    /** Template waiting for the second admin. */
    public static final String PENDING_APPROVAL = "PENDING_APPROVAL";

    /** Template in force. */
    public static final String PUBLISHED = "PUBLISHED";

    /** Replaced template. */
    public static final String ARCHIVED = "ARCHIVED";

    /** Task of the second approver. */
    public static final String TASK_SECOND_APPROVAL = "TEMPLATE_SECOND_APPROVAL";

    /** Permission to edit and publish organization templates. */
    private static final String ORG_RETENTION_WRITE = "users.retention.write";

    /** Category of a data key. */
    private static final String CATEGORY = "category";

    /** End actions each category admits. */
    private static final Map<Character, Set<String>> ACTIONS = Map.of(
            'A', Set.of("DELETE"), 'B', Set.of("DISSOCIATE", "DELETE"),
            'C', Set.of("ANONYMIZE", "DELETE"), 'D', Set.of("ANONYMIZE"));

    /** JDBC access. */
    private final JdbcTemplate jdbc;

    /** Audit chains. */
    private final PrivacyAuditService audit;

    /** Events. */
    private final PrivacyEventPublisher events;

    /** Tasks for admins. */
    private final PrivacyTaskService tasks;

    /** Holders of the organization admin pack. */
    private final AdministratorGuard administrators;

    /** Permission checks. */
    private final ResolverPolicy policy;

    /** Clock. */
    private final Clock clock;

    /** Whether publishing is on (PP-12). */
    private final boolean publishEnabled;

    /**
     * @param jdbcTemplate JDBC access
     * @param auditService audit chains
     * @param publisher    events
     * @param taskService  tasks for admins
     * @param adminGuard   holders of the organization admin pack
     * @param resolverPolicy permission checks
     * @param timeSource   clock
     * @param publish      whether publishing is on
     */
    public RetentionTemplateService(JdbcTemplate jdbcTemplate, PrivacyAuditService auditService,
                                    PrivacyEventPublisher publisher, PrivacyTaskService taskService,
                                    AdministratorGuard adminGuard, ResolverPolicy resolverPolicy,
                                    Clock timeSource,
                                    @Value("${users.privacy.templates.publish-enabled:false}")
                                    boolean publish) {
        this.jdbc = jdbcTemplate;
        this.audit = auditService;
        this.events = publisher;
        this.tasks = taskService;
        this.administrators = adminGuard;
        this.policy = resolverPolicy;
        this.clock = timeSource;
        this.publishEnabled = publish;
    }

    /**
     * What applies today: the published template over the catalog defaults.
     *
     * @param scopeKey organization id or PLATFORM
     * @return the effective terms
     */
    @Transactional(readOnly = true)
    public TemplateResponse current(String scopeKey) {
        Map<String, Object> published = latest(scopeKey, PUBLISHED);
        return response(published, published == null ? "DEFAULTS" : PUBLISHED);
    }

    /**
     * @param scopeKey organization id or PLATFORM
     * @return the draft being edited, or the effective terms when there is none
     */
    @Transactional(readOnly = true)
    public TemplateResponse draftOrCurrent(String scopeKey) {
        Map<String, Object> draft = latest(scopeKey, PENDING_APPROVAL);
        if (draft == null) {
            draft = latest(scopeKey, DRAFT);
        }
        return draft == null ? current(scopeKey) : response(draft, (String) draft.get("status"));
    }

    /**
     * Saves a draft after validating every changed term against the floors.
     *
     * @param scopeKey      organization id or PLATFORM
     * @param actorId       who edits
     * @param changes       the terms to change
     * @param justification why a C term goes below the recommended one
     * @return the draft
     */
    @Transactional
    public TemplateResponse saveDraft(String scopeKey, UUID actorId, List<TermBody> changes,
                                      String justification) {
        Map<String, Map<String, Object>> catalog = catalog();
        Map<String, Integer> published = termDays(latest(scopeKey, PUBLISHED));
        boolean needsSecond = false;
        boolean needsJustification = false;
        for (TermBody change : changes) {
            Map<String, Object> entry = catalog.get(change.dataKey());
            if (entry == null) {
                throw ApiException.validation("Unknown data key: " + change.dataKey());
            }
            char category = ((String) entry.get(CATEGORY)).charAt(0);
            RetentionFloorPolicy.Verdict verdict = RetentionFloorPolicy.check(category,
                    change.termDays(), floor(category),
                    Boolean.TRUE.equals(entry.get("fixed_term")) ? (Integer) entry.get("term_days") : null,
                    published.getOrDefault(change.dataKey(), (Integer) entry.get("term_days")));
            if (!verdict.allowed()) {
                throw ApiException.privacy(UsersErrorCode.USERS_RETENTION_TERM_REFUSED,
                        "Term refused", "The term breaks the platform floors.",
                        Map.of("reason", verdict.reason(), "data_key", change.dataKey()));
            }
            checkAction(change, category);
            needsSecond |= verdict.needsSecondApproval() && !PrivacyScope.PLATFORM.equals(scopeKey);
            needsJustification |= verdict.needsJustification();
        }
        if (needsJustification && (justification == null || justification.isBlank())) {
            throw ApiException.validation("A term below the recommended or longer than the published "
                    + "one needs a justification.");
        }
        return storeDraft(scopeKey, actorId, changes, justification, needsSecond, catalog);
    }

    /**
     * Publishes the draft, or asks the second admin first when it needs one.
     *
     * @param scopeKey organization id or PLATFORM
     * @param actorId  who publishes
     * @return the template after the call (PUBLISHED or PENDING_APPROVAL)
     */
    @Transactional
    public TemplateResponse publish(String scopeKey, UUID actorId) {
        if (!publishEnabled) {
            throw invalid("PUBLISH_DISABLED");
        }
        Map<String, Object> draft = latest(scopeKey, DRAFT);
        if (draft == null) {
            throw invalid("NO_DRAFT");
        }
        String id = (String) draft.get("id");
        if (Boolean.TRUE.equals(draft.get("needs_second_approval"))) {
            List<UUID> approvers = approvers(scopeKey, actorId);
            if (approvers.isEmpty()) {
                throw ApiException.privacy(UsersErrorCode.USERS_RETENTION_SECOND_APPROVER_REQUIRED,
                        "Second approver required", "Another admin of the organization must approve.",
                        Map.of());
            }
            jdbc.update("UPDATE retention_templates SET status = ? WHERE id = ?", PENDING_APPROVAL, id);
            audit.action(scopeKey, "TEMPLATE_SENT_FOR_APPROVAL", actorId, null, id, null, null);
            tasks.issue(scopeKey, TASK_SECOND_APPROVAL, UUID.fromString(id),
                    String.valueOf(draft.get("version")), ResolutionTier.ORGANIZATION, approvers,
                    null, false);
            return draftOrCurrent(scopeKey);
        }
        return doPublish(scopeKey, id, actorId, null);
    }

    /**
     * The second admin approves a template waiting for it.
     *
     * @param scopeKey organization id or PLATFORM
     * @param actorId  the second admin (never the one who created it)
     * @return the published template
     */
    @Transactional
    public TemplateResponse approve(String scopeKey, UUID actorId) {
        Map<String, Object> pending = latest(scopeKey, PENDING_APPROVAL);
        if (pending == null) {
            throw invalid("NOT_PENDING");
        }
        if (actorId.toString().equals(pending.get("created_by"))) {
            throw ApiException.accessDenied();
        }
        if (!approvers(scopeKey, UUID.fromString((String) pending.get("created_by"))).contains(actorId)) {
            throw ApiException.accessDenied();
        }
        return doPublish(scopeKey, (String) pending.get("id"), UUID.fromString(
                (String) pending.get("created_by")), actorId);
    }

    /**
     * @return the platform floors, one per category
     */
    @Transactional(readOnly = true)
    public List<FloorBody> floors() {
        return floorList();
    }

    /**
     * @param scopeKey organization id or PLATFORM
     * @return the versions of the template of that scope, newest first
     */
    @Transactional(readOnly = true)
    public List<TemplateVersionView> versions(String scopeKey) {
        return jdbc.query("SELECT version, status, created_by, published_at FROM retention_templates WHERE "
                + "scope_key = ? ORDER BY version DESC", (rs, n) -> new TemplateVersionView(rs.getInt("version"),
                rs.getString("status"), rs.getString("created_by"),
                rs.getObject("published_at", LocalDateTime.class) == null ? null
                        : rs.getObject("published_at", LocalDateTime.class)
                        .toInstant(ZoneOffset.UTC)), scopeKey);
    }

    /**
     * Terms that differ between two versions of the template of a scope.
     *
     * @param scopeKey organization id or PLATFORM
     * @param from     first version
     * @param to       second version
     * @return the data keys whose term changed, was added or was removed
     */
    @Transactional(readOnly = true)
    public TemplateDiff diff(String scopeKey, int from, int to) {
        Map<String, Integer> before = termsOf(scopeKey, from);
        Map<String, Integer> after = termsOf(scopeKey, to);
        Map<String, Map<String, Integer>> changes = new TreeMap<>();
        Set<String> keys = new TreeSet<>(before.keySet());
        keys.addAll(after.keySet());
        for (String key : keys) {
            Integer a = before.get(key);
            Integer b = after.get(key);
            if (!Objects.equals(a, b)) {
                Map<String, Integer> change = new LinkedHashMap<>();
                change.put("from", a);
                change.put("to", b);
                changes.put(key, change);
            }
        }
        return new TemplateDiff(from, to, changes);
    }

    private Map<String, Integer> termsOf(String scopeKey, int version) {
        List<String> ids = jdbc.queryForList("SELECT id FROM retention_templates WHERE scope_key = ? AND "
                + "version = ?", String.class, scopeKey, version);
        if (ids.isEmpty()) {
            throw ApiException.privacy(UsersErrorCode.USERS_RETENTION_TEMPLATE_INVALID_STATE, "Unknown version",
                    "The template has no such version.", Map.of("version", version));
        }
        Map<String, Integer> terms = new HashMap<>();
        jdbc.query("SELECT data_key, term_days FROM retention_template_terms WHERE template_id = ?",
                rs -> {
                    terms.put(rs.getString(1), rs.getInt(2));
                }, ids.get(0));
        return terms;
    }

    private List<FloorBody> floorList() {
        return jdbc.query("SELECT category, min_days, recommended_days FROM retention_floors "
                + "ORDER BY category", (rs, row) -> new FloorBody(rs.getString("category"),
                rs.getInt("min_days"), rs.getInt("recommended_days")));
    }

    /**
     * Replaces the platform floors. A is always 0; B and D never 0; the
     * recommended term is never below the minimum.
     *
     * @param floors  the new floors
     * @param actorId who changes them
     * @return the stored floors
     */
    @Transactional
    public List<FloorBody> replaceFloors(List<FloorBody> floors, UUID actorId) {
        for (FloorBody floor : floors) {
            char category = floor.category().isEmpty() ? '?' : floor.category().charAt(0);
            boolean valid = ACTIONS.containsKey(category) && floor.recommendedDays() >= floor.minDays()
                    && floor.minDays() >= (category == 'A' ? 0 : 1)
                    && (category != 'A' || floor.recommendedDays() == 0);
            if (!valid) {
                throw ApiException.validation("Invalid floor for category " + floor.category());
            }
            jdbc.update("UPDATE retention_floors SET min_days = ?, recommended_days = ?, "
                    + "updated_by = ?, updated_at = ? WHERE category = ?", floor.minDays(),
                    floor.recommendedDays(), actorId.toString(), now(), floor.category());
        }
        audit.action(PrivacyScope.PLATFORM, "FLOORS_CHANGED", actorId, null, "floors",
                "categories=" + floors.size(), null);
        return floors();
    }

    private TemplateResponse doPublish(String scopeKey, String id, UUID creator, UUID approver) {
        jdbc.update("UPDATE retention_templates SET status = ? WHERE scope_key = ? AND status = ?",
                ARCHIVED, scopeKey, PUBLISHED);
        jdbc.update("UPDATE retention_templates SET status = ?, published_at = ?, second_approver = ? "
                + "WHERE id = ?", PUBLISHED, now(), approver == null ? null : approver.toString(), id);
        Integer version = jdbc.queryForObject("SELECT version FROM retention_templates WHERE id = ?",
                Integer.class, id);
        UUID organization = PrivacyScope.organization(scopeKey);
        if (organization != null) {
            jdbc.update("UPDATE organizations SET retention_template_id = ?, "
                    + "retention_template_version = ? WHERE id = ?", id, version,
                    organization.toString());
        }
        audit.action(scopeKey, "TEMPLATE_PUBLISHED", approver == null ? creator : approver, null, id,
                "version=" + version, null);
        tasks.closeFor(UUID.fromString(id), approver, scopeKey);
        events.publish("RETENTION_TEMPLATE_PUBLISHED", UUID.fromString(id), organization,
                Map.of("template_id", id, "version", version, "institution_id", scopeKey));
        return current(scopeKey);
    }

    private TemplateResponse storeDraft(String scopeKey, UUID actorId, List<TermBody> changes,
                                        String justification, boolean needsSecond,
                                        Map<String, Map<String, Object>> catalog) {
        jdbc.update("DELETE FROM retention_template_terms WHERE template_id IN (SELECT id FROM "
                + "retention_templates WHERE scope_key = ? AND status IN (?, ?))", scopeKey, DRAFT,
                PENDING_APPROVAL);
        jdbc.update("DELETE FROM retention_templates WHERE scope_key = ? AND status IN (?, ?)",
                scopeKey, DRAFT, PENDING_APPROVAL);
        Integer max = jdbc.queryForObject("SELECT COALESCE(MAX(version), 0) FROM retention_templates "
                + "WHERE scope_key = ?", Integer.class, scopeKey);
        String id = UUID.randomUUID().toString();
        String justificationId = justification == null || justification.isBlank() ? null
                : audit.storeJustification(scopeKey, justification);
        jdbc.update("INSERT INTO retention_templates (id, scope_key, version, status, created_by, "
                + "needs_second_approval, created_at, created_justification_id) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?)", id, scopeKey, (max == null ? 0 : max) + 1, DRAFT,
                actorId.toString(), needsSecond, now(), justificationId);
        for (TermBody change : changes) {
            Map<String, Object> entry = catalog.get(change.dataKey());
            jdbc.update("INSERT INTO retention_template_terms (template_id, data_key, term_days, "
                    + "trigger_event, action, justification_id) VALUES (?, ?, ?, ?, ?, ?)", id,
                    change.dataKey(), change.termDays(),
                    change.triggerEvent() == null ? entry.get("trigger_event") : change.triggerEvent(),
                    change.action() == null ? entry.get("action") : change.action(), justificationId);
        }
        audit.action(scopeKey, "TEMPLATE_DRAFT_SAVED", actorId, null, id,
                "terms=" + changes.size(), null);
        return draftOrCurrent(scopeKey);
    }

    private void checkAction(TermBody change, char category) {
        if (change.action() != null && !ACTIONS.get(category).contains(change.action())) {
            throw ApiException.validation("Action " + change.action() + " is not allowed for category "
                    + category);
        }
    }

    private List<UUID> approvers(String scopeKey, UUID creator) {
        UUID organization = PrivacyScope.organization(scopeKey);
        if (organization == null) {
            return List.of();
        }
        return administrators.states(organization).stream()
                .filter(LastOrgAdminRule.AdminState::qualifies)
                .map(LastOrgAdminRule.AdminState::accountId)
                .filter(id -> !id.equals(creator))
                .filter(id -> policy.holds(id, ORG_RETENTION_WRITE)).toList();
    }

    private Map<String, Object> latest(String scopeKey, String status) {
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT * FROM retention_templates "
                + "WHERE scope_key = ? AND status = ? ORDER BY version DESC LIMIT 1", scopeKey, status);
        return rows.isEmpty() ? null : rows.get(0);
    }

    private Map<String, Integer> termDays(Map<String, Object> template) {
        Map<String, Integer> days = new LinkedHashMap<>();
        if (template != null) {
            jdbc.query("SELECT data_key, term_days FROM retention_template_terms WHERE template_id = ?",
                    rs -> {
                        days.put(rs.getString(1), rs.getInt(2));
                    }, template.get("id"));
        }
        return days;
    }

    private Map<String, Map<String, Object>> catalog() {
        Map<String, Map<String, Object>> catalog = new LinkedHashMap<>();
        jdbc.queryForList("SELECT data_key, category, trigger_event, action, term_days, fixed_term "
                + "FROM privacy_data_catalog ORDER BY data_key")
                .forEach(row -> catalog.put((String) row.get("data_key"), row));
        return catalog;
    }

    private Floor floor(char category) {
        Map<String, Object> row = jdbc.queryForMap("SELECT min_days, recommended_days FROM "
                + "retention_floors WHERE category = ?", String.valueOf(category));
        return new Floor(((Number) row.get("min_days")).intValue(),
                ((Number) row.get("recommended_days")).intValue());
    }

    private TemplateResponse response(Map<String, Object> template, String status) {
        Map<String, Integer> overrideDays = new LinkedHashMap<>();
        Map<String, Map<String, Object>> overrides = new LinkedHashMap<>();
        if (template != null) {
            jdbc.queryForList("SELECT data_key, term_days, trigger_event, action FROM "
                    + "retention_template_terms WHERE template_id = ?", template.get("id"))
                    .forEach(row -> overrides.put((String) row.get("data_key"), row));
        }
        overrideDays.putAll(termDays(template));
        List<TermBody> terms = new ArrayList<>();
        catalog().forEach((key, entry) -> {
            Map<String, Object> override = overrides.get(key);
            Map<String, Object> source = override == null ? entry : override;
            terms.add(new TermBody(key, ((Number) source.get("term_days")).intValue(),
                    (String) source.get("trigger_event"), (String) source.get("action"),
                    (String) entry.get(CATEGORY)));
        });
        return new TemplateResponse(template == null ? null : (String) template.get("id"),
                template == null ? null : ((Number) template.get("version")).intValue(), status,
                template != null && Boolean.TRUE.equals(template.get("needs_second_approval")), terms);
    }

    private LocalDateTime now() {
        return LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
    }

    private static ApiException invalid(String status) {
        return ApiException.privacy(UsersErrorCode.USERS_RETENTION_TEMPLATE_INVALID_STATE,
                "Invalid template state", "The template state does not allow this.",
                Map.of("status", status));
    }
}
