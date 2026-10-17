package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

import static org.assertj.core.api.Assertions.assertThat;

class MDCTraceContextTest {

    @AfterEach
    void clearMdc() {
        MDC.clear();
    }

    @Test
    void kafka_context_restores_validated_headers_and_clears_them_after_consumption() {
        MDC.put("requestId", "outer-request");
        String traceparent = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";

        try (MDCTraceContext.Scope ignored = MDCTraceContext.open(traceparent, "req-42")) {
            assertThat(MDCTraceContext.traceparent()).isEqualTo(traceparent);
            assertThat(MDCTraceContext.requestId()).isEqualTo("req-42");
            assertThat(MDC.get("traceId")).isEqualTo("4bf92f3577b34da6a3ce929d0e0e4736");
        }

        assertThat(MDC.get("requestId")).isEqualTo("outer-request");
        assertThat(MDC.get("traceparent")).isNull();
        assertThat(MDC.get("traceId")).isNull();
    }

    @Test
    void invalid_or_missing_kafka_headers_get_fresh_context_without_leaking_values() {
        try (MDCTraceContext.Scope ignored = MDCTraceContext.open("00-00000000000000000000000000000000-0000000000000000-01",
                "bad value")) {
            assertThat(MDCTraceContext.traceparent()).matches(
                    "00-[0-9a-f]{32}-[0-9a-f]{16}-01").doesNotContain("00000000000000000000000000000000");
            assertThat(MDCTraceContext.requestId()).matches("[A-Za-z0-9._-]{1,64}")
                    .isNotEqualTo("bad value");
        }
        assertThat(MDC.get("requestId")).isNull();
    }
}
