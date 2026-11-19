package ar.edu.utn.frc.tup.p4.usersservice.shared.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.regex.Pattern;

/**
 * Puts the incoming request id and trace id into the MDC and writes one log
 * line per request served.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
@SuppressWarnings({"PMD.AtLeastOneConstructor", "PMD.CommentSize"})
public class RequestLogFilter extends OncePerRequestFilter {

    // Without this filter, following a request end to end is impossible: the
    // gateway writes its line carrying the `requestId` and the service writes
    // none, so there are no two ends to join.
    //
    // It is the same piece EVERY service behind the gateway needs: correlation
    // only exists if every service writes it the same way. It is a contract for
    // all topics, not a decision of this one.
    //
    // It runs first (@Order HIGHEST_PRECEDENCE) so that the lines from the
    // security chain also carry the id.

    /** Logger for the single request line. */
    private static final Logger LOG = LoggerFactory.getLogger(RequestLogFilter.class);

    /** MDC key that carries the request id. */
    private static final String MDC_REQUEST_ID = "requestId";

    /** MDC key that carries the trace id. */
    private static final String MDC_TRACE_ID = "traceId";

    /** MDC key that carries the validated W3C traceparent header. */
    private static final String MDC_TRACEPARENT = "traceparent";

    /** MDC key that carries the organization of the request, printed by the log pattern. */
    private static final String MDC_ORGANIZATION_ID = "organizationId";

    /** Organization claim forwarded by the gateway. */
    private static final String ORGANIZATION_HEADER = "X-Organization-Id";

    /** Query parameter a service asserts its organization with (P9). */
    private static final String ORGANIZATION_PARAM = "organization_id";


    /** Only a UUID is logged as the organization: anything else is left out. */
    private static final Pattern UUID_TEXT =
            Pattern.compile("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}");

    /**
     * The header is chosen by the caller and ends up in a log file: a value
     * with line breaks manufactures fake log lines. Only something that can be
     * an identifier gets through. The gateway already validates it; the check
     * is repeated because this filter cannot assume the gateway is always on
     * the other side.
     */
    private static final Pattern VALID_ID = Pattern.compile("[A-Za-z0-9._-]{1,64}");

    /** Nanoseconds in a millisecond, for the latency in the log line. */
    private static final long NANOS_PER_MILLISECOND = 1_000_000L;

    /** Minimum dash-separated parts of a W3C traceparent header. */
    private static final int TRACEPARENT_MIN_PARTS = 3;
    /** Required component count for a complete W3C traceparent header. */
    private static final int TRACEPARENT_COMPONENT_COUNT = 4;
    /** Index of the trace flags component in a W3C traceparent header. */
    private static final int TRACEPARENT_FLAGS_INDEX = 3;

    /**
     * Copies the ids into the MDC, serves the request and logs one line with
     * the status and the latency in milliseconds.
     *
     * @param req the incoming request
     * @param res the response being written
     * @param chain the rest of the servlet filter chain
     */
    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res,
                                    FilterChain chain) throws ServletException, IOException {
        long start = System.nanoTime();
        putInMdc(MDC_REQUEST_ID, req.getHeader("X-Request-Id"));
        String traceparent = traceparentFrom(req.getHeader("traceparent"));
        putInMdc(MDC_TRACEPARENT, traceparent);
        putInMdc(MDC_TRACE_ID, traceIdFrom(traceparent));
        putOrganizationInMdc(req);
        try {
            chain.doFilter(req, res);
        } finally {
            // Never log the body or the Authorization header: a token in a log
            // file is a stolen token, it just takes someone reading logs.
            LOG.info("{} {} -> {} ({} ms) client_id={} aud={} org_id={} scopes={} result={} on_behalf_of={}",
                    req.getMethod(), req.getRequestURI(), res.getStatus(),
                    (System.nanoTime() - start) / NANOS_PER_MILLISECOND,
                    mdc("serviceTokenClientId"), mdc("serviceTokenAudience"),
                    first(mdc("serviceTokenOrganizationId"), mdc(MDC_ORGANIZATION_ID)),
                    mdc("serviceTokenScopes"), mdc("serviceTokenResult"), mdc("serviceTokenOnBehalfOf"));
            MDC.remove(MDC_REQUEST_ID);
            MDC.remove(MDC_TRACE_ID);
            MDC.remove(MDC_TRACEPARENT);
            MDC.remove(MDC_ORGANIZATION_ID);
            MDC.remove("serviceTokenClientId");
            MDC.remove("serviceTokenAudience");
            MDC.remove("serviceTokenOrganizationId");
            MDC.remove("serviceTokenScopes");
            MDC.remove("serviceTokenResult");
            MDC.remove("serviceTokenOnBehalfOf");
        }
    }

    /**
     * Logs the organization the gateway header names or, for a service call, the one it asserts.
     * It is only a log field: GatewayIdentityFilter still decides which organization is trusted.
     *
     * @param req the incoming request
     */
    private void putOrganizationInMdc(HttpServletRequest req) {
        String header = req.getHeader(ORGANIZATION_HEADER);
        String organization = header != null ? header.trim() : req.getParameter(ORGANIZATION_PARAM);
        if (organization != null && UUID_TEXT.matcher(organization.trim()).matches()) {
            MDC.put(MDC_ORGANIZATION_ID, organization.trim());
        }
    }

    private static String mdc(String key) {
        String value = MDC.get(key);
        return value == null ? "" : value;
    }

    private static String first(String preferred, String fallback) {
        return preferred.isEmpty() ? fallback : preferred;
    }

    private void putInMdc(String key, String value) {
        if (value != null && VALID_ID.matcher(value).matches()) {
            MDC.put(key, value);
        }
    }

    /**
     * Extracts the trace id from a W3C {@code traceparent} header.
     *
     * @param traceparent the raw header value, possibly {@code null}
     * @return the 32-hex trace id, or {@code null} when absent or malformed
     */
    private String traceIdFrom(String traceparent) {
        if (traceparent == null) {
            return null;
        }
        String[] parts = traceparent.split("-");
        return parts.length >= TRACEPARENT_MIN_PARTS && parts[1].matches("[0-9a-f]{32}")
                ? parts[1] : null;
    }

    private String traceparentFrom(String value) {
        if (value == null) {
            return null;
        }
        String[] parts = value.toLowerCase(java.util.Locale.ROOT).split("-", -1);
        if (parts.length != TRACEPARENT_COMPONENT_COUNT || !parts[0].matches("[0-9a-f]{2}") || "ff".equals(parts[0])
                || !parts[1].matches("[0-9a-f]{32}") || parts[1].matches("0{32}")
                || !parts[2].matches("[0-9a-f]{16}") || parts[2].matches("0{16}")
                || !parts[TRACEPARENT_FLAGS_INDEX].matches("[0-9a-f]{2}")) {
            return null;
        }
        return String.join("-", parts);
    }
}
