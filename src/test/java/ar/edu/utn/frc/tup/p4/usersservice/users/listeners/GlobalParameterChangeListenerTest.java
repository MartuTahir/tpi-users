package ar.edu.utn.frc.tup.p4.usersservice.users.listeners;

import ar.edu.utn.frc.tup.p4.usersservice.config.BackofficeClientProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.GlobalParameterContractProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.TrustedDeviceProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.parameters.DynamicParametersFixture;
import ar.edu.utn.frc.tup.p4.usersservice.shared.parameters.InstitutionalDomainsRefresher;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.annotation.KafkaListener;

import java.time.Duration;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * The parameter-change listener is an invalidation hint: a matching event asks
 * the refresher for an authenticated Backoffice read, and only that answer
 * changes the domains. Nothing in the event beyond its type and key is used.
 */
class GlobalParameterChangeListenerTest {

    private static final String DOMAIN_KEY = "PAR-26";
    private static final TrustedDeviceProperties DEVICES = new TrustedDeviceProperties(Duration.ofDays(10), 5, 10,
            Duration.ofHours(48), Duration.ofSeconds(10), "PAR-99");

    private final ObjectMapper mapper = JsonMapper.builder().build();
    private final GlobalParameterContractProperties contract =
            new GlobalParameterContractProperties("GLOBAL_CONFIGURATION_CHANGED");
    private final BackofficeClientProperties backoffice = new BackofficeClientProperties(
            "http://api-gateway:8080", "/api/backoffice/parameters", "backoffice-service",
            "backoffice.parameters.read", DOMAIN_KEY, Duration.ofSeconds(3));

    private InstitutionalDomainsRefresher refresher;
    private GlobalParameterChangeListener listener;

    @BeforeEach
    void setUp() {
        refresher = mock(InstitutionalDomainsRefresher.class);
        listener = new GlobalParameterChangeListener(mapper, contract, backoffice, DEVICES,
                DynamicParametersFixture.defaults(), refresher);
    }

    private static String event(String paramKey, String valueJson, int version) {
        return """
               {"event_id":"%s","event_type":"GLOBAL_CONFIGURATION_CHANGED","event_version":1,
                "timestamp":"2026-10-14T12:00:00Z","producer":"tema-12-backoffice-service",
                "payload":{"param_key":"%s","value":%s,"version":%d}}
               """.formatted(UUID.randomUUID(), paramKey, valueJson, version);
    }

    @Test
    void the_event_backoffice_publishes_asks_for_a_read() {
        listener.consume("""
                {"event_id":"%s","event_type":"GLOBAL_CONFIGURATION_CHANGED","event_version":1,
                 "timestamp":"2026-10-16T12:00:00Z","producer":"tema-12-backoffice-service",
                 "payload":{"param_key":"PAR-26","value":["frc.utn.edu.ar","utn.edu.ar"],"version":2,
                  "old_value":"[\\"frc.utn.edu.ar\\"]","new_value":"[\\"frc.utn.edu.ar\\",\\"utn.edu.ar\\"]",
                  "changed_by":"admin-1","changed_at":"2026-10-16T12:00:00Z"}}
                """.formatted(UUID.randomUUID()));

        verify(refresher).requestRead();
    }

    @Test
    void a_flood_of_events_only_asks_the_refresher_which_coalesces_them() {
        for (int i = 0; i < 50; i++) {
            listener.consume(event(DOMAIN_KEY, "[\"evil.example\"]", 1000 + i));
        }

        verify(refresher, times(50)).requestRead();
    }

    @Test
    void producer_and_envelope_version_are_not_required_for_a_hint() {
        listener.consume("""
                {"event_type":"GLOBAL_CONFIGURATION_CHANGED","event_version":2,
                 "producer":"renamed-backoffice","payload":{"param_key":"PAR-26"}}
                """);

        verify(refresher).requestRead();
    }

    @Test
    void every_instance_gets_a_configurable_consumer_group_starting_at_the_latest_offset() throws Exception {
        KafkaListener annotation = GlobalParameterChangeListener.class
                .getMethod("consume", String.class).getAnnotation(KafkaListener.class);

        assertThat(annotation.groupId()).isEqualTo("${users.kafka.global-parameters.group-id}");
        assertThat(annotation.properties()).containsExactly("auto.offset.reset=latest");
    }

    @Test
    void a_change_of_a_t01_parameter_asks_for_a_read() {
        listener.consume(event("t01.jwt.refresh_ttl_days", "10", 2));

        verify(refresher).requestRead();
    }

    @Test
    void the_definition_of_a_t01_parameter_asks_for_a_read() {
        listener.consume(event("t01.jwt.refresh_ttl_days", "7", 1)
                .replace("GLOBAL_CONFIGURATION_CHANGED", "PARAMETER_DEFINITION_CREATED"));

        verify(refresher).requestRead();
    }

    @Test
    void the_definition_of_a_parameter_this_service_does_not_read_is_ignored() {
        listener.consume(event("t10.unit.characters_limit", "250", 1)
                .replace("GLOBAL_CONFIGURATION_CHANGED", "PARAMETER_DEFINITION_CREATED"));
        listener.consume(event(DOMAIN_KEY, "[\"utn.edu.ar\"]", 1)
                .replace("GLOBAL_CONFIGURATION_CHANGED", "PARAMETER_DEFINITION_CREATED"));

        verifyNoInteractions(refresher);
    }

    @Test
    void an_event_for_another_parameter_is_ignored() {
        listener.consume(event("PAR-01", "{\"easy\":100}", 1));

        verifyNoInteractions(refresher);
    }

    @Test
    void a_camel_case_envelope_is_ignored() {
        listener.consume("""
                {"eventId":"%s","eventType":"GLOBAL_CONFIGURATION_CHANGED","eventVersion":1,
                 "payload":{"paramKey":"%s"}}
                """.formatted(UUID.randomUUID(), DOMAIN_KEY));

        verifyNoInteractions(refresher);
    }

    @Test
    void an_unknown_event_type_is_ignored() {
        listener.consume(event(DOMAIN_KEY, "[\"utn.edu.ar\"]", 1)
                .replace("GLOBAL_CONFIGURATION_CHANGED", "SOMETHING_ELSE"));

        verifyNoInteractions(refresher);
    }

    @Test
    void a_record_that_is_not_json_is_ignored() {
        listener.consume("not json{");

        verifyNoInteractions(refresher);
    }

    @Test
    void a_record_without_an_event_type_is_ignored() {
        listener.consume(event(DOMAIN_KEY, "[\"utn.edu.ar\"]", 1)
                .replace("\"event_type\":\"GLOBAL_CONFIGURATION_CHANGED\",", ""));

        verifyNoInteractions(refresher);
    }

    @Test
    void a_payload_that_is_not_an_object_is_ignored() {
        listener.consume("""
                {"event_type":"GLOBAL_CONFIGURATION_CHANGED","payload":"text"}
                """);

        verifyNoInteractions(refresher);
    }

    @Test
    void a_record_without_a_payload_or_key_is_ignored() {
        listener.consume("""
                {"event_type":"GLOBAL_CONFIGURATION_CHANGED"}
                """);
        listener.consume("""
                {"event_type":"GLOBAL_CONFIGURATION_CHANGED","payload":{"value":["evil.example"]}}
                """);

        verifyNoInteractions(refresher);
    }

    @Test
    void an_event_for_the_trusted_device_limit_asks_for_a_read_too() {
        listener.consume(event("PAR-99", "3", 4));

        verify(refresher).requestRead();
    }

    @Test
    void an_event_for_any_other_key_is_still_discarded() {
        listener.consume(event("PAR-77", "3", 4));

        verifyNoInteractions(refresher);
    }
}
