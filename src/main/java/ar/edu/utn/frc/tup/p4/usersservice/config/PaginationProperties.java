package ar.edu.utn.frc.tup.p4.usersservice.config;

import ar.edu.utn.frc.tup.p4.usersservice.users.queries.QueryPaging;
import ar.edu.utn.frc.tup.p4.usersservice.users.queries.QueryParameters;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Configures additive routes; legacy routes retain their historical limits.
 * @param defaultSize fallback size for additive collections
 * @param maxSize maximum size for additive collections
 */
@ConfigurationProperties(prefix = "users.pagination")
public record PaginationProperties(@DefaultValue("20") int defaultSize, @DefaultValue("100") int maxSize) {
    /** Validates the startup bounds. */
    public PaginationProperties {
        if (defaultSize < 1 || maxSize < defaultSize || maxSize > QueryParameters.MAX_SIZE) {
            throw new IllegalArgumentException("users.pagination requires 1 <= default-size <= max-size <= 100");
        }
    }

    /** @return validated collection defaults */
    public QueryPaging.Sizes sizes() {
        return new QueryPaging.Sizes(defaultSize, maxSize);
    }
}
