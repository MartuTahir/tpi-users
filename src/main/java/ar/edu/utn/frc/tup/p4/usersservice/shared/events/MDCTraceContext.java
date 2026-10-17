package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

import org.slf4j.MDC;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Reads validated request correlation values captured by the request filter. */
public final class MDCTraceContext {

    /** Required number of components in a W3C traceparent header. */
    private static final int TRACEPARENT_COMPONENT_COUNT = 4;
    /** Index of the trace flags component in a W3C traceparent header. */
    private static final int TRACEPARENT_FLAGS_INDEX = 3;
    /** Number of hexadecimal characters in one span identifier. */
    private static final int SPAN_ID_LENGTH = 16;
    /** MDC key containing a validated W3C traceparent. */
    private static final String TRACEPARENT_KEY = "traceparent";
    /** MDC key containing the request correlation identifier. */
    private static final String REQUEST_ID_KEY = "requestId";
    /** Pattern matching a two-character lowercase hexadecimal value. */
    private static final String TWO_HEX_DIGITS = "[0-9a-f]{2}";

    private MDCTraceContext() {
    }

    /** @return the W3C traceparent header for the current request, if present */
    public static String traceparent() {
        String value = MDC.get(TRACEPARENT_KEY);
        if (value == null) {
            return null;
        }
        String[] parts = value.split("-", -1);
        return parts.length == TRACEPARENT_COMPONENT_COUNT
                && parts[0].matches(TWO_HEX_DIGITS) && !"ff".equals(parts[0])
                && parts[1].matches("[0-9a-f]{32}") && !parts[1].matches("0{32}")
                && parts[2].matches("[0-9a-f]{16}") && !parts[2].matches("0{16}")
                && parts[TRACEPARENT_FLAGS_INDEX].matches(TWO_HEX_DIGITS) ? value : null;
    }

    /** @return the request identifier for the current request, if present */
    public static String requestId() {
        String value = MDC.get(REQUEST_ID_KEY);
        return value != null && value.matches("[A-Za-z0-9._-]{1,64}") ? value : null;
    }

    /** Opens a validated correlation scope and generates fresh ids when absent.
     * @param traceparent trace header from a trusted request or Kafka record
     * @param requestId request header from a trusted request or Kafka record
     * @return a scope that restores every prior MDC value when closed
     */
    public static Scope open(String traceparent, String requestId) {
        Map<String, String> previous = capture();
        String effectiveTraceparent = validTraceparent(traceparent) ? traceparent : newTraceparent();
        String effectiveRequestId = validRequestId(requestId) ? requestId : UUID.randomUUID().toString();
        String[] parts = effectiveTraceparent.split("-", -1);
        MDC.put(TRACEPARENT_KEY, effectiveTraceparent);
        MDC.put("traceId", parts[1]);
        MDC.put("spanId", parts[2]);
        MDC.put(REQUEST_ID_KEY, effectiveRequestId);
        return () -> restore(previous);
    }

    private static Map<String, String> capture() {
        Map<String, String> values = new HashMap<>();
        for (String key : new String[]{TRACEPARENT_KEY, "traceId", "spanId", REQUEST_ID_KEY}) {
            String value = MDC.get(key);
            if (value != null) {
                values.put(key, value);
            }
        }
        return values;
    }

    private static void restore(Map<String, String> values) {
        for (String key : new String[]{TRACEPARENT_KEY, "traceId", "spanId", REQUEST_ID_KEY}) {
            String value = values.get(key);
            if (value == null) {
                MDC.remove(key);
            } else {
                MDC.put(key, value);
            }
        }
    }

    private static boolean validRequestId(String value) {
        return value != null && value.matches("[A-Za-z0-9._-]{1,64}");
    }

    private static boolean validTraceparent(String value) {
        if (value == null) {
            return false;
        }
        String[] parts = value.split("-", -1);
        return parts.length == TRACEPARENT_COMPONENT_COUNT
                && parts[0].matches(TWO_HEX_DIGITS) && !"ff".equals(parts[0])
                && parts[1].matches("[0-9a-f]{32}") && !parts[1].matches("0{32}")
                && parts[2].matches("[0-9a-f]{16}") && !parts[2].matches("0{16}")
                && parts[TRACEPARENT_FLAGS_INDEX].matches(TWO_HEX_DIGITS);
    }

    private static String newTraceparent() {
        String traceId = UUID.randomUUID().toString().replace("-", "");
        String spanId = UUID.randomUUID().toString().replace("-", "").substring(0, SPAN_ID_LENGTH);
        return "00-" + traceId + "-" + spanId + "-01";
    }

    /** Restores the prior MDC values when a trace scope closes. */
    @FunctionalInterface
    public interface Scope extends AutoCloseable {
        @Override
        void close();
    }
}
