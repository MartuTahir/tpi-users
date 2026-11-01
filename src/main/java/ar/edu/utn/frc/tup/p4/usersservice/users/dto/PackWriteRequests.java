package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.Set;

/** Bodies of the pack administration requests. */
public final class PackWriteRequests {

    /** Longest pack name. */
    public static final int NAME_MAX = 120;

    /** Longest pack description. */
    public static final int DESCRIPTION_MAX = 500;

    private PackWriteRequests() { }

    /**
     * Builds a pack; the service generates its key.
     *
     * @param name display name, unique inside the scope of the pack
     * @param description description, or null
     * @param permissions the permissions it holds
     */
    public record Create(
            @JsonProperty("name") @NotBlank @Size(max = NAME_MAX) String name,
            @JsonProperty("description") @Size(max = DESCRIPTION_MAX) String description,
            @JsonProperty("permissions") @NotNull Set<String> permissions) { }

    /**
     * Updates the editable metadata of a custom pack.
     *
     * @param name display name
     * @param description description, or null
     */
    public record Update(
            @JsonProperty("name") @NotBlank @Size(max = NAME_MAX) String name,
            @JsonProperty("description") @Size(max = DESCRIPTION_MAX) String description) { }

    /**
     * Selects the role for which a pack is the default; null clears the selection.
     *
     * @param defaultForRole role label, or null to clear
     */
    public record DefaultRole(@JsonProperty("default_for_role") String defaultForRole) { }

    /**
     * Copies a pack; the service generates the key of the copy.
     *
     * @param name name of the copy, unique inside the scope of the pack
     */
    public record Copy(@JsonProperty("name") @NotBlank @Size(max = NAME_MAX) String name) { }

    /**
     * Replaces the permissions of a pack.
     *
     * @param permissions the new permissions
     */
    public record Replace(@JsonProperty("permissions") @NotNull Set<String> permissions) { }

    /**
     * Adds or denies a permission to one account.
     *
     * @param effect ALLOW or DENY
     */
    public record Grant(@JsonProperty("effect") @NotBlank String effect) { }
}
