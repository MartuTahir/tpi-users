package ar.edu.utn.frc.tup.p4.usersservice.shared.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Writes an error body for the places the advice never reaches: the security
 * chain and servlet filters. Same shape as the advice, serialized by Jackson.
 */
// The Javadoc of write() lists one @param per body field, over the CommentSize cap.
@SuppressWarnings("PMD.CommentSize")
@Component
public final class ProblemJsonWriter {

    /** Pattern matching safe correlation identifiers echoed in problem bodies. */
    private static final Pattern VALID_REQUEST_ID = Pattern.compile("[A-Za-z0-9._-]{1,64}");

    /** Serializer shared with the rest of the application. */
    private final ObjectMapper objectMapper;

    /** Source of the {@code timestamp} property. */
    private final Clock clock;

    /**
     * @param mapper the application's JSON mapper
     * @param utcClock source of the current instant
     */
    public ProblemJsonWriter(ObjectMapper mapper, Clock utcClock) {
        this.objectMapper = mapper;
        this.clock = utcClock;
    }

    /**
     * Formats the current instant the way every error body carries it.
     *
     * @param source where "now" comes from
     * @return ISO-8601 in UTC with a zone, truncated to seconds
     */
    public static String timestamp(Clock source) {
        return Instant.now(source).truncatedTo(ChronoUnit.SECONDS).toString();
    }

    /**
     * Writes a problem body, with the status and {@code type} the code carries.
     *
     * @param request the request that failed
     * @param response where the body goes
     * @param code the stable identifier of the error
     * @param title short, developer-facing summary
     * @param detail developer-facing detail
     * @param params named variables of the message, {@code null} for none
     * @throws IOException when the response cannot be written
     */
    public void write(HttpServletRequest request, HttpServletResponse response, UsersErrorCode code,
                      String title, String detail, Map<String, Object> params) throws IOException {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", code.type().toString());
        body.put("title", title);
        body.put("status", code.defaultStatus().value());
        body.put("detail", detail);
        body.put("instance", request.getRequestURI());
        String requestId = request.getHeader("X-Request-Id");
        if (requestId != null && VALID_REQUEST_ID.matcher(requestId).matches()) {
            body.put("request_id", requestId);
        }
        body.put("code", code.name());
        body.put("params", params == null ? Map.of() : params);
        body.put("errors", List.of());
        body.put("timestamp", timestamp(clock));

        byte[] json = objectMapper.writeValueAsBytes(body);
        response.setStatus(code.defaultStatus().value());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentLength(json.length);
        response.getOutputStream().write(json);
    }
}
