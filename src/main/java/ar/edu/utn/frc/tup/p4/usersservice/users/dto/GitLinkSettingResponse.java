package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;
import java.util.UUID;

/**
 * The stored git-link setting and who wrote it.
 *
 * @param gitLinkRequired whether a student must link a Git provider to finish
 * @param updatedAt when the row was last written (its creation if never changed)
 * @param updatedBy the admin who last wrote it; null for a row never changed
 * @param updatedByName that admin's full name; null without an author account
 */
public record GitLinkSettingResponse(@JsonProperty("git_link_required") boolean gitLinkRequired,
                                     @JsonProperty("updated_at") Instant updatedAt,
                                     @JsonProperty("updated_by") UUID updatedBy,
                                     @JsonProperty("updated_by_name") String updatedByName) { }
