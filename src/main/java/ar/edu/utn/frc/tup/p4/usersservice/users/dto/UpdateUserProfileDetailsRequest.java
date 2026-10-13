package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * HU #4075 - partial update of the caller's extended profile. Every field is
 * optional and independent: {@code null} leaves it unchanged.
 *
 * @param country ISO-3166-1 alpha-2 code, or {@code null}
 * @param city free-text city, or {@code null}
 * @param timeZone IANA id, or {@code null}
 * @param description free-text short bio, or {@code null}
 * @param emailVisibleToCourse new visibility preference, or {@code null}
 * @param workplace free-text workplace, or {@code null}
 * @param socialLinks replacement profile URLs, or {@code null}. An empty list clears them.
 */
// One @param per record component, unavoidably over PMD's 6-line CommentSize cap.
@SuppressWarnings("PMD.CommentSize")
@JsonIgnoreProperties(ignoreUnknown = true)
public record UpdateUserProfileDetailsRequest(String country, @Size(max = RAW_TEXT_MAX_LENGTH) String city,
                                             @JsonProperty("time_zone") String timeZone,
                                             @Size(max = RAW_TEXT_MAX_LENGTH) String description,
                                             @JsonProperty("email_visible_to_course") Boolean emailVisibleToCourse,
                                             @Size(max = RAW_TEXT_MAX_LENGTH) String workplace,
                                             @JsonProperty("social_links") @Size(max = RAW_LINKS_MAX_SIZE) List<String> socialLinks) {

    /**
     * Payload guard on the raw text only. The real limits (100 / 250) are checked
     * by the service on the whitespace-normalized value, which is what gets stored.
     */
    static final int RAW_TEXT_MAX_LENGTH = 2000;

    /** Payload guard on the raw list; blanks are dropped and the slots are enforced by the service. */
    static final int RAW_LINKS_MAX_SIZE = 20;
}
