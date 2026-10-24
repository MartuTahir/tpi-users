package ar.edu.utn.frc.tup.p4.usersservice.users.repositories;

import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Read-only aggregate counts over users, logins and second factors.
 * Native SQL on purpose: the second-factor table belongs to {@code auth/}.
 *
 * <p>Tech debt: {@code user_totp} is read directly, which crosses the module
 * boundary at the SQL level. The ArchUnit rule only sees classes, so it does not
 * catch this. The clean fix is a read-only door declared in {@code auth/} and
 * allowed in {@code ArchitectureTest}, to be tracked as a separate change.
 * Timestamps are UTC, so {@code YEARWEEK} week boundaries are UTC too.
 */
// The tech debt note is worth more than PMD's six-line comment cap.
@SuppressWarnings("PMD.CommentSize")
@Repository
public class UserStatsRepository {
    /** YEARWEEK packs year and week as {@code YYYYWW}. */
    private static final int YEAR_WEEK_DIVISOR = 100;

    /** Shared persistence context. */
    private final EntityManager em;

    /** @param entityManager shared persistence context */
    public UserStatsRepository(EntityManager entityManager) {
        em = entityManager;
    }

    /** @return non-deleted accounts per role name */
    public Map<String, Long> countByRole() {
        return grouped("SELECT role, COUNT(*) FROM users WHERE deleted_at IS NULL GROUP BY role");
    }

    /**
     * Deactivating an account also soft-deletes it, so DEACTIVATED rows are counted
     * even with {@code deleted_at} set; every other state counts only live rows.
     * @return accounts per account state name
     */
    public Map<String, Long> countByStatus() {
        return grouped("""
                SELECT account_status, COUNT(*) FROM users
                WHERE deleted_at IS NULL OR account_status = 'DEACTIVATED'
                GROUP BY account_status""");
    }

    /**
     * @param from inclusive lower bound
     * @param to exclusive upper bound
     * @return signups per ISO week (deactivated too), keyed {@code YYYY-Www}
     */
    public Map<String, Long> countSignupsByWeek(Instant from, Instant to) {
        List<?> rows = em.createNativeQuery("""
                        SELECT YEARWEEK(created_at, 3), COUNT(*)
                        FROM users
                        WHERE created_at >= :from AND created_at < :to
                        GROUP BY YEARWEEK(created_at, 3)
                        ORDER BY YEARWEEK(created_at, 3)""")
                .setParameter("from", from)
                .setParameter("to", to)
                .getResultList();
        Map<String, Long> result = new LinkedHashMap<>();
        for (Object row : rows) {
            Object[] cells = (Object[]) row;
            int yearWeek = ((Number) cells[0]).intValue();
            result.put("%d-W%02d".formatted(yearWeek / YEAR_WEEK_DIVISOR, yearWeek % YEAR_WEEK_DIVISOR),
                    ((Number) cells[1]).longValue());
        }
        return result;
    }

    /**
     * @param since inclusive lower bound
     * @return distinct non-deleted users with a successful login since then
     */
    public long countActiveSince(Instant since) {
        return ((Number) em.createNativeQuery("""
                        SELECT COUNT(DISTINCT l.user_id)
                        FROM login_history l
                        JOIN users u ON u.id = l.user_id AND u.deleted_at IS NULL
                        WHERE l.deleted_at IS NULL AND l.logged_in_at >= :since""")
                .setParameter("since", since)
                .getSingleResult()).longValue();
    }

    /** @return ACTIVE accounts that have a confirmed, not disabled authenticator */
    public long countActiveWithSecondFactor() {
        return ((Number) em.createNativeQuery("""
                        SELECT COUNT(DISTINCT u.id)
                        FROM users u
                        JOIN user_totp t ON t.user_id = u.id AND t.status = 'ACTIVE' AND t.disabled_at IS NULL
                        WHERE u.deleted_at IS NULL AND u.account_status = 'ACTIVE'""")
                .getSingleResult()).longValue();
    }

    private Map<String, Long> grouped(String sql) {
        Map<String, Long> result = new LinkedHashMap<>();
        for (Object row : em.createNativeQuery(sql).getResultList()) {
            Object[] cells = (Object[]) row;
            result.put(String.valueOf(cells[0]), ((Number) cells[1]).longValue());
        }
        return result;
    }
}
