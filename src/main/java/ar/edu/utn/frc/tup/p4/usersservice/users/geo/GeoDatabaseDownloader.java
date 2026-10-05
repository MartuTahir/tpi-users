package ar.edu.utn.frc.tup.p4.usersservice.users.geo;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.time.YearMonth;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.GZIPInputStream;

/**
 * Downloads one monthly DB-IP Lite city database, a {@code .mmdb.gz} file, and
 * puts it in place. The download is streamed and unzipped into a temporary
 * file next to the target and only moved over it once it has been validated,
 * so a failed or truncated download never replaces a good database.
 */
// Javadoc on download() and the nested types exceeds PMD's CommentSize cap.
@SuppressWarnings("PMD.CommentSize")
public class GeoDatabaseDownloader {

    /**
     * How long the server has to start answering. {@code HttpRequest.timeout}
     * only bounds the wait for the response headers, NOT the reading of the
     * body, so the transfer has a deadline of its own (see {@code transferLimit}).
     */
    private static final Duration HEADERS_TIMEOUT = Duration.ofMinutes(2);

    /** Cuts a transfer that stalls: closing the stream wakes up the blocked read. */
    private static final ScheduledExecutorService WATCHDOG = Executors.newSingleThreadScheduledExecutor(task -> {
        Thread thread = new Thread(task, "geo-download-watchdog");
        thread.setDaemon(true);
        return thread;
    });

    /** HTTP status that means "that month is not there". */
    private static final int NOT_FOUND = 404;

    /** HTTP status of a successful download. */
    private static final int OK = 200;

    /** Size of the copy buffer. */
    private static final int BUFFER_SIZE = 64 * 1024;

    /** Performs the HTTP calls. */
    private final HttpClient http;

    /** Where the files are published, without the trailing slash. */
    private final String baseUrl;

    /** Most bytes accepted once unzipped: a guard against filling the disk. */
    private final long maxBytes;

    /** Rejects a file that is not a database. */
    private final Validator validator;

    /** The most the body of one download may take, start to finish. */
    private final Duration transferLimit;

    /**
     * @param httpClient used for the download
     * @param publishUrl where the monthly files are published
     * @param maxUnzippedBytes the most this will write to disk
     * @param fileValidator accepts or rejects the downloaded file
     * @param maxTransferTime how long reading the body may take before it is cut
     */
    // The collaborators and limits of one download; a parameter object would only rename them.
    @SuppressWarnings("PMD.ExcessiveParameterList")
    public GeoDatabaseDownloader(HttpClient httpClient, String publishUrl, long maxUnzippedBytes,
                                 Validator fileValidator, Duration maxTransferTime) {
        this.http = httpClient;
        this.baseUrl = publishUrl.endsWith("/") ? publishUrl.substring(0, publishUrl.length() - 1) : publishUrl;
        this.maxBytes = maxUnzippedBytes;
        this.validator = fileValidator;
        this.transferLimit = maxTransferTime;
    }

    /**
     * Downloads the database of a month to {@code target}, replacing it.
     *
     * @param month the month to fetch
     * @param target where the unzipped database ends up
     * @throws NotPublishedException when that month is not published
     * @throws IOException on any other failure; {@code target} is left untouched
     * @throws InterruptedException when the thread is interrupted mid-download
     */
    public void download(YearMonth month, Path target) throws IOException, InterruptedException {
        Path folder = target.toAbsolutePath().getParent();
        Files.createDirectories(folder);
        URI uri = URI.create(baseUrl + "/dbip-city-lite-" + month + ".mmdb.gz");
        HttpRequest request = HttpRequest.newBuilder(uri).timeout(HEADERS_TIMEOUT).GET().build();

        Path partial = Files.createTempFile(folder, "dbip-", ".part");
        try {
            HttpResponse<InputStream> response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
            try (InputStream body = response.body()) {
                if (response.statusCode() == NOT_FOUND) {
                    throw new NotPublishedException("not published: " + month);
                }
                if (response.statusCode() != OK) {
                    throw new IOException("unexpected HTTP status " + response.statusCode());
                }
                unzipWithinTheLimit(body, partial);
            }
            validator.validate(partial);
            Files.move(partial, target, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(partial);
        }
    }

    /**
     * Reads the body, but never for longer than the transfer limit: a server that
     * sends the headers and then stalls would otherwise block this thread, and
     * with it every later check, forever and without a log line.
     *
     * @param gzipped the response body
     * @param destination where the unzipped bytes are written
     * @throws IOException on a failed or too slow transfer
     */
    private void unzipWithinTheLimit(InputStream gzipped, Path destination) throws IOException {
        AtomicBoolean timedOut = new AtomicBoolean();
        ScheduledFuture<?> cut = WATCHDOG.schedule(() -> {
            timedOut.set(true);
            closeQuietly(gzipped);
        }, transferLimit.toMillis(), TimeUnit.MILLISECONDS);
        try {
            unzip(gzipped, destination);
        } catch (IOException failure) {
            if (timedOut.get()) {
                throw new IOException("download took longer than " + transferLimit, failure);
            }
            throw failure;
        } finally {
            cut.cancel(false);
        }
    }

    private static void closeQuietly(InputStream stream) {
        try {
            stream.close();
        } catch (IOException ignored) {
            // Already failing: this only exists to wake up a blocked read.
        }
    }

    private void unzip(InputStream gzipped, Path destination) throws IOException {
        long written = 0;
        byte[] buffer = new byte[BUFFER_SIZE];
        try (InputStream plain = new GZIPInputStream(gzipped);
             var out = Files.newOutputStream(destination)) {
            int read = plain.read(buffer);
            while (read >= 0) {
                written += read;
                if (written > maxBytes) {
                    throw new IOException("download is larger than the allowed " + maxBytes + " bytes");
                }
                out.write(buffer, 0, read);
                read = plain.read(buffer);
            }
        }
    }

    /** Checks that a downloaded file really is a usable database. */
    @FunctionalInterface
    public interface Validator {

        /**
         * @param file the downloaded, unzipped file
         * @throws IOException when it is not a valid database
         */
        void validate(Path file) throws IOException;
    }

    /** The month is not published (yet): the caller may try the previous one. */
    public static class NotPublishedException extends IOException {

        private static final long serialVersionUID = 1L;

        /** @param message what was not found */
        public NotPublishedException(String message) {
            super(message);
        }
    }
}
