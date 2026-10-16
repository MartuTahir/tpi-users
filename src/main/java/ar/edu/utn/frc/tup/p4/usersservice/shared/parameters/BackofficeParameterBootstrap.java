package ar.edu.utn.frc.tup.p4.usersservice.shared.parameters;

import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Reads the institutional-domain parameter from Backoffice once the context is
 * ready and again on every refresh interval. Events are the fast path; this
 * read is the safety net for a lost event, a cold Backoffice or a reset one.
 */
@Component
public class BackofficeParameterBootstrap {

    /** Fetches the parameter from Backoffice. */
    private final BackofficeParameterClient client;

    /** Cache the fetched value reconciles. */
    private final InstitutionalDomainsProvider domains;

    /**
     * @param parameterClient fetches the parameter from Backoffice
     * @param domainsProvider the cache the fetched value reconciles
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
        refresh();
    }

    /**
     * Re-reads the parameter on every interval; a failure keeps the cache.
     */
    @Scheduled(initialDelayString = "${users.backoffice.refresh-interval}",
               fixedDelayString = "${users.backoffice.refresh-interval}")
    public void refresh() {
        client.fetchDomainParameter()
                .ifPresent(value -> domains.reconcile(value.domains(), value.version()));
    }
}
