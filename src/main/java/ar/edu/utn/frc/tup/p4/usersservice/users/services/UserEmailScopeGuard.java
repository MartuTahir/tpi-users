package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

/** Serializes primary-email claims inside the account transaction. */
@Service
public class UserEmailScopeGuard {

    /** Database client used to serialize email claims. */
    private final JdbcTemplate jdbc;

    /** Creates the email-scope lock service.
     *
     * @param jdbcTemplate database client used for the scope lock and account query
     */
    public UserEmailScopeGuard(JdbcTemplate jdbcTemplate) {
        this.jdbc = jdbcTemplate;
    }

    /**
     * Rejects a conflicting account while holding the email lock through commit.
     * @param organizationId organization identifier, or null for platform scope
     * @param email the account email address
     * @param accountId the account identifier to exclude from the availability check
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void assertAvailable(UUID organizationId, String email, UUID accountId) {
        if (email == null || email.isBlank()) {
            return;
        }
        jdbc.update("insert into user_email_scope_locks (email) values (?) "
                + "on duplicate key update email = values(email)", email);

        String scopeClause = organizationId == null
                ? "organization_id is not null"
                : "organization_id is null";
        var conflict = jdbc.query("select id from users where deleted_at is null and id <> ? and email = ? and "
                        + scopeClause + " limit 1 for update",
                (resultSet, rowNumber) -> resultSet.getString(1), accountId.toString(), email);
        if (!conflict.isEmpty()) {
            throw ApiException.duplicateEmail();
        }
    }
}
