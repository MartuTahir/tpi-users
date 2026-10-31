package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.UUID;

/**
 * Invitation to register a platform account. The invitee supplies the name and password.
 *
 * @param email address that receives the invitation
 * @param packIds platform packs given once the account registers
 */
public record PlatformAccountInviteRequest(
        @NotBlank @Email @Size(max = MAX_EMAIL_LENGTH) @JsonProperty("email") String email,
        @Size(max = MAX_PACKS) @JsonProperty("pack_ids") List<UUID> packIds) {

    /** Maximum email address length. */
    static final int MAX_EMAIL_LENGTH = 255;
    /** Maximum number of packs in one invitation. */
    static final int MAX_PACKS = 20;

    /** @return the pack ids, never null */
    public List<UUID> packIdsOrEmpty() {
        return packIds == null ? List.of() : packIds;
    }
}
