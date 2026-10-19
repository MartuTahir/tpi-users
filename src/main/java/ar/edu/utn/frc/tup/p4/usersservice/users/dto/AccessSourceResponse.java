package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

/** One origin of an effective access rule.
 * @param type ROLE_PACK, PACK, or DIRECT
 * @param packId pack identifier for a pack source
 * @param packName display name for a pack source
 * @param effect ALLOW or DENY for a direct source
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record AccessSourceResponse(
        String type,
        @JsonProperty("pack_id") String packId,
        @JsonProperty("pack_name") String packName,
        String effect) { }
