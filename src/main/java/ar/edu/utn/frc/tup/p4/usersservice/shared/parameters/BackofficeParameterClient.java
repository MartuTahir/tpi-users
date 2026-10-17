package ar.edu.utn.frc.tup.p4.usersservice.shared.parameters;

import ar.edu.utn.frc.tup.p4.usersservice.config.BackofficeClientProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.IdentityHeaders;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.ServiceTokenProvider;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.URI;
import java.net.http.HttpClient;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Fetches the institutional-domain parameter from Backoffice through the
 * gateway and with this service's own token. Never throws: any answer other
 * than a well-formed 200 is empty, so the caller keeps its current value.
 */
@Component
public class BackofficeParameterClient {

    /** Logs failed lookups, never the value or the token. */
    private static final Logger LOG = LoggerFactory.getLogger(BackofficeParameterClient.class);

    /** MDC key RequestLogFilter stores the incoming request id under. */
    private static final String MDC_REQUEST_ID = "requestId";

    /** Backoffice answered the parameter. */
    private static final int HTTP_OK = 200;

    /** Supplies the service token for Backoffice. */
    private final ServiceTokenProvider serviceTokens;

    /** Gateway URL, path, audience, scope, key and timeout. */
    private final BackofficeClientProperties props;

    /** HTTP client bound to the configured timeout. */
    private final RestClient rest;

    /**
     * Creates the client.
     *
     * @param serviceTokenProvider supplies the service token for Backoffice
     * @param properties gateway URL, path, audience, scope, key and timeout
     */
    public BackofficeParameterClient(ServiceTokenProvider serviceTokenProvider,
                                     BackofficeClientProperties properties) {
        this.serviceTokens = serviceTokenProvider;
        this.props = properties;
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(properties.timeout()).build());
        factory.setReadTimeout(properties.timeout());
        this.rest = RestClient.builder().requestFactory(factory).build();
    }

    /**
     * Fetches the configured institutional-domain parameter.
     *
     * @return the domains and their version, or empty when Backoffice did not
     *         answer a well-formed value
     */
    public Optional<ParameterValue> fetchDomainParameter() {
        URI uri = UriComponentsBuilder
                .fromUriString(props.baseUrl() + props.parametersPath() + "/" + props.domainKey())
                .build()
                .encode()
                .toUri();
        try {
            return rest.get()
                    .uri(uri)
                    .header(HttpHeaders.AUTHORIZATION,
                            "Bearer " + serviceTokens.tokenFor(props.audience(), Set.of(props.scope())))
                    .header(IdentityHeaders.REQUEST_ID, requestId())
                    .exchange((request, response) -> {
                        if (response.getStatusCode().value() != HTTP_OK) {
                            LOG.warn("BACKOFFICE_PARAMETER_LOOKUP_FAILED status={}",
                                    response.getStatusCode().value());
                            return Optional.empty();
                        }
                        ParameterResponseDto body = response.bodyTo(ParameterResponseDto.class);
                        if (body == null || body.value() == null || body.version() == null) {
                            LOG.warn("BACKOFFICE_PARAMETER_LOOKUP_FAILED reason=malformed-body");
                            return Optional.empty();
                        }
                        return Optional.of(new ParameterValue(body.value(), body.version()));
                    });
        } catch (RuntimeException exception) {
            LOG.warn("BACKOFFICE_PARAMETER_LOOKUP_FAILED cause={}",
                    exception.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    private static String requestId() {
        String incoming = MDC.get(MDC_REQUEST_ID);
        return incoming != null ? incoming : UUID.randomUUID().toString();
    }

    /**
     * The {@code GET /parameters/{key}} response body. {@code value} is the
     * array of institutional domains; single-word names keep the same wire key.
     *
     * @param key the parameter key echoed by Backoffice
     * @param value the array of institutional domains
     * @param version the parameter version
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    private record ParameterResponseDto(String key, List<String> value, Integer version) {
    }
}
