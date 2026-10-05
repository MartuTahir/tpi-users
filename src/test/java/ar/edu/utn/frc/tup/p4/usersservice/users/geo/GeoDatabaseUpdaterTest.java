package ar.edu.utn.frc.tup.p4.usersservice.users.geo;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/** HU #4068 - when the service downloads the database by itself, and what it does when that fails. */
class GeoDatabaseUpdaterTest {

    private static final Instant NOW = Instant.parse("2026-10-15T12:00:00Z");
    private static final GeoLocation PLACE = new GeoLocation("AR", "Córdoba");

    @TempDir Path dir;

    Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    GeoDatabaseDownloader downloader = mock(GeoDatabaseDownloader.class);
    SwitchableGeoLocator locator = new SwitchableGeoLocator(ip -> GeoLocation.UNKNOWN);
    Path target;
    Path candidate;
    GeoDatabaseUpdater updater;

    @BeforeEach
    void setUp() {
        target = dir.resolve("dbip-city-lite.mmdb");
        candidate = dir.resolve("dbip-city-lite.mmdb.new");
        updater = new GeoDatabaseUpdater(locator, target, Duration.ofDays(30), Duration.ofHours(24),
                downloader, clock, file -> ip -> PLACE);
    }

    /** Makes the fake download leave a file behind, as the real one does. */
    private void downloadWritesTheFile() throws Exception {
        doAnswer(call -> Files.writeString(call.<Path>getArgument(1), "db")).when(downloader)
                .download(any(YearMonth.class), any(Path.class));
    }

    private void fileLastModified(Instant when) throws IOException {
        Files.writeString(target, "old db");
        Files.setLastModifiedTime(target, FileTime.from(when));
    }

    @Test
    void a_missing_database_is_downloaded_and_lookups_switch_to_it() throws Exception {
        downloadWritesTheFile();

        assertThat(updater.refreshIfNeeded()).isTrue();

        verify(downloader).download(YearMonth.of(2026, 10), candidate);
        assertThat(locator.locate("8.8.8.8")).isEqualTo(PLACE);
    }

    @Test
    void while_the_new_month_is_not_published_the_previous_one_is_used() throws Exception {
        doThrow(new GeoDatabaseDownloader.NotPublishedException("not yet"))
                .when(downloader).download(eq(YearMonth.of(2026, 10)), any(Path.class));
        doAnswer(call -> Files.writeString(call.<Path>getArgument(1), "db"))
                .when(downloader).download(eq(YearMonth.of(2026, 9)), any(Path.class));

        assertThat(updater.refreshIfNeeded()).isTrue();

        verify(downloader).download(YearMonth.of(2026, 9), candidate);
        assertThat(locator.locate("8.8.8.8")).isEqualTo(PLACE);
    }

    @Test
    void when_nothing_is_published_lookups_keep_working_with_no_location() throws Exception {
        doThrow(new GeoDatabaseDownloader.NotPublishedException("not yet"))
                .when(downloader).download(any(YearMonth.class), any(Path.class));

        assertThat(updater.refreshIfNeeded()).isFalse();

        assertThat(locator.locate("8.8.8.8")).isEqualTo(GeoLocation.UNKNOWN);
    }

    @Test
    void a_recent_database_is_left_alone() throws Exception {
        fileLastModified(NOW.minus(Duration.ofDays(5)));

        assertThat(updater.refreshIfNeeded()).isFalse();

        verify(downloader, never()).download(any(YearMonth.class), any(Path.class));
    }

    @Test
    void a_database_older_than_the_refresh_age_is_renewed() throws Exception {
        fileLastModified(NOW.minus(Duration.ofDays(31)));
        downloadWritesTheFile();

        assertThat(updater.refreshIfNeeded()).isTrue();

        verify(downloader).download(YearMonth.of(2026, 10), candidate);
        assertThat(locator.locate("8.8.8.8")).isEqualTo(PLACE);
    }

    @Test
    void a_network_failure_never_throws_keeps_the_old_database_and_does_not_try_another_month() throws Exception {
        fileLastModified(NOW.minus(Duration.ofDays(40)));
        doThrow(new IOException("connection refused")).when(downloader).download(any(YearMonth.class), any(Path.class));

        assertThat(updater.refreshIfNeeded()).isFalse();

        verify(downloader).download(any(YearMonth.class), any(Path.class));
        assertThat(Files.readString(target)).isEqualTo("old db");
        assertThat(locator.locate("8.8.8.8")).isEqualTo(GeoLocation.UNKNOWN);
    }

    @Test
    void a_downloaded_file_that_cannot_be_opened_never_takes_over_lookups() throws Exception {
        downloadWritesTheFile();
        GeoDatabaseUpdater broken = new GeoDatabaseUpdater(locator, target, Duration.ofDays(30),
                Duration.ofHours(24), downloader, clock, file -> {
                    throw new IOException("not a database");
                });

        assertThat(broken.refreshIfNeeded()).isFalse();

        assertThat(locator.locate("8.8.8.8")).isEqualTo(GeoLocation.UNKNOWN);
    }

    @Test
    void a_file_with_the_maxmind_metadata_marker_is_accepted() throws Exception {
        byte[] marker = "«ÍïMaxMind.com".getBytes(java.nio.charset.StandardCharsets.ISO_8859_1);
        byte[] content = new byte[marker.length + 2000];
        System.arraycopy(marker, 0, content, 1000, marker.length);
        Path file = Files.write(dir.resolve("ok.mmdb"), content);

        GeoDatabaseUpdater.requireValidDatabase(file);
    }

    @Test
    void a_file_without_the_marker_is_rejected() throws Exception {
        Path file = Files.writeString(dir.resolve("html.mmdb"), "<html>Service unavailable</html>");

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> GeoDatabaseUpdater.requireValidDatabase(file))
                .isInstanceOf(IOException.class);
    }

    @Test
    void an_empty_file_is_rejected() throws Exception {
        Path file = Files.write(dir.resolve("empty.mmdb"), new byte[0]);

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> GeoDatabaseUpdater.requireValidDatabase(file))
                .isInstanceOf(IOException.class);
    }

    @Test
    void a_blank_path_means_not_configured_and_nothing_is_downloaded() throws Exception {
        GeoDatabaseUpdater blank = new GeoDatabaseUpdater(locator, Path.of(""), Duration.ofDays(30),
                Duration.ofHours(24), downloader, clock, file -> ip -> PLACE);

        assertThat(blank.refreshIfNeeded()).isFalse();

        verify(downloader, never()).download(any(YearMonth.class), any(Path.class));
    }

    /** A file that downloaded and passed the metadata check but cannot be opened. */
    private GeoDatabaseUpdater withAnUnopenableDownload() {
        return new GeoDatabaseUpdater(locator, target, Duration.ofDays(30), Duration.ofHours(24), downloader, clock,
                file -> {
                    throw new IOException("not a database");
                });
    }

    private void downloadWrites(String content) throws Exception {
        doAnswer(call -> Files.writeString(call.<Path>getArgument(1), content)).when(downloader)
                .download(any(YearMonth.class), any(Path.class));
    }

    private void assertNoLeftovers() {
        assertThat(candidate).doesNotExist();
        assertThat(dir.resolve("dbip-city-lite.mmdb.bak")).doesNotExist();
        assertThat(dir.resolve("dbip-city-lite.mmdb.probe")).doesNotExist();
    }

    @Test
    void a_new_file_that_cannot_be_opened_gives_the_working_one_back_with_its_original_date() throws Exception {
        Instant fortyDaysAgo = NOW.minus(Duration.ofDays(40));
        fileLastModified(fortyDaysAgo);
        downloadWrites("file with the marker but unreadable");

        assertThat(withAnUnopenableDownload().refreshIfNeeded()).isFalse();

        // Not just "the old locator keeps serving": the file on disk is the good one again,
        // and its date is still old, so a restart reads it and the next check retries soon.
        assertThat(Files.readString(target)).isEqualTo("old db");
        assertThat(Files.getLastModifiedTime(target).toInstant()).isEqualTo(fortyDaysAgo);
        assertNoLeftovers();
    }

    @Test
    void a_first_download_that_cannot_be_opened_leaves_no_file_behind() throws Exception {
        downloadWrites("unreadable");

        assertThat(withAnUnopenableDownload().refreshIfNeeded()).isFalse();

        assertThat(target).doesNotExist();
        assertNoLeftovers();
    }

    @Test
    void a_successful_renewal_replaces_the_old_file_and_leaves_nothing_behind() throws Exception {
        fileLastModified(NOW.minus(Duration.ofDays(40)));
        downloadWrites("new db");

        assertThat(updater.refreshIfNeeded()).isTrue();

        assertThat(Files.readString(target)).isEqualTo("new db");
        assertNoLeftovers();
    }

    @Test
    void a_failed_download_leaves_the_working_file_and_no_leftovers() throws Exception {
        fileLastModified(NOW.minus(Duration.ofDays(40)));
        doThrow(new IOException("reset by peer")).when(downloader).download(any(YearMonth.class), any(Path.class));

        assertThat(updater.refreshIfNeeded()).isFalse();

        assertThat(Files.readString(target)).isEqualTo("old db");
        assertNoLeftovers();
    }
}
