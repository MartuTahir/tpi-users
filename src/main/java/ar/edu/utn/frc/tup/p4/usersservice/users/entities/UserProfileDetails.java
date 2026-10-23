package ar.edu.utn.frc.tup.p4.usersservice.users.entities;

import ar.edu.utn.frc.tup.p4.usersservice.shared.audit.AuditedTable;
import ar.edu.utn.frc.tup.p4.usersservice.shared.audit.BaseSoftDeletableEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * HU #4075 - extra profile data kept apart from {@link User} so the existing
 * profile DTOs never change: country, city, time zone, whether the e-mail is
 * exposed to the course, and the first/last successful login.
 */
// updateDetails() needs one @param per argument; that exceeds PMD's CommentSize cap.
@SuppressWarnings("PMD.CommentSize")
@Entity
@Table(name = "user_profile_details")
@AuditedTable
public class UserProfileDetails extends BaseSoftDeletableEntity {

    /** Max length of the city column. */
    public static final int CITY_MAX_LENGTH = 100;

    /** Max length of the description column. */
    public static final int DESCRIPTION_MAX_LENGTH = 250;

    /** Max length of the workplace column. */
    public static final int WORKPLACE_MAX_LENGTH = 100;

    /** Max length of one social profile URL. */
    public static final int SOCIAL_LINK_MAX_LENGTH = 300;

    /** How many social profile URLs a profile may store. */
    public static final int SOCIAL_LINK_LIMIT = 4;

    /** Column width of the newline-separated social link list. */
    private static final int SOCIAL_LINKS_COLUMN_LENGTH = 2000;

    /** Valid ISO-3166-1 alpha-2 country codes, uppercased. */
    private static final Set<String> ISO_COUNTRIES = Set.of(Locale.getISOCountries());

    /** Valid IANA time zone ids. */
    private static final Set<String> TIME_ZONE_IDS = ZoneId.getAvailableZoneIds();

    /** Owning platform user id. */
    @Column(name = "user_id", columnDefinition = "CHAR(36)", nullable = false)
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID userId;

    /** ISO-3166-1 alpha-2 country code, or {@code null} until set. */
    @Column(length = 2)
    private String country;

    /** Free-text city, or {@code null} until set. */
    @Column(length = CITY_MAX_LENGTH)
    private String city;

    /** Free-text short bio, or {@code null} until set. */
    @Column(length = DESCRIPTION_MAX_LENGTH)
    private String description;

    /** Free-text workplace, or {@code null} until set. */
    @Column(length = WORKPLACE_MAX_LENGTH)
    private String workplace;

    /**
     * Absolute http(s) profile URLs, at most {@link #SOCIAL_LINK_LIMIT},
     * one per line. Absent until set.
     */
    @Column(name = "social_links", length = SOCIAL_LINKS_COLUMN_LENGTH)
    private String socialLinks;

    /** IANA time zone id, or {@code null} until set. */
    @Column(name = "time_zone")
    private String timeZone;

    /** Whether the e-mail is exposed to other course participants. */
    @Column(name = "email_visible_to_course", nullable = false)
    private boolean emailVisibleToCourse;

    /** Instant of the first successful login. Set once, never overwritten. */
    @Column(name = "first_access_at")
    private Instant firstAccessAt;

    /** Instant of the most recent successful login. */
    @Column(name = "last_access_at")
    private Instant lastAccessAt;

    /**
     * JPA only: entities are created through {@link #create}.
     */
    protected UserProfileDetails() {
        // Empty: JPA instantiates entities through this constructor.
    }

    /**
     * Creates an empty row for a user: every field starts at its default until
     * {@link #updateDetails} or {@link #recordAccess} is called.
     *
     * @param userId the owning platform user id
     * @return the new row
     */
    public static UserProfileDetails create(UUID userId) {
        UserProfileDetails details = new UserProfileDetails();
        Instant now = Instant.now();
        details.setId(UUID.randomUUID());
        details.userId = userId;
        details.setCreatedAt(now);
        details.setUpdatedAt(now);
        return details;
    }

    /**
     * Tells whether {@code code} is a valid ISO-3166-1 alpha-2 country code.
     *
     * @param code the candidate country code
     * @return {@code true} when it is a recognised code
     */
    public static boolean isValidCountry(String code) {
        return code != null && ISO_COUNTRIES.contains(code.toUpperCase(Locale.ROOT));
    }

    /**
     * Tells whether {@code zoneId} is a valid IANA time zone id.
     *
     * @param zoneId the candidate time zone id
     * @return {@code true} when it is a recognised id
     */
    public static boolean isValidTimeZone(String zoneId) {
        return zoneId != null && TIME_ZONE_IDS.contains(zoneId);
    }

    /**
     * Updates only the non-null fields. Callers must validate {@code country}
     * and {@code timeZone} first ({@link #isValidCountry} / {@link #isValidTimeZone}):
     * this method trusts its caller, same as {@link User#mirrorGithubUsername}.
     *
     * @param newCountry ISO-3166-1 alpha-2 code, or {@code null}
     * @param newCity free-text city, or {@code null}
     * @param newTimeZone IANA id, or {@code null}
     * @param newDescription free-text short bio, or {@code null}
     * @param newEmailVisibleToCourse new visibility preference, or {@code null}
     * @param newWorkplace free-text workplace, or {@code null}
     * @param newSocialLinks replacement links, or {@code null} to leave them unchanged.
     *        An empty list clears them.
     */
    public void updateDetails(String newCountry, String newCity, String newTimeZone,
                              String newDescription, Boolean newEmailVisibleToCourse,
                              String newWorkplace, List<String> newSocialLinks) {
        if (newCountry != null) {
            this.country = newCountry.toUpperCase(Locale.ROOT);
        }
        if (newCity != null) {
            this.city = blankToNull(newCity);
        }
        if (newTimeZone != null) {
            this.timeZone = newTimeZone;
        }
        if (newDescription != null) {
            this.description = blankToNull(newDescription);
        }
        if (newEmailVisibleToCourse != null) {
            this.emailVisibleToCourse = newEmailVisibleToCourse;
        }
        if (newWorkplace != null) {
            this.workplace = blankToNull(newWorkplace);
        }
        if (newSocialLinks != null) {
            this.socialLinks = SocialLinkListConverter.toColumn(newSocialLinks);
        }
        setUpdatedAt(Instant.now());
    }

    /**
     * A blank free-text value means "clear the field", so it is stored as absent.
     *
     * @param text the free-text value, already non-null
     * @return the value, or {@code null} when it is blank
     */
    private static String blankToNull(String text) {
        return text.isBlank() ? null : text;
    }

    /**
     * Records a successful login: sets {@code firstAccessAt} once, and always
     * moves {@code lastAccessAt} forward.
     */
    public void recordAccess() {
        recordAccess(Instant.now());
    }

    /**
     * Records a successful login that completed at {@code at}.
     *
     * @param at when the login completed
     */
    public void recordAccess(Instant at) {
        if (this.firstAccessAt == null) {
            this.firstAccessAt = at;
        }
        this.lastAccessAt = at;
        setUpdatedAt(at);
    }

    /**
     * Returns the owning platform user id.
     *
     * @return the user id
     */
    public UUID getUserId() {
        return userId;
    }

    /**
     * Returns the ISO-3166-1 alpha-2 country code, if set.
     *
     * @return the country code, or {@code null}
     */
    public String getCountry() {
        return country;
    }

    /**
     * Returns the city, if set.
     *
     * @return the city, or {@code null}
     */
    public String getCity() {
        return city;
    }

    /**
     * Returns the short bio, if set.
     *
     * @return the description, or {@code null}
     */
    public String getDescription() {
        return description;
    }

    /**
     * Returns the workplace, if set.
     *
     * @return the workplace, or {@code null}
     */
    public String getWorkplace() {
        return workplace;
    }

    /**
     * Returns the social profile URLs. Never {@code null}.
     *
     * @return the stored links, or an empty list
     */
    public List<String> getSocialLinks() {
        return SocialLinkListConverter.fromColumn(socialLinks);
    }

    /**
     * Returns the IANA time zone id, if set.
     *
     * @return the time zone id, or {@code null}
     */
    public String getTimeZone() {
        return timeZone;
    }

    /**
     * Whether the e-mail is exposed to other course participants.
     *
     * @return {@code true} when visible to the course
     */
    public boolean isEmailVisibleToCourse() {
        return emailVisibleToCourse;
    }

    /**
     * Returns the instant of the first successful login, if any.
     *
     * @return the first access instant, or {@code null}
     */
    public Instant getFirstAccessAt() {
        return firstAccessAt;
    }

    /**
     * Returns the instant of the most recent successful login, if any.
     *
     * @return the last access instant, or {@code null}
     */
    public Instant getLastAccessAt() {
        return lastAccessAt;
    }
}
