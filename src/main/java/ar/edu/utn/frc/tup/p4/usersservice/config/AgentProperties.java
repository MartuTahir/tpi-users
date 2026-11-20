package ar.edu.utn.frc.tup.p4.usersservice.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

/**
 * Agent token (PAT) rules.
 *
 * @param rubricWriteEnabled whether the {@code agent.rubric.write} scope may be requested
 * @param maxActiveTokens active tokens one professor may hold
 * @param defaultExpiresInDays lifetime when the request names none
 * @param maxExpiresInDays longest lifetime a request may ask for
 */
@Validated
@ConfigurationProperties(prefix = "users.agent")
@SuppressWarnings("PMD.CommentSize")
public record AgentProperties(
        @DefaultValue("false") boolean rubricWriteEnabled,
        @DefaultValue("5") @Min(1) int maxActiveTokens,
        @DefaultValue("30") @Min(1) @Max(AgentProperties.MAX_DAYS_CEILING) int defaultExpiresInDays,
        @DefaultValue("90") @Min(1) @Max(AgentProperties.MAX_DAYS_CEILING) int maxExpiresInDays) {

    /** Longest lifetime, in days, a token may ever be configured with. */
    public static final int MAX_DAYS_CEILING = 90;
}
