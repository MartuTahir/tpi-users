package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.Size;

/**
 * HU #4075 - partial update of the caller's extended profile. Every field is
 * optional and independent: {@code null} leaves it unchanged.
 *
 * @param country ISO-3166-1 alpha-2 code, or {@code null}
 * @param city free-text city, or {@code null}
 * @param timeZone IANA id, or {@code null}
 * @param description free-text short bio, or {@code null}
 * @param emailVisibleToCourse new visibility preference, or {@code null}
 */
// One @param per record component, unavoidably over PMD's 6-line CommentSize cap.
@SuppressWarnings("PMD.CommentSize")
@JsonIgnoreProperties(ignoreUnknown = true)
public record UpdateUserProfileDetailsRequest(String country, @Size(max = CITY_MAX_LENGTH) String city,
                                             @JsonProperty("time_zone") String timeZone,
                                             @Size(max = DESCRIPTION_MAX_LENGTH) String description,
                                             @JsonProperty("email_visible_to_course") Boolean emailVisibleToCourse) {

    /** Max length of {@code city}, matching the {@code user_profile_details.city} column. */
    static final int CITY_MAX_LENGTH = 100;

    /** Max length of {@code description}, matching the {@code user_profile_details.description} column. */
    static final int DESCRIPTION_MAX_LENGTH = 250;
}
