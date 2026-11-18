package ar.edu.utn.frc.tup.p4.usersservice.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.boot.context.properties.bind.Name;

import java.time.Duration;

/**
 * Rate limits of the agent token endpoints. They share the {@code users.ratelimit} prefix
 * with {@link RateLimitProperties} but are bound apart so that record keeps its shape.
 *
 * @param exchangeMax exchanges allowed per PAT inside the window
 * @param exchangeWindow window of the exchange limit
 * @param createMax tokens one professor may create inside the window
 * @param createWindow window of the creation limit
 */
@ConfigurationProperties(prefix = "users.ratelimit")
@SuppressWarnings("PMD.CommentSize")
public record AgentRateLimitProperties(
        @Name("agent-exchange-max") @DefaultValue("5") int exchangeMax,
        @Name("agent-exchange-window") @DefaultValue("PT1M") Duration exchangeWindow,
        @Name("agent-create-max") @DefaultValue("10") int createMax,
        @Name("agent-create-window") @DefaultValue("PT1H") Duration createWindow) {
}
