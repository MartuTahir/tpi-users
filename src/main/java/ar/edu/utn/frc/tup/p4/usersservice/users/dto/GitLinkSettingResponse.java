package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;
import java.util.UUID;

/**
 * The stored git-link setting and who wrote it. The audit log only keeps
 * replaced states, so the current writer is shown here.
 *
 * @param gitLinkRequired whether a student must link a Git provider to finish
 * @param updatedAt when the row was last written (its creation if never changed)
 * @param updatedBy the admin who last wrote it; null for a row never changed
 */
public record GitLinkSettingResponse(@JsonProperty("git_link_required") boolean gitLinkRequired,
                                     @JsonProperty("updated_at") Instant updatedAt,
                                     @JsonProperty("updated_by") UUID updatedBy) { }
