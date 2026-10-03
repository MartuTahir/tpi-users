package ar.edu.utn.frc.tup.p4.usersservice.users.geo;

import com.maxmind.geoip2.DatabaseReader;
import com.maxmind.geoip2.model.CityResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Resolves an IP against a local {@code .mmdb} city database (DB-IP Lite or
 * MaxMind GeoLite2: same format). Everything stays in this process: the IP is
 * never sent anywhere, and a lookup is an in-memory search.
 *
 * <p>Geolocation by DB-IP (https://db-ip.com), CC-BY 4.0.
 */
public class MmdbGeoLocator implements GeoLocator, Closeable {

    /** Logger; never receives an IP. */
    private static final Logger LOG = LoggerFactory.getLogger(MmdbGeoLocator.class);

    /** A dotted quad. Anything else with no colon would make the JDK query DNS. */
    private static final Pattern IPV4 = Pattern.compile("\\d{1,3}(\\.\\d{1,3}){3}");

    /** Reads the database; thread-safe and meant to be shared. */
    private final DatabaseReader reader;

    /**
     * @param database the {@code .mmdb} file to open
     * @throws IOException when the file cannot be read or is not a valid database
     */
    public MmdbGeoLocator(File database) throws IOException {
        this.reader = new DatabaseReader.Builder(database).build();
    }

    /**
     * Never throws and never returns {@code null}: a lookup that fails is an
     * unknown place, because it runs inside the login path.
     *
     * @param ipAddress a textual IPv4 or IPv6 address
     * @return the place, or {@link GeoLocation#UNKNOWN}
     */
    @Override
    public GeoLocation locate(String ipAddress) {
        InetAddress address = parse(ipAddress);
        if (address == null || address.isSiteLocalAddress() || address.isLoopbackAddress()
                || address.isAnyLocalAddress() || address.isLinkLocalAddress()) {
            return GeoLocation.UNKNOWN;
        }
        try {
            Optional<CityResponse> found = reader.tryCity(address);
            return found.map(MmdbGeoLocator::toLocation).orElse(GeoLocation.UNKNOWN);
        } catch (IOException | RuntimeException | com.maxmind.geoip2.exception.GeoIp2Exception failure) {
            // The IP is sensitive: only the exception type is logged.
            LOG.warn("GEO_LOOKUP_FAILED cause={}", failure.getClass().getSimpleName());
            return GeoLocation.UNKNOWN;
        }
    }

    /**
     * Only literals are parsed: {@code InetAddress.getByName} on anything else
     * would resolve a host name over the network.
     *
     * @param ipAddress the text to parse, possibly {@code null}
     * @return the parsed address, or {@code null} when it is not an IP literal
     */
    private static InetAddress parse(String ipAddress) {
        if (ipAddress == null) {
            return null;
        }
        boolean literal = ipAddress.indexOf(':') >= 0 || IPV4.matcher(ipAddress).matches();
        if (!literal) {
            return null;
        }
        try {
            return InetAddress.getByName(ipAddress);
        } catch (UnknownHostException invalid) {
            return null;
        }
    }

    private static GeoLocation toLocation(CityResponse response) {
        return new GeoLocation(response.country().isoCode(), response.city().getName());
    }

    /** Releases the memory-mapped database. */
    @Override
    public void close() throws IOException {
        reader.close();
    }
}
