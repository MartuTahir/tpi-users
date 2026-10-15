package ar.edu.utn.frc.tup.p4.usersservice.shared.parameters;

import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Warms the institutional-domain cache from Backoffice once the context is
 * ready. Best-effort: a cold Backoffice leaves the seed in place and the next
 * {@code GLOBAL_CONFIGURATION_CHANGED} event corrects it.
 */
@Component
public class BackofficeParameterBootstrap {

    /** Fetches the parameter from Backoffice. */
    private final BackofficeParameterClient client;

    /** Cache the fetched value refreshes. */
    private final InstitutionalDomainsProvider domains;

    /**
     * @param parameterClient fetches the parameter from Backoffice
     * @param domainsProvider the cache the fetched value refreshes
     */
    public BackofficeParameterBootstrap(BackofficeParameterClient parameterClient,
                                        InstitutionalDomainsProvider domainsProvider) {
        this.client = parameterClient;
        this.domains = domainsProvider;
    }

    /**
     * Fetches once on startup. The client never throws and returns empty on a
     * failure, so a missing Backoffice does not block the bootstrap.
     */
    @EventListener(ApplicationReadyEvent.class)
    public void onReady() {
        client.fetchDomainParameter()
                .ifPresent(value -> domains.refresh(value.domains(), value.version()));
    }
}
