package ar.edu.utn.frc.tup.p4.usersservice.users.listeners;

import ar.edu.utn.frc.tup.p4.usersservice.config.BackofficeClientProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.GlobalParameterContractProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.RegistrationProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.parameters.InstitutionalDomainsProvider;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The parameter-change listener: a cache with a version guard, not a domain
 * write. Non-matching records are discarded; a newer version replaces the
 * cached domains.
 */
class GlobalParameterChangeListenerTest {

    private static final String DOMAIN_KEY = "PAR-26";

    private final ObjectMapper mapper = JsonMapper.builder().build();

    private GlobalParameterChangeListener listener;
    private InstitutionalDomainsProvider provider;

    @BeforeEach
    void setUp() {
        GlobalParameterContractProperties contract = new GlobalParameterContractProperties(
                "GLOBAL_CONFIGURATION_CHANGED", 1, "tema-12-backoffice-service");
        BackofficeClientProperties backoffice = new BackofficeClientProperties(
                "http://api-gateway:8080", "/api/backoffice/parameters", "backoffice-service",
                "backoffice.parameters.read", DOMAIN_KEY, Duration.ofSeconds(3));
        provider = new InstitutionalDomainsProvider(
                new RegistrationProperties(List.of("frc.utn.edu.ar"), Duration.ofDays(7)));
        listener = new GlobalParameterChangeListener(mapper, contract, backoffice, provider);
    }

    private static String event(String paramKey, String valueJson, int version) {
        return """
               {"event_id":"%s","event_type":"GLOBAL_CONFIGURATION_CHANGED","event_version":1,
                "timestamp":"2026-10-14T12:00:00Z","producer":"tema-12-backoffice-service",
                "payload":{"param_key":"%s","value":%s,"version":%d}}
               """.formatted(UUID.randomUUID(), paramKey, valueJson, version);
    }

    @Test
    void a_newer_version_refreshes_the_domains() {
        listener.consume(event(DOMAIN_KEY, "[\"utn.edu.ar\"]", 1));

        assertThat(provider.domains()).containsExactly("utn.edu.ar");
        assertThat(provider.version()).isEqualTo(1);
    }

    @Test
    void the_payload_backoffice_publishes_refreshes_the_domains() {
        String published = """
                {"event_id":"%s","event_type":"GLOBAL_CONFIGURATION_CHANGED","event_version":1,
                 "timestamp":"2026-10-16T12:00:00Z","producer":"tema-12-backoffice-service",
                 "payload":{"param_key":"PAR-26","value":["frc.utn.edu.ar","utn.edu.ar"],"version":2,
                  "old_value":"[\\"frc.utn.edu.ar\\"]","new_value":"[\\"frc.utn.edu.ar\\",\\"utn.edu.ar\\"]",
                  "changed_by":"admin-1","changed_at":"2026-10-16T12:00:00Z"}}
                """.formatted(UUID.randomUUID());

        listener.consume(published);

        assertThat(provider.domains()).containsExactly("frc.utn.edu.ar", "utn.edu.ar");
        assertThat(provider.version()).isEqualTo(2);
    }

    @Test
    void a_payload_without_a_version_is_ignored() {
        String withoutVersion = event(DOMAIN_KEY, "[\"utn.edu.ar\"]", 1)
                .replace(",\"version\":1", "");

        listener.consume(withoutVersion);

        assertThat(provider.domains()).containsExactly("frc.utn.edu.ar");
        assertThat(provider.version()).isZero();
    }

    @Test
    void a_camel_case_envelope_is_ignored() {
        String camel = """
                {"eventId":"%s","eventType":"GLOBAL_CONFIGURATION_CHANGED","eventVersion":1,
                 "timestamp":"2026-10-14T12:00:00Z","producer":"tema-12-backoffice-service",
                 "payload":{"paramKey":"%s","value":["utn.edu.ar"],"version":1}}
                """.formatted(UUID.randomUUID(), DOMAIN_KEY);

        listener.consume(camel);

        assertThat(provider.domains()).containsExactly("frc.utn.edu.ar");
    }

    @Test
    void an_event_for_another_parameter_is_ignored() {
        listener.consume(event("PAR-01", "{\"easy\":100}", 1));

        assertThat(provider.domains()).containsExactly("frc.utn.edu.ar");
    }

    @Test
    void an_older_or_equal_version_is_ignored() {
        listener.consume(event(DOMAIN_KEY, "[\"utn.edu.ar\"]", 2));
        listener.consume(event(DOMAIN_KEY, "[\"gmail.com\"]", 1));

        assertThat(provider.domains()).containsExactly("utn.edu.ar");
        assertThat(provider.version()).isEqualTo(2);
    }

    @Test
    void a_non_array_value_is_ignored() {
        listener.consume(event(DOMAIN_KEY, "{\"unexpected\":true}", 1));

        assertThat(provider.domains()).containsExactly("frc.utn.edu.ar");
    }

    @Test
    void an_unknown_event_type_is_ignored() {
        String unknown = event(DOMAIN_KEY, "[\"utn.edu.ar\"]", 1)
                .replace("GLOBAL_CONFIGURATION_CHANGED", "SOMETHING_ELSE");

        listener.consume(unknown);

        assertThat(provider.domains()).containsExactly("frc.utn.edu.ar");
    }

    @Test
    void a_record_that_is_not_json_is_ignored() {
        listener.consume("not json{");

        assertThat(provider.domains()).containsExactly("frc.utn.edu.ar");
        assertThat(provider.version()).isZero();
    }

    @Test
    void a_record_without_an_event_type_is_ignored() {
        String withoutType = event(DOMAIN_KEY, "[\"utn.edu.ar\"]", 1)
                .replace("\"event_type\":\"GLOBAL_CONFIGURATION_CHANGED\",", "");

        listener.consume(withoutType);

        assertThat(provider.domains()).containsExactly("frc.utn.edu.ar");
    }

    @Test
    void an_unsupported_event_version_is_ignored() {
        String version2 = event(DOMAIN_KEY, "[\"utn.edu.ar\"]", 1)
                .replace("\"event_version\":1", "\"event_version\":2");

        listener.consume(version2);

        assertThat(provider.domains()).containsExactly("frc.utn.edu.ar");
    }

    @Test
    void a_record_without_an_event_version_is_ignored() {
        String withoutVersion = event(DOMAIN_KEY, "[\"utn.edu.ar\"]", 1)
                .replace("\"event_version\":1,", "");

        listener.consume(withoutVersion);

        assertThat(provider.domains()).containsExactly("frc.utn.edu.ar");
    }

    @Test
    void an_event_from_another_producer_is_ignored() {
        String otherProducer = event(DOMAIN_KEY, "[\"utn.edu.ar\"]", 1)
                .replace("tema-12-backoffice-service", "tema-02-cursos-matricula");

        listener.consume(otherProducer);

        assertThat(provider.domains()).containsExactly("frc.utn.edu.ar");
    }

    @Test
    void a_record_without_a_producer_is_ignored() {
        String withoutProducer = event(DOMAIN_KEY, "[\"utn.edu.ar\"]", 1)
                .replace("\"producer\":\"tema-12-backoffice-service\",", "");

        listener.consume(withoutProducer);

        assertThat(provider.domains()).containsExactly("frc.utn.edu.ar");
    }

    @Test
    void a_payload_that_is_not_an_object_is_ignored() {
        String stringPayload = """
                {"event_id":"%s","event_type":"GLOBAL_CONFIGURATION_CHANGED","event_version":1,
                 "producer":"tema-12-backoffice-service","payload":"text"}
                """.formatted(UUID.randomUUID());

        listener.consume(stringPayload);

        assertThat(provider.domains()).containsExactly("frc.utn.edu.ar");
    }

    @Test
    void a_record_without_a_payload_is_ignored() {
        String noPayload = """
                {"event_id":"%s","event_type":"GLOBAL_CONFIGURATION_CHANGED","event_version":1,
                 "producer":"tema-12-backoffice-service"}
                """.formatted(UUID.randomUUID());

        listener.consume(noPayload);

        assertThat(provider.domains()).containsExactly("frc.utn.edu.ar");
    }

    @Test
    void a_payload_whose_version_is_not_a_number_is_ignored() {
        listener.consume(event(DOMAIN_KEY, "[\"utn.edu.ar\"]", 1)
                .replace("\"version\":1", "\"version\":\"abc\""));

        assertThat(provider.domains()).containsExactly("frc.utn.edu.ar");
        assertThat(provider.version()).isZero();
    }

    @Test
    void a_payload_without_a_value_is_ignored() {
        String noValue = event(DOMAIN_KEY, "[\"utn.edu.ar\"]", 1)
                .replace("\"value\":[\"utn.edu.ar\"],", "");

        listener.consume(noValue);

        assertThat(provider.domains()).containsExactly("frc.utn.edu.ar");
    }

    @Test
    void an_empty_domain_list_is_ignored() {
        listener.consume(event(DOMAIN_KEY, "[]", 1));

        assertThat(provider.domains()).containsExactly("frc.utn.edu.ar");
        assertThat(provider.version()).isZero();
    }

    @Test
    void blank_and_non_text_entries_are_dropped_from_the_list() {
        listener.consume(event(DOMAIN_KEY, "[\" \", 5, null, \"utn.edu.ar\"]", 1));

        assertThat(provider.domains()).containsExactly("utn.edu.ar");
    }
}
