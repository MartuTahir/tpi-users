package ar.edu.utn.frc.tup.p4.usersservice.users.geo;

/**
 * Turns an IP address into an approximate place. Implementations must work
 * from local data: the IP is sensitive and must not leave the platform, and a
 * lookup runs on every login.
 */
public interface GeoLocator {

    /**
     * @param ipAddress a textual IPv4 or IPv6 address
     * @return the place, or {@link GeoLocation#UNKNOWN}; never {@code null}
     */
    GeoLocation locate(String ipAddress);
}
