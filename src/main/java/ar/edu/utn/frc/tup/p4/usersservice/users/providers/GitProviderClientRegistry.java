package ar.edu.utn.frc.tup.p4.usersservice.users.providers;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.GitProvider;
import org.springframework.stereotype.Component;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Registry of available Git provider client adapters.
 * Subclasses may safely extend this registry to customize adapter lookup.
 */
@Component
public class GitProviderClientRegistry {

    /** Map of registered Git provider clients indexed by provider type. */
    private final Map<GitProvider, GitProviderClient> byProvider = new EnumMap<>(GitProvider.class);

    /**
     * Initializes the registry by indexing all available client adapters.
     *
     * @param clients list of provider clients discovered in the context
     */
    public GitProviderClientRegistry(List<GitProviderClient> clients) {
        for (GitProviderClient client : clients) {
            byProvider.put(client.provider(), client);
        }
    }

    /**
     * Whether an adapter for that provider is wired in this context.
     *
     * @param provider the Git provider to check
     * @return {@code true} if the provider is supported, {@code false} otherwise
     */
    public boolean supports(GitProvider provider) {
        return byProvider.containsKey(provider);
    }

    /**
     * Retrieves the client adapter for the specified provider or throws.
     * Subclasses may safely override this method to customize resolution.
     *
     * @param provider the Git provider required
     * @return the corresponding {@link GitProviderClient}
     */
    public GitProviderClient require(GitProvider provider) {
        GitProviderClient client = byProvider.get(provider);
        if (client == null) {
            throw ApiException.providerNotSupported();
        }
        return client;
    }
}
