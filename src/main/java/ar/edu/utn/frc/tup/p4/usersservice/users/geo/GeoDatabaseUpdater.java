package ar.edu.utn.frc.tup.p4.usersservice.users.geo;

import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.net.http.HttpClient;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.YearMonth;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Keeps the geolocation database present and fresh with nobody running a
 * script. Once the application is up it checks, and then once every
 * {@code check-every}: if the file is missing or older than
 * {@code refresh-after}, it downloads the current month (or the previous one,
 * while the new month is not published yet) and switches lookups over to it.
 *
 * <p>Everything runs on a thread of its own, so a ~100 MB download never
 * delays startup, a login or the other scheduled jobs. A failure only logs a
 * warning and is retried on the next check: until a database exists the
 * location in the access history is simply empty.
 */
// Class and method javadoc explain the update policy; that exceeds PMD's CommentSize cap.
@SuppressWarnings("PMD.CommentSize")
@Component
@ConditionalOnProperty(name = "app.geo.auto-download", havingValue = "true", matchIfMissing = true)
public class GeoDatabaseUpdater {

    /** Logger; never receives an IP. */
    private static final Logger LOG = LoggerFactory.getLogger(GeoDatabaseUpdater.class);

    /** Most the unzipped database may take on disk (the real one is ~130 MB). */
    private static final long MAX_UNZIPPED_BYTES = 1024L * 1024 * 1024;

    /** The metadata section starts with this and is within the last 128 KiB of the file. */
    private static final byte[] METADATA_MARKER = "«ÍïMaxMind.com"
            .getBytes(java.nio.charset.StandardCharsets.ISO_8859_1);

    /** How much of the end of the file is searched for the marker. */
    private static final int METADATA_WINDOW = 128 * 1024;

    /** The most reading one ~120 MB download may take before it is cut and retried later. */
    private static final Duration TRANSFER_LIMIT = Duration.ofMinutes(15);

    /** How long to wait for a connection to the download server. */
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(15);

    /** The lookups the rest of the service uses; swapped when a download lands. */
    private final SwitchableGeoLocator locator;

    /** Where the database lives. */
    private final Path target;

    /** A database older than this is renewed. */
    private final Duration refreshAfter;

    /** How often the check runs. */
    private final Duration checkEvery;

    /** Fetches a month's database. */
    private final GeoDatabaseDownloader downloader;

    /** Source of "now", replaceable in tests. */
    private final Clock clock;

    /** Turns the downloaded file into the locator that serves lookups. */
    private final Opener opener;

    /** The single thread the checks run on. */
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor(task -> {
        Thread thread = new Thread(task, "geo-database-update");
        thread.setDaemon(true);
        return thread;
    });

    /**
     * @param switchableLocator the locator to switch to a new database
     * @param databasePath where the database file lives
     * @param refreshAfterAge age after which the file is renewed
     * @param checkInterval how often to check
     * @param publishUrl where DB-IP publishes its monthly files
     */
    @Autowired
    public GeoDatabaseUpdater(SwitchableGeoLocator switchableLocator,
                              @Value("${app.geo.database-path}") String databasePath,
                              @Value("${app.geo.refresh-after:P30D}") Duration refreshAfterAge,
                              @Value("${app.geo.check-every:PT24H}") Duration checkInterval,
                              @Value("${app.geo.download-url:https://download.db-ip.com/free}") String publishUrl) {
        this(switchableLocator, Path.of(databasePath), refreshAfterAge, checkInterval,
                new GeoDatabaseDownloader(
                        HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT)
                                .followRedirects(HttpClient.Redirect.NORMAL).build(),
                        publishUrl, MAX_UNZIPPED_BYTES, GeoDatabaseUpdater::requireValidDatabase,
                        TRANSFER_LIMIT),
                Clock.systemUTC(), file -> new MmdbGeoLocator(file.toFile()));
    }

    /**
     * For tests: every collaborator is supplied.
     *
     * @param switchableLocator the locator to switch to a new database
     * @param databasePath where the database file lives
     * @param refreshAfterAge age after which the file is renewed
     * @param checkInterval how often to check
     * @param fileDownloader fetches a month's database
     * @param timeSource source of "now"
     * @param databaseOpener turns the downloaded file into a locator
     */
    // The collaborators of the public constructor, made replaceable; a parameter object would only rename them.
    @SuppressWarnings("PMD.ExcessiveParameterList")
    GeoDatabaseUpdater(SwitchableGeoLocator switchableLocator, Path databasePath, Duration refreshAfterAge,
                       Duration checkInterval, GeoDatabaseDownloader fileDownloader, Clock timeSource,
                       Opener databaseOpener) {
        this.locator = switchableLocator;
        this.target = databasePath;
        this.refreshAfter = refreshAfterAge;
        this.checkEvery = checkInterval;
        this.downloader = fileDownloader;
        this.clock = timeSource;
        this.opener = databaseOpener;
    }

    /** Starts checking once the application is fully up, so startup is never slowed. */
    @EventListener(ApplicationReadyEvent.class)
    public void start() {
        if (notConfigured()) {
            LOG.info("GEO_UPDATE_DISABLED app.geo.database-path is blank: nothing to keep up to date");
            return;
        }
        worker.scheduleWithFixedDelay(this::refreshIfNeeded, 0, checkEvery.toSeconds(), TimeUnit.SECONDS);
    }

    /** Stops the checking thread. */
    @PreDestroy
    public void stop() {
        worker.shutdownNow();
    }

    /**
     * One check: downloads and switches over when the file is missing or old.
     * Never throws.
     *
     * @return {@code true} when a new database was put in service
     */
    boolean refreshIfNeeded() {
        try {
            if (notConfigured() || !isStale()) {
                return false;
            }
            if (!canReplaceCurrentFile()) {
                LOG.warn("GEO_UPDATE_SKIPPED the current database is in use and cannot be replaced here;"
                        + " delete the file and restart to renew it");
                return false;
            }
            return renew();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return false;
        } catch (IOException | RuntimeException failure) {
            // A failed update keeps whatever database is already serving; the next check retries.
            LOG.warn("GEO_UPDATE_FAILED cause={}", failure.getClass().getSimpleName());
            return false;
        }
    }

    /**
     * A blank path means "not configured", the same as {@link GeoConfig} reads it.
     * Spring resolves a variable that is set but empty to {@code ""}, and
     * {@code Path.of("")} would otherwise download the file next to the
     * working directory, fail to move it, and repeat every check.
     *
     * @return {@code true} when there is no path to keep up to date
     */
    private boolean notConfigured() {
        return target.toString().isBlank();
    }

    private boolean isStale() throws IOException {
        if (!Files.isRegularFile(target)) {
            return true;
        }
        Instant modified = Files.getLastModifiedTime(target).toInstant();
        return Duration.between(modified, clock.instant()).compareTo(refreshAfter) >= 0;
    }

    /**
     * Downloads next to the database, never over it: the file in service is only
     * touched by {@link #promote}, which can put it back.
     *
     * @return {@code true} when a renewed database is now in service
     * @throws IOException when the files cannot be handled
     * @throws InterruptedException when interrupted mid-download
     */
    private boolean renew() throws IOException, InterruptedException {
        Path candidate = beside(".new");
        try {
            YearMonth month = YearMonth.now(clock);
            if (!download(month, candidate) && !download(month.minusMonths(1), candidate)) {
                LOG.warn("GEO_UPDATE_FAILED no database published for the current or previous month");
                return false;
            }
            locator.swap(promote(candidate));
            LOG.info("GEO_UPDATED database in service");
            return true;
        } finally {
            Files.deleteIfExists(candidate);
        }
    }

    /**
     * Puts the downloaded file in service, and proves it opens BEFORE the old one
     * is given up: the previous file is kept aside while the new one is moved in
     * and opened, and put back (with its original date, so the next check
     * retries soon) if the new one cannot be read. A file that only passed the
     * metadata check must never leave the service without a database.
     *
     * @param candidate the downloaded file, still beside the database
     * @return the locator over the new database
     * @throws IOException when the new file cannot be installed or opened
     */
    private GeoLocator promote(Path candidate) throws IOException {
        Path backup = beside(".bak");
        boolean hadPrevious = Files.isRegularFile(target);
        if (hadPrevious) {
            Files.move(target, backup, StandardCopyOption.REPLACE_EXISTING);
        }
        try {
            Files.move(candidate, target, StandardCopyOption.REPLACE_EXISTING);
            GeoLocator fresh = opener.open(target);
            Files.deleteIfExists(backup);
            return fresh;
        } catch (IOException | RuntimeException unusable) {
            Files.deleteIfExists(target);
            if (hadPrevious) {
                Files.move(backup, target, StandardCopyOption.REPLACE_EXISTING);
            }
            throw unusable;
        }
    }

    /**
     * Whether the current file can be renamed. Where a file in use cannot be
     * (Windows), finding out now saves downloading ~120 MB that could not be
     * installed, every check.
     *
     * @return {@code true} when the file is not in use or there is none
     * @throws IOException when the probe cannot put the file back
     */
    private boolean canReplaceCurrentFile() throws IOException {
        if (!Files.isRegularFile(target)) {
            return true;
        }
        Path probe = beside(".probe");
        try {
            Files.move(target, probe, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException inUse) {
            return false;
        }
        Files.move(probe, target, StandardCopyOption.REPLACE_EXISTING);
        return true;
    }

    private Path beside(String suffix) {
        return target.resolveSibling(target.getFileName() + suffix);
    }

    private boolean download(YearMonth month, Path destination) throws IOException, InterruptedException {
        try {
            downloader.download(month, destination);
            return true;
        } catch (GeoDatabaseDownloader.NotPublishedException notYet) {
            return false;
        }
    }

    /**
     * Checks for the metadata marker every {@code .mmdb} file carries near its
     * end. The file is deliberately NOT opened as a database here: opening maps
     * it into memory, and on Windows a mapped file cannot be moved into place.
     * The gzip checksum already caught a truncated or corrupted transfer.
     *
     * @param file the downloaded, unzipped file
     * @throws IOException when it does not look like a MaxMind DB file
     */
    static void requireValidDatabase(Path file) throws IOException {
        long size = Files.size(file);
        int window = (int) Math.min(size, METADATA_WINDOW);
        byte[] tail = new byte[window];
        try (RandomAccessFile reader = new RandomAccessFile(file.toFile(), "r")) {
            reader.seek(size - window);
            reader.readFully(tail);
        }
        if (indexOf(tail, METADATA_MARKER) < 0) {
            throw new IOException("not a MaxMind DB file");
        }
    }

    private static int indexOf(byte[] haystack, byte[] needle) {
        for (int start = 0; start <= haystack.length - needle.length; start++) {
            int offset = 0;
            while (offset < needle.length && haystack[start + offset] == needle[offset]) {
                offset++;
            }
            if (offset == needle.length) {
                return start;
            }
        }
        return -1;
    }

    /** Opens a database file as a locator. */
    @FunctionalInterface
    interface Opener {

        /**
         * @param file the database file
         * @return a locator serving lookups from it
         * @throws IOException when the file cannot be read
         */
        GeoLocator open(Path file) throws IOException;
    }
}
