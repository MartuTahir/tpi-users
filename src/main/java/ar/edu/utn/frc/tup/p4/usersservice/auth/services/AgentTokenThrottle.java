package ar.edu.utn.frc.tup.p4.usersservice.auth.services;

import ar.edu.utn.frc.tup.p4.usersservice.auth.store.TokenStore;
import ar.edu.utn.frc.tup.p4.usersservice.config.AgentRateLimitProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import org.springframework.stereotype.Component;

import java.util.UUID;

/** Redis-backed attempt limits of the agent token endpoints. */
@Component
public class AgentTokenThrottle {

    /** Bucket of the exchange limit, keyed by the hash of the secret. */
    private static final String EXCHANGE_BUCKET = "agent-exchange";

    /** Bucket of the creation limit, keyed by the owner. */
    private static final String CREATE_BUCKET = "agent-create";

    /** Counter store shared with the other limits. */
    private final TokenStore store;

    /** Budgets and windows. */
    private final AgentRateLimitProperties rate;

    /**
     * Creates the throttle.
     *
     * @param tokenStore counter store
     * @param limits budgets and windows
     */
    public AgentTokenThrottle(TokenStore tokenStore, AgentRateLimitProperties limits) {
        this.store = tokenStore;
        this.rate = limits;
    }

    /**
     * Counts an exchange attempt against the token whose hash is given.
     *
     * @param tokenHash SHA-256 of the presented secret (never the secret)
     * @throws ApiException 429 when the budget is spent
     */
    public void checkExchange(String tokenHash) {
        store.checkRateLimit(EXCHANGE_BUCKET, tokenHash, rate.exchangeWindow(), rate.exchangeMax(), false)
                .ifPresent(remaining -> {
                    throw ApiException.tooManyAttempts(remaining);
                });
    }

    /**
     * Counts a creation attempt of an owner.
     *
     * @param userId the owner
     * @throws ApiException 429 when the budget is spent
     */
    public void checkCreate(UUID userId) {
        store.checkRateLimit(CREATE_BUCKET, userId.toString(), rate.createWindow(), rate.createMax(), false)
                .ifPresent(remaining -> {
                    throw ApiException.tooManyAttempts(remaining);
                });
    }
}
