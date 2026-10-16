package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotNull;

/**
 * Body and response of the git-link setting. {@code Boolean} and not
 * {@code boolean}: a missing field must be rejected, not read as "not required".
 *
 * @param gitLinkRequired whether a student must link a Git provider to finish
 */
public record GitLinkSetting(@NotNull @JsonProperty("git_link_required") Boolean gitLinkRequired) { }
