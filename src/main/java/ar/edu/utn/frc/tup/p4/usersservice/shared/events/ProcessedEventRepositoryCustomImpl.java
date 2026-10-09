package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

import jakarta.persistence.EntityManager;
import org.hibernate.Session;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

/**
 * Claims an event id atomically, so a redelivery of the same event cannot be
 * applied twice.
 *
 * <p>The insert carries {@code ON DUPLICATE KEY UPDATE} so a concurrent claim
 * never throws, but {@code ROW_COUNT()} is NOT the insertion signal: MySQL
 * Connector/J connects with {@code CLIENT_FOUND_ROWS} by default
 * ({@code useAffectedRows=false}), and under that flag the no-change update is
 * reported as a found row, so a duplicate would answer {@code 1} again. The
 * {@code WHERE NOT EXISTS} predicate runs inside the same statement, so a
 * duplicate selects zero rows and {@code ROW_COUNT()} answers {@code 0}.
 */
@SuppressWarnings("PMD.CommentSize") // The flag rationale needs the lines.
public class ProcessedEventRepositoryCustomImpl implements ProcessedEventRepositoryCustom {

    /** {@code ROW_COUNT()} value MySQL returns when the id was inserted. */
    private static final int INSERTED_ROW_COUNT = 1;

    /** Position of the third bind variable: the EXISTS lookup repeats the id. */
    private static final int EXISTS_EVENT_ID_PARAMETER = 3;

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
                    SELECT ?, ?, UTC_TIMESTAMP(6) FROM DUAL
                    WHERE NOT EXISTS (SELECT 1 FROM processed_events WHERE event_id = ?)
                    ON DUPLICATE KEY UPDATE event_id = event_id
                    """)) {
                insert.setString(1, eventId);
                insert.setString(2, eventType);
                insert.setString(EXISTS_EVENT_ID_PARAMETER, eventId);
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
