package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

/** Serializes platform/organization primary-email claims inside their account transaction. */
@Service
public class UserEmailScopeGuard {

    private final JdbcTemplate jdbc;

    public UserEmailScopeGuard(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Rejects a conflicting platform/organization account while holding the email lock to commit. */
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
