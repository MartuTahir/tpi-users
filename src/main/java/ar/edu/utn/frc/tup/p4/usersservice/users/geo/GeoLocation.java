package ar.edu.utn.frc.tup.p4.usersservice.users.geo;

/**
 * Approximate place an IP address belongs to.
 *
 * @param country ISO-3166-1 alpha-2 code, or {@code null} when unknown
 * @param city city name, or {@code null} when unknown
 */
public record GeoLocation(String country, String city) {

    /** Nothing could be derived from the address. */
    public static final GeoLocation UNKNOWN = new GeoLocation(null, null);
}
