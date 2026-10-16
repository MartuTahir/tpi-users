package ar.edu.utn.frc.tup.p4.usersservice.shared.parameters;

import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * The only path that changes the institutional domains: an authenticated read
 * of the Backoffice parameter, on startup, on every refresh interval and when
 * a parameter-change event hints that the value moved.
 */
@Component
public class InstitutionalDomainsRefresher {

    /** Fetches the parameter from Backoffice. */
    private final BackofficeParameterClient client;

    /** Cache the fetched value reconciles. */
    private final InstitutionalDomainsProvider domains;

    /**
     * @param parameterClient fetches the parameter from Backoffice
     * @param domainsProvider the cache the fetched value reconciles
     */
    public InstitutionalDomainsRefresher(BackofficeParameterClient parameterClient,
                                         InstitutionalDomainsProvider domainsProvider) {
        this.client = parameterClient;
        this.domains = domainsProvider;
    }

    /**
     * Fetches once on startup. The client never throws and returns empty on a
     * failure, so a missing Backoffice does not block the startup.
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
