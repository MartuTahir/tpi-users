package ar.edu.utn.frc.tup.p4.usersservice.privacy.execution;

import ar.edu.utn.frc.tup.p4.usersservice.privacy.audit.PrivacyAuditService;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.audit.PrivacyCrypto;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.audit.PrivacyScope;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos.IdentityBlock;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos.RevealedIdentityResponse;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.notifications.PrivacyTaskService;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.requests.PrivacyAdminService.Actor;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.requests.ResolutionTier;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.requests.ResolverPolicy;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.security.PrivacyStrongConfirmation;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.security.PrivacyStrongConfirmation.Confirmation;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.UsersErrorCode;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.UsersPermissions;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Reveals the identity sealed for an erased person (category C), only while
 * its retention term is open. It never leaks whether a sealed identity exists
 * in another scope: out of scope, missing and expired look the same. Every
 * reveal needs a cause, a strong confirmation with the typed user id, leaves
 * an access-log entry and an audit entry, and opens a task so the other
 * administrators of the scope know it happened.
 */
@SuppressWarnings({"PMD.CommentSize", "PMD.AvoidDuplicateLiterals"})
@Service
public class SealedIdentityService {

    /** Audit and task code of a reveal. */
    public static final String REVEALED = "SEALED_IDENTITY_REVEALED";

    /** JDBC access. */
    private final JdbcTemplate jdbc;

    /** Encryption. */
    private final PrivacyCrypto crypto;

    /** Serializer. */
    private final ObjectMapper mapper;

    /** Password, second factor and typed scope. */
    private final PrivacyStrongConfirmation confirmation;

    /** Audit chains. */
    private final PrivacyAuditService audit;

    /** Tasks of the administrators. */
    private final PrivacyTaskService tasks;

    /** Who holds which permission. */
    private final ResolverPolicy resolvers;

    /** Transaction around the reveal. */
    private final TransactionTemplate transaction;

    /** Clock. */
    private final Clock clock;

    /**
     * @param jdbcTemplate  JDBC access
     * @param sealer        encryption
     * @param objectMapper  serializer
     * @param strong        strong confirmation
     * @param auditService  audit chains
     * @param taskService   tasks of the administrators
     * @param policy        who holds which permission
     * @param transactions  transaction manager
     * @param systemClock   clock
     */
    public SealedIdentityService(JdbcTemplate jdbcTemplate, PrivacyCrypto sealer, ObjectMapper objectMapper,
                                 PrivacyStrongConfirmation strong, PrivacyAuditService auditService,
                                 PrivacyTaskService taskService, ResolverPolicy policy,
                                 PlatformTransactionManager transactions, Clock systemClock) {
        this.transaction = new TransactionTemplate(transactions);
        this.jdbc = jdbcTemplate;
        this.crypto = sealer;
        this.mapper = objectMapper;
        this.confirmation = strong;
        this.audit = auditService;
        this.tasks = taskService;
        this.resolvers = policy;
        this.clock = systemClock;
    }

    /**
     * Reveals one identity.
     *
     * @param actor     the administrator
     * @param userId    the anonymized account
     * @param cause     why the identity is needed
     * @param confirmed password, second factor and the typed user id
     * @return the identity and the end of its term
     */
    public RevealedIdentityResponse reveal(Actor actor, UUID userId, String cause, Confirmation confirmed) {
        if (cause == null || cause.isBlank()) {
            throw ApiException.validation("A cause is required to reveal a sealed identity");
        }
        String scope = PrivacyScope.key(actor.organizationId());
        confirmation.requireResolverTotp(actor.id());
        confirmation.require(actor.id(), scope, confirmed, userId.toString());
        return transaction.execute(status -> open(actor, scope, userId, cause));
    }

    private RevealedIdentityResponse open(Actor actor, String scope, UUID userId, String cause) {
        LocalDateTime now = LocalDateTime.now(clock.withZone(ZoneOffset.UTC));
        List<Object[]> rows = jdbc.query("SELECT ciphertext, nonce, retain_until FROM user_identity_sealed "
                        + "WHERE user_id = ? AND scope_key = ? AND retain_until > ?",
                (rs, row) -> new Object[] {rs.getBytes("ciphertext"), rs.getBytes("nonce"),
                        rs.getObject("retain_until", LocalDateTime.class)},
                userId.toString(), scope, now);
        if (rows.isEmpty()) {
            throw ApiException.privacy(UsersErrorCode.USERS_SEALED_IDENTITY_UNAVAILABLE,
                    "Sealed identity unavailable", "No sealed identity can be revealed.", Map.of());
        }
        Object[] row = rows.get(0);
        IdentityBlock identity = decrypt(userId, (byte[]) row[0], (byte[]) row[1]);
        audit.access(scope, REVEALED, actor.id(), userId, userId.toString());
        audit.action(scope, REVEALED, actor.id(), userId, userId.toString(), null, cause);
        boolean platform = PrivacyScope.PLATFORM.equals(scope);
        String permission = platform ? UsersPermissions.PLATFORM_DATA_REQUESTS_EXECUTE
                : UsersPermissions.SEALED_IDENTITY_REVEAL;
        tasks.issue(scope, REVEALED, userId, "-", platform ? ResolutionTier.PLATFORM
                        : ResolutionTier.ORGANIZATION, resolvers.holders(scope, permission, actor.id()),
                null, false);
        return new RevealedIdentityResponse(identity,
                ((LocalDateTime) row[2]).toInstant(ZoneOffset.UTC));
    }

    private IdentityBlock decrypt(UUID userId, byte[] ciphertext, byte[] nonce) {
        try {
            JsonNode node = mapper.readTree(crypto.open(ciphertext, nonce));
            return new IdentityBlock(userId.toString(), text(node, "first_names"),
                    text(node, "last_names"), text(node, "email"), text(node, "legajo"));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot read the sealed identity", e);
        }
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isNull() || value.isMissingNode() ? null : value.asText();
    }
}
