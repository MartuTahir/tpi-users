package ar.edu.utn.frc.tup.p4.usersservice.shared.security;

import ar.edu.utn.frc.tup.p4.usersservice.shared.events.OutboxRepository;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.entities.OutboxEvent;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.springframework.orm.jpa.SharedEntityManagerCreator;
import org.slf4j.MDC;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

/** SQL authority fence, independent of Redis delivery and JPA's first-level cache. */
@Service
public class SessionAuthority {
    /** Reserved local outbox destination; never a Kafka topic. */
    public static final String DESTINATION = "local.session-revocation.v1";
    /** A revocation must advance exactly one account. */
    private static final int EXPECTED_ROWS = 1;
    /** SQL operations participating in the JPA transaction. */
    private final JdbcTemplate jdbc;
    /** Flushes authority changes before the atomic SQL increment. */
    private final EntityManager entities;
    /** Existing leased, retryable delivery queue. */
    private final OutboxRepository outbox;

    /**
     * @param database transactional JDBC access
     * @param factory caller's persistence context factory
     * @param events existing outbox
     */
    public SessionAuthority(JdbcTemplate database, EntityManagerFactory factory, OutboxRepository events) {
        this.jdbc = database;
        this.entities = SharedEntityManagerCreator.createSharedEntityManager(factory);
        this.outbox = events;
    }

    /**
     * Reads committed authority outside a caller's repeatable-read snapshot.
     * @param userId session owner
     * @return current epoch, or minus one for an absent/deleted account
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW, isolation = Isolation.READ_COMMITTED, readOnly = true)
    public long current(UUID userId) {
        return jdbc.query("SELECT auth_epoch FROM users WHERE id = ? AND deleted_at IS NULL",
                (row, index) -> row.getLong(1), userId.toString()).stream().findFirst().orElse(-1L);
    }

    /**
     * Rejects credentials from an obsolete SQL authority snapshot.
     * @param userId credential owner
     * @param epoch captured authority
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW, isolation = Isolation.READ_COMMITTED, readOnly = true)
    public void require(UUID userId, long epoch) {
        if (epoch < 0 || current(userId) != epoch) {
            throw ApiException.sessionClosed();
        }
    }

    /**
     * Flush, increment and intent share the caller's SQL transaction.
     * @param userId account whose older sessions must close
     */
    @Transactional(propagation = Propagation.REQUIRED)
    public void revoke(UUID userId) {
        entities.flush();
        int changed = jdbc.update("UPDATE users SET auth_epoch = auth_epoch + 1 WHERE id = ?",
                userId.toString());
        if (changed != EXPECTED_ROWS) {
            throw ApiException.sessionClosed();
        }
        Long epoch = jdbc.queryForObject("SELECT auth_epoch FROM users WHERE id = ?", Long.class, userId.toString());
        String payload = "{\"version\":1,\"userId\":\"" + userId + "\",\"epoch\":" + epoch + "}";
        outbox.save(OutboxEvent.pending(UUID.randomUUID(), "SessionAuthorityRevoked.v1", "user", userId,
                DESTINATION, userId.toString(), payload).withCorrelation(MDC.get("traceparent"), MDC.get("requestId")));
    }
}
