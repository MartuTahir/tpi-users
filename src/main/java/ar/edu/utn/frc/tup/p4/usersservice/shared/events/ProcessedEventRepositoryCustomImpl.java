package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

import jakarta.persistence.EntityManager;
import org.hibernate.Session;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

/**
 * Claims an event id with {@code INSERT ... ON DUPLICATE KEY UPDATE}.
 * That handles only the primary key. It is not {@code INSERT IGNORE}.
 */
public class ProcessedEventRepositoryCustomImpl implements ProcessedEventRepositoryCustom {

    /** {@code ROW_COUNT()} value MySQL returns when the id was inserted. */
    private static final int INSERTED_ROW_COUNT = 1;

    /** Persistence context whose connection participates in the caller's transaction. */
    private final EntityManager entityManager;

    /**
     * @param persistenceContext persistence context bound to the caller's transaction
     */
    public ProcessedEventRepositoryCustomImpl(EntityManager persistenceContext) {
        this.entityManager = persistenceContext;
    }

    /**
     * Subclasses must keep the insert and the row-count read on the same connection.
     * {@inheritDoc}
     */
    @Override
    public boolean claim(String eventId, String eventType) {
        return entityManager.unwrap(Session.class).doReturningWork(connection -> {
            try (PreparedStatement insert = connection.prepareStatement("""
                    INSERT INTO processed_events (event_id, event_type, processed_at)
                    VALUES (?, ?, UTC_TIMESTAMP(6))
                    ON DUPLICATE KEY UPDATE event_id = event_id
                    """)) {
                insert.setString(1, eventId);
                insert.setString(2, eventType);
                insert.executeUpdate();
            }
            try (PreparedStatement count = connection.prepareStatement("SELECT ROW_COUNT()");
                    ResultSet rows = count.executeQuery()) {
                if (!rows.next()) {
                    throw new SQLException("ROW_COUNT() returned no result");
                }
                return rows.getInt(1) == INSERTED_ROW_COUNT;
            }
        });
    }
}
