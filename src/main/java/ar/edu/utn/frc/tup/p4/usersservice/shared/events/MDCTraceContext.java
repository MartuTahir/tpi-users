package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

import org.slf4j.MDC;

/** Reads validated request correlation values captured by the request filter. */
final class MDCTraceContext {

    /** Required number of components in a W3C traceparent header. */
    private static final int TRACEPARENT_COMPONENT_COUNT = 4;
    /** Index of the trace flags component in a W3C traceparent header. */
    private static final int TRACEPARENT_FLAGS_INDEX = 3;

    private MDCTraceContext() {
    }

    /** @return the W3C traceparent header for the current request, if present */
    static String traceparent() {
        String value = MDC.get("traceparent");
        if (value == null) {
            return null;
        }
        String[] parts = value.split("-", -1);
        return parts.length == TRACEPARENT_COMPONENT_COUNT
                && parts[0].matches("[0-9a-f]{2}") && !"ff".equals(parts[0])
                && parts[1].matches("[0-9a-f]{32}") && !parts[1].matches("0{32}")
                && parts[2].matches("[0-9a-f]{16}") && !parts[2].matches("0{16}")
                && parts[TRACEPARENT_FLAGS_INDEX].matches("[0-9a-f]{2}") ? value : null;
    }

    /** @return the request identifier for the current request, if present */
    static String requestId() {
        String value = MDC.get("requestId");
        return value != null && value.matches("[A-Za-z0-9._-]{1,64}") ? value : null;
    }
}
