package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

import ar.edu.utn.frc.tup.p4.usersservice.config.KafkaTopicsProperties;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class ParameterCatalogTest {

    /**
     * Fingerprint of the declared list at {@link #EXPECTED_VERSION}: keys, types,
     * scopes, defaults, ranges and readiness (not the wording). When the
     * list changes this fails: bump {@code CATALOG_VERSION} and update both
     * constants here.
     */
    private static final String EXPECTED_FINGERPRINT = String.join("\n",
            "t01.jwt.refresh_ttl_days|SYSTEM|PLATFORM|INTEGER|7|{min=1, max=30}|READY",
            "t01.registration.invitation_ttl_days|SYSTEM|ORGANIZATION|INTEGER|7|{min=1, max=30}|READY",
            "t01.invitations.staff_ttl_hours|SYSTEM|ORGANIZATION|INTEGER|168|{min=24, max=336}|READY",
            "t01.device_history.retention_days|SYSTEM|ORGANIZATION|INTEGER|365|{min=30, max=730}|READY",
            "t01.whitelist.request_expiration_days|SYSTEM|ORGANIZATION|INTEGER|7|{min=1, max=30}|READY");
    private static final long EXPECTED_VERSION = 3;

    private final ObjectMapper wire = KafkaEventMapper.snakeCase(
            new ObjectMapper().registerModule(new JavaTimeModule()));

    @Test
    void catalogVersionMustBeBumpedWhenTheListChanges() throws Exception {
        String fingerprint = ParameterCatalog.ENTRIES.stream()
                .map(entry -> String.join("|", entry.paramKey(), entry.parameterType(), entry.scope(),
                        entry.valueType(), String.valueOf(entry.defaultValue()),
                        String.valueOf(entry.validationRules()), entry.readiness()))
                .collect(Collectors.joining("\n"));

        assertThat(fingerprint)
                .as("the list changed: bump ParameterCatalog.CATALOG_VERSION and update this test")
                .isEqualTo(EXPECTED_FINGERPRINT);
        assertThat(ParameterCatalog.CATALOG_VERSION).isEqualTo(EXPECTED_VERSION);
    }

    @Test
    void declaredKeysUseTheUsersPrefix() {
        assertThat(ParameterCatalog.ENTRIES)
                .allSatisfy(entry -> assertThat(entry.paramKey())
                        .startsWith("t01.")
                        .hasSizeLessThanOrEqualTo(50)
                        .matches("^[a-z0-9_.-]+$"));
    }

    @Test
    void envelopeIsSnakeCaseWithTheBackofficeContractFields() throws Exception {
        EventEnvelope<Object> envelope = EventEnvelope.create(
                ParameterCatalog.EVENT_TYPE, ParameterCatalog.EVENT_VERSION, ParameterCatalog.payload());

        JsonNode json = wire.readTree(wire.writeValueAsString(envelope));

        assertThat(json.get("event_type").asText()).isEqualTo("PARAMETER_CATALOG_DECLARED");
        assertThat(json.get("event_version").asInt()).isEqualTo(1);
        assertThat(json.get("producer").asText()).isEqualTo("tema-01-users-service");
        assertThat(json.has("event_id")).isTrue();
        assertThat(json.has("timestamp")).isTrue();
        JsonNode payload = json.get("payload");
        assertThat(payload.get("owner_microservice").asText()).isEqualTo("T01_USERS");
        assertThat(payload.get("catalog_version").asLong()).isEqualTo(ParameterCatalog.CATALOG_VERSION);
        assertThat(payload.get("parameters").isArray()).isTrue();
        // The catalog is platform-wide: the envelope carries the organization field, empty.
        assertThat(json.has("organization_id")).isTrue();
        assertThat(json.get("organization_id").isNull()).isTrue();
        assertThat(json.toString()).doesNotContain("eventType", "ownerMicroservice", "catalogVersion");
    }

    @Test
    void eachDeclaredEntryCarriesItsScope() throws Exception {
        JsonNode parameters = wire.readTree(wire.writeValueAsString(ParameterCatalog.payload()))
                .get("parameters");

        Map<String, String> scopes = new LinkedHashMap<>();
        parameters.forEach(node -> scopes.put(node.get("param_key").asText(),
                node.has("scope") && !node.get("scope").isNull() ? node.get("scope").asText() : null));

        assertThat(scopes)
                .as("the refresh-token lifetime is platform-wide; the rest is per organization")
                .containsEntry("t01.jwt.refresh_ttl_days", "PLATFORM")
                .containsEntry("t01.registration.invitation_ttl_days", "ORGANIZATION")
                .containsEntry("t01.invitations.staff_ttl_hours", "ORGANIZATION")
                .containsEntry("t01.device_history.retention_days", "ORGANIZATION")
                .containsEntry("t01.whitelist.request_expiration_days", "ORGANIZATION");
    }

    @Test
    void publishesToUsersEventsKeyedByTheOwner() {
        AccountEventPublisher outbox = mock(AccountEventPublisher.class);
        KafkaTopicsProperties topics = new KafkaTopicsProperties("users.events", "n", "a", "c");
        ParameterCatalogPublisher publisher = new ParameterCatalogPublisher(outbox, topics, new NoopTxManager());

        publisher.publish();

        ArgumentCaptor<AccountEventPublisher.EventSource> source =
                ArgumentCaptor.forClass(AccountEventPublisher.EventSource.class);
        ArgumentCaptor<Object> payload = ArgumentCaptor.forClass(Object.class);
        verify(outbox).publish(eq("users.events"), eq("T01_USERS"), eq("PARAMETER_CATALOG_DECLARED"), eq(1),
                source.capture(), payload.capture());
        // A platform event: no organization scope, which the user/session overload would reject.
        assertThat(source.getValue().aggregateType()).isEqualTo("parameter_catalog");
        assertThat(source.getValue().aggregateId()).isNotNull();
        assertThat(source.getValue().organizationId()).isNull();
        assertThat(payload.getValue()).isEqualTo(ParameterCatalog.payload());
    }

    /** Transaction manager that does nothing, enough to run a TransactionTemplate. */
    private static final class NoopTxManager extends AbstractPlatformTransactionManager {
        @Override
        protected Object doGetTransaction() {
            return new Object();
        }

        @Override
        protected void doBegin(Object transaction, org.springframework.transaction.TransactionDefinition definition) {
            // nothing to begin
        }

        @Override
        protected void doCommit(DefaultTransactionStatus status) {
            // nothing to commit
        }

        @Override
        protected void doRollback(DefaultTransactionStatus status) {
            // nothing to roll back
        }
    }
}
