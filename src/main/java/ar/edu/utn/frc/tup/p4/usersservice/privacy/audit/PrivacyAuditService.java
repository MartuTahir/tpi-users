package ar.edu.utn.frc.tup.p4.usersservice.privacy.audit;

import ar.edu.utn.frc.tup.p4.usersservice.shared.events.MDCTraceContext;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ClientContext;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ClientContextResolver;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Writes the privacy chains: actions, sensitive reads and the per-request
 * timeline. Details are codes and counts only; free text goes encrypted into
 * privacy_audit_justifications and the entry keeps its id and hash.
 */
// Javadoc keeps one line per @param.
@SuppressWarnings("PMD.CommentSize")
@Service
public class PrivacyAuditService {

    /** Outcome of an action that went through. */
    public static final String OK = "OK";

    /** Outcome of an attempt that was refused. */
    public static final String REFUSED = "DENIED";

    /** Wire column of the actor id. */
    private static final String ACTOR_ID = "actor_id";

    /** Wire column of the actor type. */
    private static final String ACTOR_TYPE = "actor_type";

    /** Limit of the user agent kept. */
    private static final int AGENT_MAX = 255;

    /** Chain appends. */
    private final PrivacyChainWriter chains;

    /** Justification encryption. */
    private final PrivacyCrypto crypto;

    /** JDBC access. */
    private final JdbcTemplate jdbc;

    /** Resolves the caller origin. */
    private final ClientContextResolver clientContext;

    /** Clock. */
    private final Clock clock;

    /** Runs failure records in their own transaction. */
    private final TransactionTemplate isolated;

    /**
     * @param chainWriter chain appends
     * @param sealer      justification encryption
     * @param jdbcTemplate JDBC access
     * @param resolver    caller origin
     * @param timeSource  clock
     * @param transactions transaction manager
     */
    public PrivacyAuditService(PrivacyChainWriter chainWriter, PrivacyCrypto sealer,
                               JdbcTemplate jdbcTemplate, ClientContextResolver resolver,
                               Clock timeSource, PlatformTransactionManager transactions) {
        this.chains = chainWriter;
        this.crypto = sealer;
        this.jdbc = jdbcTemplate;
        this.clientContext = resolver;
        this.clock = timeSource;
        this.isolated = new TransactionTemplate(transactions);
        this.isolated.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /**
     * Records an action in the privacy chain of the scope.
     *
     * @param scopeKey      organization id or PLATFORM
     * @param action        action code
     * @param actorId       who acted (null for the system)
     * @param subjectUserId the person reached, or null
     * @param scope         what it applies to (request number, template...)
     * @param details       codes and counts only, or null
     * @param justification free text to keep encrypted, or null
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void action(String scopeKey, String action, UUID actorId, UUID subjectUserId,
                       String scope, String details, String justification) {
        Map<String, String> row = base(action, actorId, subjectUserId, scope, OK);
        row.put("details", details);
        if (justification != null && !justification.isBlank()) {
            row.put("justification_id", storeJustification(scopeKey, justification));
            row.put("justification_hash", crypto.hash(justification));
        }
        chains.append(ChainTable.AUDIT, scopeKey, row);
    }

    /**
     * Records a sensitive read in the access chain of the scope.
     *
     * @param scopeKey      organization id or PLATFORM
     * @param action        read code
     * @param actorId       who read
     * @param subjectUserId the person whose data was read, or null
     * @param scope         what was read
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void access(String scopeKey, String action, UUID actorId, UUID subjectUserId,
                       String scope) {
        chains.append(ChainTable.ACCESS, scopeKey,
                base(action, actorId, subjectUserId, scope, OK));
    }


    /**
     * Stores free text encrypted and returns its id, to be referenced from a
     * row or an audit entry. The plaintext is never kept.
     *
     * @param scopeKey organization id or PLATFORM
     * @param text     the justification
     * @return the id of the encrypted row
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public String storeJustification(String scopeKey, String text) {
        String id = UUID.randomUUID().toString();
        PrivacyCrypto.Sealed sealed = crypto.seal(text);
        jdbc.update("INSERT INTO privacy_audit_justifications (id, scope_key, ciphertext, "
                + "nonce, key_version, plain_hash, created_at) VALUES (?, ?, ?, ?, ?, ?, ?)",
                id, scopeKey, sealed.ciphertext(), sealed.nonce(), PrivacyCrypto.KEY_VERSION,
                crypto.hash(text), LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC));
        return id;
    }
    /**
     * Records a refused attempt (for example a failed confirmation) in its
     * own transaction, so it survives the rollback of the caller.
     *
     * @param scopeKey organization id or PLATFORM
     * @param action   attempt code
     * @param actorId  who tried
     * @param scope    what it was about
     */
    public void denied(String scopeKey, String action, UUID actorId, String scope) {
        isolated.executeWithoutResult(status -> chains.append(ChainTable.AUDIT, scopeKey,
                base(action, actorId, null, scope, REFUSED)));
    }

    /**
     * Appends an entry to the timeline of one request.
     *
     * @param scopeKey  organization id or PLATFORM
     * @param requestId the request
     * @param event     event code
     * @param from      previous status or null
     * @param to        new status or null
     * @param actorId   who acted, or null for the system
     * @param role      REQUESTER, RESOLVER or SYSTEM: never a name
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void timeline(String scopeKey, UUID requestId, String event, String from,
                         String to, UUID actorId, String role) {
        Map<String, String> row = new HashMap<>();
        row.put("data_request_id", requestId.toString());
        row.put("event", event);
        row.put("from_status", from);
        row.put("to_status", to);
        row.put(ACTOR_TYPE, actorId == null ? "SYSTEM" : "PERSON");
        row.put(ACTOR_ID, actorId == null ? null : actorId.toString());
        row.put("actor_role", role);
        chains.append(ChainTable.REQUEST_LOG, scopeKey, row);
    }

    private Map<String, String> base(String action, UUID actorId, UUID subject,
                                     String scope, String outcome) {
        Map<String, String> row = new HashMap<>();
        row.put("action", action);
        row.put(ACTOR_TYPE, actorId == null ? "SYSTEM" : "PERSON");
        row.put(ACTOR_ID, actorId == null ? null : actorId.toString());
        row.put("subject_user_id", subject == null ? null : subject.toString());
        row.put("scope", scope);
        row.put("outcome", outcome);
        row.put("trace_id", traceId());
        row.put("request_id", MDCTraceContext.requestId());
        ClientContext client = origin();
        row.put("actor_ip", client.ipAddress());
        String agent = client.userAgent();
        row.put("actor_user_agent", agent == null || agent.length() <= AGENT_MAX
                ? agent : agent.substring(0, AGENT_MAX));
        return row;
    }

    private static String traceId() {
        String traceparent = MDCTraceContext.traceparent();
        final int traceIdStart = 3;
        final int traceIdEnd = 35;
        return traceparent != null && traceparent.length() >= traceIdEnd
                ? traceparent.substring(traceIdStart, traceIdEnd) : null;
    }

    private ClientContext origin() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes) {
            HttpServletRequest request = attributes.getRequest();
            return clientContext.resolve(request);
        }
        return ClientContext.NONE;
    }
}
