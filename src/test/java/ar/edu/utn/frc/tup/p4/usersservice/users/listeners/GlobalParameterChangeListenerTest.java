package ar.edu.utn.frc.tup.p4.usersservice.users.listeners;

import ar.edu.utn.frc.tup.p4.usersservice.config.BackofficeClientProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.GlobalParameterContractProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.RegistrationProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.parameters.BackofficeParameterClient;
import ar.edu.utn.frc.tup.p4.usersservice.shared.parameters.InstitutionalDomainsProvider;
import ar.edu.utn.frc.tup.p4.usersservice.shared.parameters.InstitutionalDomainsRefresher;
import ar.edu.utn.frc.tup.p4.usersservice.shared.parameters.ParameterValue;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.annotation.KafkaListener;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * The parameter-change listener is an invalidation hint: a matching event
 * triggers the authenticated Backoffice read, and only that answer changes the
 * domains. The event's own value is never applied.
 */
class GlobalParameterChangeListenerTest {

    private static final String DOMAIN_KEY = "PAR-26";

    private final ObjectMapper mapper = JsonMapper.builder().build();

    private BackofficeParameterClient client;
    private InstitutionalDomainsProvider provider;
    private GlobalParameterChangeListener listener;

    @BeforeEach
    void setUp() {
        GlobalParameterContractProperties contract = new GlobalParameterContractProperties(
                "GLOBAL_CONFIGURATION_CHANGED", 1, "tema-12-backoffice-service");
        BackofficeClientProperties backoffice = new BackofficeClientProperties(
                "http://api-gateway:8080", "/api/backoffice/parameters", "backoffice-service",
                "backoffice.parameters.read", DOMAIN_KEY, Duration.ofSeconds(3));
        client = mock(BackofficeParameterClient.class);
        provider = new InstitutionalDomainsProvider(
                new RegistrationProperties(List.of("frc.utn.edu.ar"), Duration.ofDays(7)));
        listener = new GlobalParameterChangeListener(mapper, contract, backoffice,
                new InstitutionalDomainsRefresher(client, provider));
    }

    private void backofficeAnswers(List<String> domains, int version) {
        when(client.fetchDomainParameter()).thenReturn(Optional.of(new ParameterValue(domains, version)));
    }

    private static String event(String paramKey, String valueJson, int version) {
        return """
               {"event_id":"%s","event_type":"GLOBAL_CONFIGURATION_CHANGED","event_version":1,
                "timestamp":"2026-10-14T12:00:00Z","producer":"tema-12-backoffice-service",
                "payload":{"param_key":"%s","value":%s,"version":%d}}
               """.formatted(UUID.randomUUID(), paramKey, valueJson, version);
    }

    @Test
    void the_event_backoffice_publishes_triggers_a_read_of_the_parameter() {
        backofficeAnswers(List.of("frc.utn.edu.ar", "utn.edu.ar"), 2);
        String published = """
                {"event_id":"%s","event_type":"GLOBAL_CONFIGURATION_CHANGED","event_version":1,
                 "timestamp":"2026-10-16T12:00:00Z","producer":"tema-12-backoffice-service",
                 "payload":{"param_key":"PAR-26","value":["frc.utn.edu.ar","utn.edu.ar"],"version":2,
                  "old_value":"[\\"frc.utn.edu.ar\\"]","new_value":"[\\"frc.utn.edu.ar\\",\\"utn.edu.ar\\"]",
                  "changed_by":"admin-1","changed_at":"2026-10-16T12:00:00Z"}}
                """.formatted(UUID.randomUUID());

        listener.consume(published);

        verify(client).fetchDomainParameter();
        assertThat(provider.domains()).containsExactly("frc.utn.edu.ar", "utn.edu.ar");
        assertThat(provider.version()).isEqualTo(2);
    }

    @Test
    void a_forged_event_cannot_widen_the_accepted_domains() {
        backofficeAnswers(List.of("frc.utn.edu.ar"), 1);

        listener.consume(event(DOMAIN_KEY, "[\"frc.utn.edu.ar\",\"evil.example\"]", 999));

        assertThat(provider.domains()).containsExactly("frc.utn.edu.ar").doesNotContain("evil.example");
        assertThat(provider.version()).isEqualTo(1);
    }

    @Test
    void a_forged_event_while_backoffice_is_down_changes_nothing() {
        when(client.fetchDomainParameter()).thenReturn(Optional.empty());

        listener.consume(event(DOMAIN_KEY, "[\"evil.example\"]", 999));

        assertThat(provider.domains()).containsExactly("frc.utn.edu.ar");
        assertThat(provider.version()).isZero();
    }

    @Test
    void an_event_without_value_or_version_still_triggers_the_read() {
        backofficeAnswers(List.of("utn.edu.ar"), 3);
        String keyOnly = """
                {"event_id":"%s","event_type":"GLOBAL_CONFIGURATION_CHANGED","event_version":1,
                 "producer":"tema-12-backoffice-service","payload":{"param_key":"PAR-26"}}
                """.formatted(UUID.randomUUID());

        listener.consume(keyOnly);

        assertThat(provider.domains()).containsExactly("utn.edu.ar");
    }

    @Test
    void every_instance_gets_its_own_consumer_group_starting_at_the_latest_offset() throws Exception {
        KafkaListener annotation = GlobalParameterChangeListener.class
                .getMethod("consume", String.class).getAnnotation(KafkaListener.class);

        assertThat(annotation.groupId())
                .startsWith("users-service-parameters-")
                .contains("#{T(java.util.UUID).randomUUID()}");
        assertThat(annotation.properties()).containsExactly("auto.offset.reset=latest");
    }

    @Test
    void an_event_for_another_parameter_is_ignored() {
        listener.consume(event("PAR-01", "{\"easy\":100}", 1));

        verifyNoInteractions(client);
    }

    @Test
    void a_camel_case_envelope_is_ignored() {
        String camel = """
                {"eventId":"%s","eventType":"GLOBAL_CONFIGURATION_CHANGED","eventVersion":1,
                 "timestamp":"2026-10-14T12:00:00Z","producer":"tema-12-backoffice-service",
                 "payload":{"paramKey":"%s","value":["utn.edu.ar"],"version":1}}
                """.formatted(UUID.randomUUID(), DOMAIN_KEY);

        listener.consume(camel);

        verifyNoInteractions(client);
    }

    @Test
    void an_unknown_event_type_is_ignored() {
        listener.consume(event(DOMAIN_KEY, "[\"utn.edu.ar\"]", 1)
                .replace("GLOBAL_CONFIGURATION_CHANGED", "SOMETHING_ELSE"));

        verifyNoInteractions(client);
    }

    @Test
    void a_record_that_is_not_json_is_ignored() {
        listener.consume("not json{");

        verifyNoInteractions(client);
    }

    @Test
    void a_record_without_an_event_type_is_ignored() {
        listener.consume(event(DOMAIN_KEY, "[\"utn.edu.ar\"]", 1)
                .replace("\"event_type\":\"GLOBAL_CONFIGURATION_CHANGED\",", ""));

        verifyNoInteractions(client);
    }

    @Test
    void an_unsupported_event_version_is_ignored() {
        listener.consume(event(DOMAIN_KEY, "[\"utn.edu.ar\"]", 1)
                .replace("\"event_version\":1", "\"event_version\":2"));

        verifyNoInteractions(client);
    }

    @Test
    void a_record_without_an_event_version_is_ignored() {
        listener.consume(event(DOMAIN_KEY, "[\"utn.edu.ar\"]", 1)
                .replace("\"event_version\":1,", ""));

        verifyNoInteractions(client);
    }

    @Test
    void an_event_from_another_producer_is_ignored() {
        listener.consume(event(DOMAIN_KEY, "[\"utn.edu.ar\"]", 1)
                .replace("tema-12-backoffice-service", "tema-02-cursos-matricula"));

        verifyNoInteractions(client);
    }

    @Test
    void a_record_without_a_producer_is_ignored() {
        listener.consume(event(DOMAIN_KEY, "[\"utn.edu.ar\"]", 1)
                .replace("\"producer\":\"tema-12-backoffice-service\",", ""));

        verifyNoInteractions(client);
    }

    @Test
    void a_payload_that_is_not_an_object_is_ignored() {
        listener.consume("""
                {"event_id":"%s","event_type":"GLOBAL_CONFIGURATION_CHANGED","event_version":1,
                 "producer":"tema-12-backoffice-service","payload":"text"}
                """.formatted(UUID.randomUUID()));

        verifyNoInteractions(client);
    }

    @Test
    void a_record_without_a_payload_is_ignored() {
        listener.consume("""
                {"event_id":"%s","event_type":"GLOBAL_CONFIGURATION_CHANGED","event_version":1,
                 "producer":"tema-12-backoffice-service"}
                """.formatted(UUID.randomUUID()));

        verifyNoInteractions(client);
    }
}
