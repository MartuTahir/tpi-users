package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

import jakarta.persistence.EntityManager;
import org.hibernate.Session;

import java.sql.PreparedStatement;
import java.sql.SQLException;

/**
 * Claims an event id atomically, so a redelivery of the same event cannot be
 * applied twice.
 *
 * <p>The direct insert lets the primary key arbitrate concurrent claims. A
 * duplicate insert gets MySQL duplicate-entry error 1062, which is the reliable
 * signal that another transaction already claimed the id; affected-row counts
 * are not reliable with Connector/J's default {@code CLIENT_FOUND_ROWS} setting.
 */
@SuppressWarnings("PMD.CommentSize") // The duplicate-entry and connector flag details need the lines.
public class ProcessedEventRepositoryCustomImpl implements ProcessedEventRepositoryCustom {

    /** MySQL error code for a duplicate entry on the event id primary key. */
    private static final int MYSQL_DUPLICATE_ENTRY = 1062;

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
                    """)) {
                insert.setString(1, eventId);
                insert.setString(2, eventType);
                try {
                    return insert.executeUpdate() == 1;
                } catch (SQLException exception) {
                    if (exception.getErrorCode() == MYSQL_DUPLICATE_ENTRY) {
                        return false;
                    }
                    throw exception;
                }
            }
        });
    }
}
