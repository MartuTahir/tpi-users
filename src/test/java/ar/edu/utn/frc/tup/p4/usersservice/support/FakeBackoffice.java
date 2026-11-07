package ar.edu.utn.frc.tup.p4.usersservice.support;

import ar.edu.utn.frc.tup.p4.usersservice.shared.parameters.BackofficeParameterClient;
import ar.edu.utn.frc.tup.p4.usersservice.shared.parameters.ParameterValue;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

import java.util.List;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Backoffice's answer to the institutional-domain policy (PAR-26), so an integration test that
 * registers or links an account inside an organization does not need Backoffice running. Without it
 * the policy cannot be read and the request answers 503 ("organization email policy is temporarily
 * unavailable"). Every organization gets {@link #DOMAINS} as its institutional domains: the faculty
 * one the registration tests use and the university one the Google tests use.
 *
 * <p>Declare it on the tests that need it, as the base class asks:
 * {@code @Import(FakeBackoffice.Config.class)}. A test that needs another policy declares its own
 * {@code @MockitoBean BackofficeParameterClient} instead.
 */
public final class FakeBackoffice {

    /** The university domain, for the addresses of the Google tests. */
    public static final String DOMAIN = "utn.edu.ar";

    /** The domains every organization treats as institutional. */
    public static final List<String> DOMAINS = List.of("frc.utn.edu.ar", DOMAIN);

    private FakeBackoffice() {
    }

    /** Replaces the Backoffice parameter client for the test context. */
    @TestConfiguration
    public static class Config {

        /**
         * Builds the client that answers the same domains for every organization.
         *
         * @return the replacement client
         */
        @Bean
        @Primary
        BackofficeParameterClient fakeBackofficeParameterClient() {
            BackofficeParameterClient client = mock(BackofficeParameterClient.class);
            when(client.fetchDomainParameter(any())).thenReturn(Optional.of(new ParameterValue(DOMAINS, 1)));
            return client;
        }
    }
}
