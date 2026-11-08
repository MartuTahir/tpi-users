package ar.edu.utn.frc.tup.p4.privacy.wire;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The JSON fixtures are the contract: a micro may implement it without this
 * library. Every fixture must serialize byte-for-byte (as a tree) from the
 * records and read back, with Jackson 2 (Boot 3 consumers) and Jackson 3
 * (Boot 4 consumers).
 */
class WireContractTest {

    private static final String RECEIVED = "/fixtures/request-received.v1.json";
    private static final String TASK = "/fixtures/task-issued.v1.json";

    private static String fixture(String path) throws IOException {
        try (InputStream in = WireContractTest.class.getResourceAsStream(path)) {
            return new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        }
    }

    private static PrivacyEnvelope<RequestReceivedPayload> received() {
        return new PrivacyEnvelope<>("7d5f3c1e-0000-4000-8000-000000000001",
                PrivacyEventTypes.REQUEST_RECEIVED, 1, "2026-11-07T12:00:00Z",
                "users-service", "11111111-1111-4111-8111-111111111111",
                new RequestReceivedPayload("22222222-2222-4222-8222-222222222222",
                        "DR-2026-000001", "33333333-3333-4333-8333-333333333333",
                        "ERASURE", "SELF", "SCREEN", "es", "2026-11-12T12:00:00Z",
                        "11111111-1111-4111-8111-111111111111"));
    }

    private static PrivacyEnvelope<TaskIssuedPayload> task() {
        return new PrivacyEnvelope<>("7d5f3c1e-0000-4000-8000-000000000002",
                PrivacyEventTypes.TASK_ISSUED, 1, "2026-11-07T12:00:01Z",
                "users-service", null,
                new TaskIssuedPayload("44444444-4444-4444-8444-444444444444",
                        "PEER_REVIEW", "22222222-2222-4222-8222-222222222222",
                        "PLATFORM", "PLATFORM_PEER",
                        List.of("55555555-5555-4555-8555-555555555555"),
                        "2026-11-12T12:00:00Z"));
    }

    @Test
    void jackson2_writes_exactly_the_fixtures() throws Exception {
        var mapper = new com.fasterxml.jackson.databind.ObjectMapper();

        assertThat(mapper.readTree(mapper.writeValueAsString(received())))
                .isEqualTo(mapper.readTree(fixture(RECEIVED)));
        assertThat(mapper.readTree(mapper.writeValueAsString(task())))
                .isEqualTo(mapper.readTree(fixture(TASK)));
    }

    @Test
    void jackson3_writes_exactly_the_fixtures() throws Exception {
        var mapper = new tools.jackson.databind.ObjectMapper();

        assertThat(mapper.readTree(mapper.writeValueAsString(received())))
                .isEqualTo(mapper.readTree(fixture(RECEIVED)));
        assertThat(mapper.readTree(mapper.writeValueAsString(task())))
                .isEqualTo(mapper.readTree(fixture(TASK)));
    }

    @Test
    void the_fixtures_read_back_into_the_records_with_both_majors() throws Exception {
        var jackson2 = new com.fasterxml.jackson.databind.ObjectMapper();
        var jackson3 = new tools.jackson.databind.ObjectMapper();
        var type2 = jackson2.getTypeFactory().constructParametricType(
                PrivacyEnvelope.class, RequestReceivedPayload.class);
        var type3 = jackson3.getTypeFactory().constructParametricType(
                PrivacyEnvelope.class, RequestReceivedPayload.class);

        PrivacyEnvelope<RequestReceivedPayload> a = jackson2.readValue(fixture(RECEIVED), type2);
        PrivacyEnvelope<RequestReceivedPayload> b = jackson3.readValue(fixture(RECEIVED), type3);

        assertThat(a).isEqualTo(received());
        assertThat(b).isEqualTo(received());
    }

    @Test
    void no_wire_name_leaks_personal_data() throws Exception {
        String json = fixture(RECEIVED) + fixture(TASK);

        assertThat(json).doesNotContain("\"email\"", "\"name\"", "\"legajo\"",
                "first_names", "last_names");
    }
}
