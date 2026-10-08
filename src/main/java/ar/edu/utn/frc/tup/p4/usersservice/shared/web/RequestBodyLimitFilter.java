package ar.edu.utn.frc.tup.p4.usersservice.shared.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.lang.NonNull;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

/**
 * Enforces a maximum request body size across both fixed-length and chunked
 * requests, answering HTTP 400 {@code validation} in {@code problem+json}.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
public class RequestBodyLimitFilter extends OncePerRequestFilter {

    /** Pattern matching safe correlation identifiers echoed in problem bodies. */
    private static final Pattern VALID_REQUEST_ID = Pattern.compile("[A-Za-z0-9._-]{1,64}");

    /** Maximum allowed request body size in bytes. */
    private final long maxBodyBytes;

    /**
     * @param configuredMaxBodyBytes maximum allowed request body size in bytes
     */
    public RequestBodyLimitFilter(
            @Value("${app.http.max-body-bytes:262144}") long configuredMaxBodyBytes) {
        this.maxBodyBytes = configuredMaxBodyBytes;
    }

    /**
     * Rejects oversized bodies and wraps chunked streams with a byte cap.
     * @param req the incoming HTTP request
     * @param res the HTTP response
     * @param chain the remaining filter chain
     */
    @Override
    protected void doFilterInternal(@NonNull HttpServletRequest req,
                                    @NonNull HttpServletResponse res,
                                    @NonNull FilterChain chain) throws ServletException, IOException {
        if (req.getContentLengthLong() > maxBodyBytes) {
            writeBodyTooLarge(req, res);
            return;
        }
        HttpServletRequest boundedRequest = new BoundedBodyRequestWrapper(req, maxBodyBytes);
        try {
            chain.doFilter(boundedRequest, res);
        } catch (IOException | ServletException | RuntimeException ex) {
            if (isBodyLimitExceeded(ex)) {
                if (!res.isCommitted()) {
                    res.resetBuffer();
                    writeBodyTooLarge(req, res);
                }
                return;
            }
            throw ex;
        }
    }

    private static boolean isBodyLimitExceeded(Throwable throwable) {
        for (Throwable current = throwable; current != null; current = current.getCause()) {
            if (current instanceof BodyLimitExceededException) {
                return true;
            }
        }
        return false;
    }

    private static void writeBodyTooLarge(HttpServletRequest req, HttpServletResponse res)
            throws IOException {
        res.setStatus(HttpServletResponse.SC_BAD_REQUEST);
        res.setContentType("application/problem+json");
        res.setCharacterEncoding(StandardCharsets.UTF_8.name());
        String requestId = req.getHeader("X-Request-Id");
        String requestIdField = requestId != null && VALID_REQUEST_ID.matcher(requestId).matches()
                ? ",\"request_id\":\"" + requestId + "\""
                : "";
        res.getWriter().write(
                "{\"type\":\"" + ErrorTypes.VALIDATION + "\","
                + "\"title\":\"Invalid request\","
                + "\"status\":400,"
                + "\"detail\":\"The request body exceeds the maximum allowed size.\","
                + "\"instance\":\"" + req.getRequestURI() + "\""
                + requestIdField + "}");
    }

    /** Internal signal thrown as soon as a stream read would pass the byte cap. */
    private static final class BodyLimitExceededException extends IOException {
        private static final long serialVersionUID = 1L;

        private BodyLimitExceededException() {
            super("Request body exceeds the maximum allowed size.");
        }
    }

    /** Wraps the servlet input stream and reader with a byte-counting cap. */
    private static final class BoundedBodyRequestWrapper extends HttpServletRequestWrapper {

        /** Maximum allowed bytes for this request. */
        private final long maxBytes;

        /** Cached bounded stream instance. */
        private ServletInputStream boundedStream;

        /** Cached reader backed by the bounded stream. */
        private BufferedReader boundedReader;

        private BoundedBodyRequestWrapper(HttpServletRequest request, long configuredMaxBytes) {
            super(request);
            this.maxBytes = configuredMaxBytes;
        }

        @Override
        public ServletInputStream getInputStream() throws IOException {
            if (boundedStream == null) {
                boundedStream = new BoundedServletInputStream(super.getInputStream(), maxBytes);
            }
            return boundedStream;
        }

        @Override
        public BufferedReader getReader() throws IOException {
            if (boundedReader == null) {
                boundedReader = new BufferedReader(
                        new InputStreamReader(getInputStream(), StandardCharsets.UTF_8));
            }
            return boundedReader;
        }
    }

    /** Counts bytes read and fails before returning any byte past {@code maxBytes}. */
    private static final class BoundedServletInputStream extends ServletInputStream {

        /** Underlying servlet stream. */
        private final ServletInputStream delegate;

        /** Maximum bytes allowed to be read. */
        private final long maxBytes;

        /** Total bytes read so far. */
        private long bytesRead;

        private BoundedServletInputStream(ServletInputStream delegateStream, long streamMaxBytes) {
            super();
            this.delegate = delegateStream;
            this.maxBytes = streamMaxBytes;
        }

        @Override
        public int read() throws IOException {
            int value = delegate.read();
            if (value == -1) {
                return -1;
            }
            if (bytesRead >= maxBytes) {
                throw new BodyLimitExceededException();
            }
            bytesRead++;
            return value;
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            if (length == 0) {
                return 0;
            }
            if (bytesRead >= maxBytes) {
                int probe = delegate.read();
                if (probe == -1) {
                    return -1;
                }
                throw new BodyLimitExceededException();
            }
            int allowed = (int) Math.min(length, maxBytes - bytesRead);
            int count = delegate.read(buffer, offset, allowed);
            if (count > 0) {
                bytesRead += count;
            }
            return count;
        }

        @Override
        public boolean isFinished() {
            return delegate.isFinished();
        }

        @Override
        public boolean isReady() {
            return delegate.isReady();
        }

        @Override
        public void setReadListener(ReadListener readListener) {
            delegate.setReadListener(readListener);
        }

        @Override
        public void close() throws IOException {
            delegate.close();
        }
    }
}
