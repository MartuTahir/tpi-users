package ar.edu.utn.frc.tup.p4.usersservice.shared.parameters;

import ar.edu.utn.frc.tup.p4.usersservice.config.BackofficeClientProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.IdentityHeaders;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.ServiceTokenProvider;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.JsonNode;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Fetches a Backoffice parameter through the gateway and with this service's own
 * token. Never throws: any answer other than a well-formed 200 is empty, so the
 * caller keeps its current value. The institutional domains and the trusted-device
 * limit (DEC-55) share the same call and differ only in how the value is read.
 */
@SuppressWarnings("PMD.CommentSize")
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
        return fetch(props.domainKey()).flatMap(body -> {
            Optional<List<String>> domains = textArray(body.value());
            if (domains.isEmpty()) {
                LOG.warn("BACKOFFICE_PARAMETER_LOOKUP_FAILED reason=malformed-body");
                return Optional.empty();
            }
            return Optional.of(new ParameterValue(domains.get(), body.version()));
        });
    }

    /**
     * Fetches an integer parameter by key. A decimal with no fractional part
     * ({@code 5.0}) is read as {@code 5}; text, a real decimal or a value out of the
     * {@code int} range is a malformed answer.
     *
     * @param key the Backoffice parameter key; blank is never fetched
     * @return the integer and its version, or empty when Backoffice did not answer one
     */
    public Optional<IntegerParameterValue> fetchIntegerParameter(String key) {
        if (key == null || key.isBlank()) {
            return Optional.empty();
        }
        return fetch(key).flatMap(body -> {
            JsonNode value = body.value();
            boolean integral = value.isIntegralNumber() && value.canConvertToInt()
                    || value.isFloatingPointNumber() && value.asDouble() == Math.rint(value.asDouble())
                    && Math.abs(value.asDouble()) < Integer.MAX_VALUE;
            if (!integral) {
                LOG.warn("BACKOFFICE_PARAMETER_LOOKUP_FAILED reason=not-an-integer");
                return Optional.empty();
            }
            return Optional.of(new IntegerParameterValue((int) value.asDouble(), body.version()));
        });
    }

    private Optional<ParameterBody> fetch(String key) {
        URI uri = UriComponentsBuilder
                .fromUriString(props.baseUrl() + props.parametersPath() + "/" + key)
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
                            return Optional.<ParameterBody>empty();
                        }
                        ParameterBody body = response.bodyTo(ParameterBody.class);
                        if (body == null || body.value() == null || body.value().isNull()
                                || body.version() == null) {
                            LOG.warn("BACKOFFICE_PARAMETER_LOOKUP_FAILED reason=malformed-body");
                            return Optional.<ParameterBody>empty();
                        }
                        return Optional.of(body);
                    });
        } catch (RuntimeException exception) {
            LOG.warn("BACKOFFICE_PARAMETER_LOOKUP_FAILED cause={}",
                    exception.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    private static Optional<List<String>> textArray(JsonNode node) {
        if (!node.isArray()) {
            return Optional.empty();
        }
        List<String> out = new ArrayList<>();
        for (JsonNode item : node) {
            if (!item.isTextual()) {
                return Optional.empty();
            }
            out.add(item.textValue());
        }
        return Optional.of(out);
    }

    private static String requestId() {
        String incoming = MDC.get(MDC_REQUEST_ID);
        return incoming != null ? incoming : UUID.randomUUID().toString();
    }

    /**
     * The {@code GET /parameters/{key}} response body. {@code value} stays a JSON
     * tree because its type depends on the parameter: an array of domains or an integer.
     *
     * @param key the parameter key echoed by Backoffice
     * @param value the raw value
     * @param version the parameter version
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    private record ParameterBody(String key, JsonNode value, Integer version) {
    }
}
