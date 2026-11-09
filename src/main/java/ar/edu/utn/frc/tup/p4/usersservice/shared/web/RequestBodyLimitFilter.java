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
import java.util.Map;

/**
 * Enforces a maximum request body size across both fixed-length and chunked
 * requests, answering HTTP 413 {@code PAYLOAD_TOO_LARGE} in {@code problem+json}.
 * Creating or editing a terms-version draft has its own, larger limit: the
 * body carries the full text of every role in every locale at once.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
public class RequestBodyLimitFilter extends OncePerRequestFilter {

    /** Maximum allowed request body size in bytes. */
    private final long maxBodyBytes;

    /** Maximum body size in bytes to create or edit a terms-version draft. */
    private final long termsVersionMaxBodyBytes;

    /** Exact path of the terms-version collection. */
    private final String termsVersionsPath;

    /** Maximum body size in bytes of an evidence upload. */
    private final long evidenceMaxBodyBytes;

    /** Exact paths of the evidence uploads. */
    private final java.util.Set<String> evidencePaths;

    /** Writes the 413 problem body. */
    private final ProblemJsonWriter problemWriter;

    /**
     * @param configuredMaxBodyBytes maximum allowed request body size in bytes
     * @param configuredTermsVersionMaxBodyBytes maximum terms-version body size
     * @param privatePath prefix of the private API
     * @param writer writes the problem body of the rejection
     * @param configuredEvidenceMaxBodyBytes maximum body size of an evidence upload
     */
    @org.springframework.beans.factory.annotation.Autowired
    public RequestBodyLimitFilter(
            @Value("${app.http.max-body-bytes:262144}") long configuredMaxBodyBytes,
            @Value("${app.http.terms-version-max-body-bytes:1048576}") long configuredTermsVersionMaxBodyBytes,
            @Value("${app.api.private-path}") String privatePath,
            ProblemJsonWriter writer,
            @Value("${app.http.evidence-max-body-bytes:6291456}") long configuredEvidenceMaxBodyBytes) {
        this.maxBodyBytes = configuredMaxBodyBytes;
        this.termsVersionMaxBodyBytes = configuredTermsVersionMaxBodyBytes;
        this.termsVersionsPath = privatePath + "/admin/legal/terms-versions";
        this.evidenceMaxBodyBytes = configuredEvidenceMaxBodyBytes;
        this.evidencePaths = java.util.Set.of(privatePath + "/me/data-requests/evidence",
                privatePath + "/staff/privacy/data-requests/evidence");
        this.problemWriter = writer;
    }

    /**
     * Same as the full constructor, with the default limit for evidence uploads.
     *
     * @param configuredMaxBodyBytes maximum allowed request body size in bytes
     * @param configuredTermsVersionMaxBodyBytes maximum terms-version body size
     * @param privatePath prefix of the private API
     * @param writer writes the problem body of the rejection
     */
    public RequestBodyLimitFilter(long configuredMaxBodyBytes, long configuredTermsVersionMaxBodyBytes,
                                  String privatePath, ProblemJsonWriter writer) {
        this(configuredMaxBodyBytes, configuredTermsVersionMaxBodyBytes, privatePath, writer,
                configuredMaxBodyBytes);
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
        long limit = limitFor(req);
        if (req.getContentLengthLong() > limit) {
            writeBodyTooLarge(req, res, limit);
            return;
        }
        HttpServletRequest boundedRequest = new BoundedBodyRequestWrapper(req, limit);
        try {
            chain.doFilter(boundedRequest, res);
        } catch (IOException | ServletException | RuntimeException ex) {
            if (isBodyLimitExceeded(ex)) {
                if (!res.isCommitted()) {
                    res.resetBuffer();
                    writeBodyTooLarge(req, res, limit);
                }
                return;
            }
            throw ex;
        }
    }

    /**
     * Only an exact match gets the larger limit: anything unexpected keeps
     * the default.
     *
     * @param req the incoming HTTP request
     * @return the body limit of this request, in bytes
     */
    private long limitFor(HttpServletRequest req) {
        String path = req.getRequestURI();
        boolean createsDraft = "POST".equals(req.getMethod()) && termsVersionsPath.equals(path);
        boolean editsDraft = "PATCH".equals(req.getMethod()) && isSingleTermsVersion(path);
        if ("POST".equals(req.getMethod()) && evidencePaths.contains(path)) {
            return evidenceMaxBodyBytes;
        }
        return createsDraft || editsDraft ? termsVersionMaxBodyBytes : maxBodyBytes;
    }

    private boolean isSingleTermsVersion(String path) {
        String prefix = termsVersionsPath + "/";
        return path.startsWith(prefix) && path.length() > prefix.length()
                && path.indexOf('/', prefix.length()) < 0;
    }

    /**
     * Finds the byte-cap signal in an exception chain, if any.
     *
     * @param throwable the exception to inspect
     * @return the signal, or null when the chain does not contain one
     */
    static BodyLimitExceededException bodyLimitCause(Throwable throwable) {
        for (Throwable current = throwable; current != null; current = current.getCause()) {
            if (current instanceof BodyLimitExceededException exceeded) {
                return exceeded;
            }
        }
        return null;
    }

    private static boolean isBodyLimitExceeded(Throwable throwable) {
        for (Throwable current = throwable; current != null; current = current.getCause()) {
            if (current instanceof BodyLimitExceededException) {
                return true;
            }
        }
        return false;
    }

    private void writeBodyTooLarge(HttpServletRequest req, HttpServletResponse res, long limit)
            throws IOException {
        problemWriter.write(req, res, UsersErrorCode.PAYLOAD_TOO_LARGE, "Invalid request",
                "The request body exceeds the maximum allowed size.", Map.of("max", limit));
    }

    /** Internal signal thrown as soon as a stream read would pass the byte cap. */
    static final class BodyLimitExceededException extends IOException {
        private static final long serialVersionUID = 1L;

        /** The cap that was exceeded, reported back in {@code params.max}. */
        private final long maxBytes;

        private BodyLimitExceededException(long cap) {
            super("Request body exceeds the maximum allowed size.");
            this.maxBytes = cap;
        }

        long cap() {
            return maxBytes;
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
                throw new BodyLimitExceededException(maxBytes);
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
                throw new BodyLimitExceededException(maxBytes);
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
