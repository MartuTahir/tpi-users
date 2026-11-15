package ar.edu.utn.frc.tup.p4.usersservice.privacy.people;

import ar.edu.utn.frc.tup.p4.usersservice.auth.store.EphemeralTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.audit.PrivacyAuditService;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos.PersonHit;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.CollectionPageResponse;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Finds the people of one organization for the staff who log a request received in writing. It returns only
 * what identifies someone (id, name, masked e-mail, student number, role), never accounts that were
 * deactivated or anonymized, and only inside the organization of the caller. Searching is a sensitive read:
 * every search is logged with the number of results and never with the text searched.
 */
@SuppressWarnings({"PMD.CommentSize", "PMD.AvoidDuplicateLiterals", "PMD.AvoidInstantiatingObjectsInLoops"})
@Service
public class PeopleSearchService {

    /** Fewest characters of a search. */
    public static final int MIN_QUERY = 2;

    /** Most characters of a search. */
    public static final int MAX_QUERY = 60;

    /** Default page size. */
    private static final int DEFAULT_SIZE = 10;

    /** Largest page. */
    private static final int MAX_SIZE = 20;

    /** Searches allowed per caller in {@link #WINDOW}. */
    private static final int MAX_SEARCHES = 60;

    /** Counting window of the rate limit. */
    private static final Duration WINDOW = Duration.ofMinutes(1);

    /** Namespace of the rate limit. */
    private static final String BUCKET = "privacy-people-search";

    /** JDBC access. */
    private final JdbcTemplate jdbc;

    /** Audit chains. */
    private final PrivacyAuditService audit;

    /** Rate limit store. */
    private final EphemeralTokenService ephemeral;

    /** Transactions. */
    private final TransactionTemplate transaction;

    /**
     * @param jdbcTemplate    JDBC access
     * @param auditService    audit chains
     * @param ephemeralTokens rate limit store
     * @param transactions    transaction manager
     */
    public PeopleSearchService(JdbcTemplate jdbcTemplate, PrivacyAuditService auditService,
                               EphemeralTokenService ephemeralTokens, PlatformTransactionManager transactions) {
        this.jdbc = jdbcTemplate;
        this.audit = auditService;
        this.ephemeral = ephemeralTokens;
        this.transaction = new TransactionTemplate(transactions);
    }

    /**
     * Searches the active members of an organization.
     *
     * @param organizationId the organization of the caller
     * @param callerId       who searches (never shown in the results)
     * @param text           what to look for: part of a name, last name or e-mail, or an exact student number
     * @param page           zero-based page
     * @param size           page size (default 10, at most 20)
     * @return the matches, ordered by last name
     */
    public CollectionPageResponse<PersonHit> search(UUID organizationId, UUID callerId, String text, int page,
                                                    int size) {
        String query = text == null ? "" : text.trim();
        if (query.length() < MIN_QUERY || query.length() > MAX_QUERY) {
            throw ApiException.validation("q needs between " + MIN_QUERY + " and " + MAX_QUERY + " characters");
        }
        Optional<Duration> locked = ephemeral.checkRateLimit(BUCKET, callerId.toString(), WINDOW, MAX_SEARCHES);
        if (locked.isPresent()) {
            throw ApiException.tooManyAttempts(locked.get());
        }
        int pageSize = size <= 0 ? DEFAULT_SIZE : Math.min(size, MAX_SIZE);
        int pageNumber = Math.max(page, 0);
        String like = "%" + escape(query) + "%";
        String where = " FROM users WHERE organization_id = ? AND deleted_at IS NULL AND anonymized_at IS NULL "
                + "AND account_status = 'ACTIVE' AND id <> ? AND (first_names LIKE ? OR last_names LIKE ? OR "
                + "email LIKE ? OR CONCAT(first_names, ' ', last_names) LIKE ? OR legajo = ?)";
        Object[] args = {organizationId.toString(), callerId.toString(), like, like, like, like, query};
        Long total = jdbc.queryForObject("SELECT COUNT(*)" + where, Long.class, args);
        long count = total == null ? 0 : total;
        List<Object> pageArgs = new ArrayList<>(List.of(args));
        pageArgs.add(pageSize);
        pageArgs.add(pageNumber * pageSize);
        List<PersonHit> hits = jdbc.query("SELECT id, first_names, last_names, email, legajo, role" + where
                + " ORDER BY last_names, first_names, id LIMIT ? OFFSET ?", (rs, row) -> new PersonHit(
                rs.getString("id"), rs.getString("first_names") + " " + rs.getString("last_names"),
                mask(rs.getString("email")), rs.getString("legajo"), rs.getString("role")), pageArgs.toArray());
        transaction.executeWithoutResult(tx -> audit.access(organizationId.toString(), "PEOPLE_SEARCH", callerId,
                null, "count=" + count));
        return new CollectionPageResponse<>(hits, pageNumber, pageSize, count,
                (int) Math.ceil(count / (double) pageSize));
    }

    /**
     * @param email an e-mail
     * @return the e-mail with only its first letter and its domain visible
     */
    static String mask(String email) {
        int at = email == null ? -1 : email.indexOf('@');
        if (at <= 0) {
            return "***";
        }
        return email.charAt(0) + "***" + email.substring(at);
    }

    private static String escape(String value) {
        return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }
}
