package ar.edu.utn.frc.tup.p4.usersservice.users.geo;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.YearMonth;
import java.util.stream.Stream;
import java.util.zip.GZIPOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** HU #4068 - the download itself, against a throwaway local HTTP server. */
class GeoDatabaseDownloaderTest {

    private static final String FILE = "/dbip-city-lite-2026-10.mmdb.gz";

    @TempDir Path dir;

    HttpServer server;
    Path target;
    byte[] gzipped;

    @BeforeEach
    void startServer() throws IOException {
        target = dir.resolve("geo").resolve("dbip-city-lite.mmdb");
        gzipped = gzip("the database contents");
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext(FILE, exchange -> {
            exchange.sendResponseHeaders(200, gzipped.length);
            exchange.getResponseBody().write(gzipped);
            exchange.close();
        });
        // Sends the start of a valid download and then goes silent: the headers arrive
        // (so HttpRequest.timeout is satisfied) but the body never finishes.
        server.createContext("/stall/dbip-city-lite-2026-10.mmdb.gz", exchange -> {
            exchange.sendResponseHeaders(200, 0);
            exchange.getResponseBody().write(gzipped, 0, Math.min(12, gzipped.length));
            exchange.getResponseBody().flush();
            try {
                Thread.sleep(6_000);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            exchange.close();
        });
        server.createContext("/error", exchange -> {
            exchange.sendResponseHeaders(500, -1);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    private static byte[] gzip(String text) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (GZIPOutputStream out = new GZIPOutputStream(bytes)) {
            out.write(text.getBytes(StandardCharsets.UTF_8));
        }
        return bytes.toByteArray();
    }

    private GeoDatabaseDownloader downloader(String path, long maxBytes, GeoDatabaseDownloader.Validator validator) {
        String url = "http://" + server.getAddress().getHostString() + ":" + server.getAddress().getPort() + path;
        return new GeoDatabaseDownloader(HttpClient.newHttpClient(), url, maxBytes, validator,
                Duration.ofSeconds(30));
    }

    private long leftoversIn(Path folder) throws IOException {
        try (Stream<Path> files = Files.list(folder)) {
            return files.filter(file -> file.getFileName().toString().endsWith(".part")).count();
        }
    }

    @Test
    void the_month_is_downloaded_unzipped_and_put_in_place_creating_the_folder() throws Exception {
        downloader("", 1_000_000, file -> { }).download(YearMonth.of(2026, 10), target);

        assertThat(Files.readString(target)).isEqualTo("the database contents");
        assertThat(leftoversIn(target.getParent())).isZero();
    }

    @Test
    void an_existing_database_is_replaced() throws Exception {
        Files.createDirectories(target.getParent());
        Files.writeString(target, "old");

        downloader("", 1_000_000, file -> { }).download(YearMonth.of(2026, 10), target);

        assertThat(Files.readString(target)).isEqualTo("the database contents");
    }

    @Test
    void a_month_that_is_not_published_is_reported_as_such() {
        assertThatThrownBy(() -> downloader("", 1_000_000, file -> { }).download(YearMonth.of(2030, 1), target))
                .isInstanceOf(GeoDatabaseDownloader.NotPublishedException.class);

        assertThat(target).doesNotExist();
    }

    @Test
    void a_server_error_fails_and_leaves_the_existing_database_untouched() throws Exception {
        Files.createDirectories(target.getParent());
        Files.writeString(target, "old");

        assertThatThrownBy(() -> downloader("/error", 1_000_000, file -> { }).download(YearMonth.of(2026, 10), target))
                .isInstanceOf(IOException.class);

        assertThat(Files.readString(target)).isEqualTo("old");
        assertThat(leftoversIn(target.getParent())).isZero();
    }

    @Test
    void a_file_that_fails_validation_never_replaces_the_good_one() throws Exception {
        Files.createDirectories(target.getParent());
        Files.writeString(target, "old");

        assertThatThrownBy(() -> downloader("", 1_000_000, file -> {
            throw new IOException("not a database");
        }).download(YearMonth.of(2026, 10), target)).isInstanceOf(IOException.class);

        assertThat(Files.readString(target)).isEqualTo("old");
        assertThat(leftoversIn(target.getParent())).isZero();
    }

    @Test
    void a_download_larger_than_the_limit_is_aborted() throws Exception {
        Files.createDirectories(target.getParent());
        Files.writeString(target, "old");

        assertThatThrownBy(() -> downloader("", 5, file -> { }).download(YearMonth.of(2026, 10), target))
                .isInstanceOf(IOException.class).hasMessageContaining("larger");

        assertThat(Files.readString(target)).isEqualTo("old");
        assertThat(leftoversIn(target.getParent())).isZero();
    }

    @Test
    void a_server_that_sends_the_headers_and_then_stalls_is_cut_instead_of_blocking_forever() throws Exception {
        Files.createDirectories(target.getParent());
        Files.writeString(target, "old");
        String url = "http://" + server.getAddress().getHostString() + ":" + server.getAddress().getPort() + "/stall";
        GeoDatabaseDownloader impatient = new GeoDatabaseDownloader(HttpClient.newHttpClient(), url, 1_000_000,
                file -> { }, Duration.ofSeconds(1));

        long start = System.currentTimeMillis();
        assertThatThrownBy(() -> impatient.download(YearMonth.of(2026, 10), target))
                .isInstanceOf(IOException.class);

        assertThat(System.currentTimeMillis() - start).as("cut after the 1 s limit, well before the server's 6 s sleep")
                .isLessThan(5_000);
        assertThat(Files.readString(target)).isEqualTo("old");
        assertThat(leftoversIn(target.getParent())).isZero();
    }
}
