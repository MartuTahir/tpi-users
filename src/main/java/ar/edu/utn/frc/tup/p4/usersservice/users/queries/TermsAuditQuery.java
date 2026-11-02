package ar.edu.utn.frc.tup.p4.usersservice.users.queries;

import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.TermsAuditAction;
import org.springframework.util.MultiValueMap;

import java.time.Instant;
import java.util.List;
import java.util.Set;

/**
 * What an admin asked of the terms audit log. Every filter is optional and they add up; the order
 * (newest first) and the page size limit are not up to the caller.
 *
 * @param actions only these actions; empty means all
 * @param versionCode only rows about versions whose code contains this text, or {@code null}
 * @param user only rows that concern a person whose name or email contains this text, or {@code null}
 * @param roles only rows that concern a person who has one of these roles today; empty means all
 * @param from only rows from this instant on (inclusive), or {@code null}
 * @param to only rows before this instant (exclusive), or {@code null}
 * @param page zero-based page index
 * @param size page size, at most {@link #MAX_SIZE}
 */
@SuppressWarnings("PMD.CommentSize")
public record TermsAuditQuery(List<TermsAuditAction> actions, String versionCode, String user, List<Role> roles,
                              Instant from, Instant to, int page, int size) {

    /** Rows per page when the caller does not say. */
    public static final int DEFAULT_SIZE = 10;

    /** The most rows a page can hold. */
    public static final int MAX_SIZE = 50;

    /** Longest version-code filter. */
    private static final int VERSION_LENGTH = 50;

    /** Longest person filter. */
    private static final int USER_LENGTH = 100;

    /** Allowed parameters: anything else is refused. */
    private static final Set<String> KEYS = Set.of("action", "version", "user", "role", "from", "to", "page", "size");

    /**
     * @param parameters what the request carried
     * @return the validated query
     */
    public static TermsAuditQuery from(MultiValueMap<String, String> parameters) {
        QueryParameters input = new QueryParameters(parameters, KEYS);
        QueryParameters.DateRange range = input.range("from", "to");
        int page = input.integer("page", 0);
        int size = input.integer("size", DEFAULT_SIZE);
        if (page < 0) {
            throw QueryParameters.invalid("page");
        }
        if (size < 1 || size > MAX_SIZE) {
            throw QueryParameters.invalid("size");
        }
        return new TermsAuditQuery(input.categories("action", TermsAuditAction.class),
                input.text("version", VERSION_LENGTH), input.text("user", USER_LENGTH),
                input.categories("role", Role.class),
                range.from(), range.to(), page, size);
    }
}
