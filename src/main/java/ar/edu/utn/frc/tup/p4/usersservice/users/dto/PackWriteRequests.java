package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.Set;

/** Bodies of the pack administration requests. */
public final class PackWriteRequests {

    /** Longest pack key. */
    public static final int KEY_MAX = 60;

    /** Longest pack name. */
    public static final int NAME_MAX = 120;

    /** Longest pack description. */
    public static final int DESCRIPTION_MAX = 500;

    private PackWriteRequests() { }

    /**
     * Builds a pack.
     *
     * @param key short key, unique inside the organization
     * @param name display name
     * @param description description, or null
     * @param permissions the permissions it holds
     */
    public record Create(
            @JsonProperty("key") @NotBlank @Size(max = KEY_MAX) String key,
            @JsonProperty("name") @NotBlank @Size(max = NAME_MAX) String name,
            @JsonProperty("description") @Size(max = DESCRIPTION_MAX) String description,
            @JsonProperty("permissions") @NotNull Set<String> permissions) { }

    /**
     * Copies a pack.
     *
     * @param key key of the copy
     * @param name name of the copy
     */
    public record Copy(
            @JsonProperty("key") @NotBlank @Size(max = KEY_MAX) String key,
            @JsonProperty("name") @NotBlank @Size(max = NAME_MAX) String name) { }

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
