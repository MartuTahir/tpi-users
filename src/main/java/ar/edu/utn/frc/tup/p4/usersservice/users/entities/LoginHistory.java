package ar.edu.utn.frc.tup.p4.usersservice.users.entities;

import ar.edu.utn.frc.tup.p4.usersservice.shared.audit.BaseSoftDeletableEntity;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.UserAgentNormalizer;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.UUID;

/**
 * HU #4068 - one successful login. Append-only: there is no update method, and
 * no audit-history table because a row never changes after it is written.
 */
// create() needs one @param per fact of a login; that exceeds PMD's CommentSize cap.
@SuppressWarnings("PMD.CommentSize")
@Entity
@Table(name = "login_history")
public class LoginHistory extends BaseSoftDeletableEntity {

    /** Max length of the user agent column; longer values are cut. */
    public static final int USER_AGENT_MAX_LENGTH = 512;

    /** Max length of the city column; longer values are cut. */
    public static final int CITY_MAX_LENGTH = 100;

    /** The user who logged in. */
    @Column(name = "user_id", columnDefinition = "CHAR(36)", nullable = false, updatable = false)
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID userId;

    /** When the login completed. */
    @Column(name = "logged_in_at", nullable = false, updatable = false)
    private Instant loggedInAt;

    /** Max length of the IP column: an IPv6 address with an embedded IPv4 tail. */
    public static final int IP_MAX_LENGTH = 45;

    /** Textual IPv4 or IPv6 address of the client. */
    @Column(name = "ip_address", nullable = false, updatable = false, length = IP_MAX_LENGTH)
    private String ipAddress;

    /** Raw {@code User-Agent} header, or {@code null} when the client sent none. */
    @Column(name = "user_agent", updatable = false, length = USER_AGENT_MAX_LENGTH)
    private String userAgent;

    /** ISO-3166-1 alpha-2 country derived from the IP, or {@code null}. */
    @Column(updatable = false, length = 2)
    private String country;

    /** City derived from the IP, or {@code null}. */
    @Column(updatable = false, length = CITY_MAX_LENGTH)
    private String city;

    /** Max length of the browser and OS family columns. */
    public static final int FAMILY_MAX_LENGTH = 100;

    /** The parsed browser family, e.g. "Chrome" or "Firefox". */
    @Column(name = "browser_family", updatable = false, length = FAMILY_MAX_LENGTH)
    private String browserFamily;

    /** The parsed OS family, e.g. "Windows" or "Mac OS". */
    @Column(name = "os_family", updatable = false, length = FAMILY_MAX_LENGTH)
    private String osFamily;

    /** JPA only: rows are created through {@link #create}. */
    protected LoginHistory() {
        // Empty: JPA instantiates entities through this constructor.
    }

    /**
     * Builds the record of a login that just happened, deriving the browser and
     * OS families from the user agent.
     *
     * @param userId the user who logged in
     * @param loggedInAt when the login completed
     * @param ipAddress the client IP
     * @param userAgent the raw user agent, or {@code null}
     * @param country ISO-3166-1 alpha-2 country, or {@code null}
     * @param city the city, or {@code null}
     * @return the new row, not yet persisted
     */
    public static LoginHistory create(UUID userId, Instant loggedInAt, String ipAddress,
                                      String userAgent, String country, String city) {
        String cutAgent = cut(userAgent, USER_AGENT_MAX_LENGTH);
        return buildRow(userId, loggedInAt, ipAddress, cutAgent, country, city,
                UserAgentNormalizer.getBrowserFamily(cutAgent),
                UserAgentNormalizer.getOsFamily(cutAgent));
    }

    /**
     * Builds a login record without deriving browser/OS families, for use in
     * test fixtures that simulate pre-HU-4076 rows that were persisted before
     * the {@code browser_family} and {@code os_family} columns existed.
     *
     * @param userId the user who logged in
     * @param loggedInAt when the login completed
     * @param ipAddress the client IP
     * @param userAgent the raw user agent, or {@code null}
     * @param country ISO-3166-1 alpha-2 country, or {@code null}
     * @param city the city, or {@code null}
     * @return the new row with {@code null} browser and OS families, not yet persisted
     */
    public static LoginHistory createWithoutFamilies(UUID userId, Instant loggedInAt,
                                                     String ipAddress, String userAgent,
                                                     String country, String city) {
        return buildRow(userId, loggedInAt, ipAddress, userAgent, country, city, null, null);
    }

    // Internal builder shared by both public factories.
    @SuppressWarnings("PMD.ExcessiveParameterList")
    private static LoginHistory buildRow(UUID userId, Instant loggedInAt, String ipAddress,
                                         String userAgent, String country, String city,
                                         String browserFamily, String osFamily) {
        LoginHistory row = new LoginHistory();
        Instant now = Instant.now();
        row.setId(UUID.randomUUID());
        row.userId = userId;
        row.loggedInAt = loggedInAt;
        row.ipAddress = ipAddress;
        row.userAgent = cut(userAgent, USER_AGENT_MAX_LENGTH);
        row.country = country;
        row.city = cut(city, CITY_MAX_LENGTH);
        row.browserFamily = cut(browserFamily, FAMILY_MAX_LENGTH);
        row.osFamily = cut(osFamily, FAMILY_MAX_LENGTH);
        row.setCreatedAt(now);
        row.setUpdatedAt(now);
        return row;
    }

    private static String cut(String text, int max) {
        if (text == null) {
            return null;
        }
        return text.length() <= max ? text : text.substring(0, max);
    }

    /** @return the user who logged in */
    public UUID getUserId() {
        return userId;
    }

    /** @return when the login completed */
    public Instant getLoggedInAt() {
        return loggedInAt;
    }

    /** @return the client IP */
    public String getIpAddress() {
        return ipAddress;
    }

    /** @return the raw user agent, or {@code null} */
    public String getUserAgent() {
        return userAgent;
    }

    /** @return the ISO-3166-1 alpha-2 country, or {@code null} */
    public String getCountry() {
        return country;
    }

    /** @return the city, or {@code null} */
    public String getCity() {
        return city;
    }

    /** @return the parsed browser family, or {@code null} */
    public String getBrowserFamily() {
        return browserFamily;
    }

    /** @return the parsed OS family, or {@code null} */
    public String getOsFamily() {
        return osFamily;
    }
}
