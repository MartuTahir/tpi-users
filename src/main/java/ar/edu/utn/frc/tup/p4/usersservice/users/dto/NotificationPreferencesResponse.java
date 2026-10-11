package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.NotificationPreference.PreferenceKey;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Stable response shape shared with the notifications service.
 * @param userId included for service lookup, omitted from own-profile responses
 * @param preferences ordered resolved notification settings
 */
public record NotificationPreferencesResponse(
        @JsonInclude(JsonInclude.Include.NON_NULL) @JsonProperty("user_id") UUID userId,
        List<Preference> preferences) {

    /** One closed preference key and its resolved enabled value.
     * @param key closed preference key
     * @param enabled whether the lifecycle notification is enabled
     */
    public record Preference(String key, boolean enabled) { }

    /** Builds the deterministic API representation in enum declaration order. */
    public static NotificationPreferencesResponse from(UUID userId,
                                                       Map<PreferenceKey, Boolean> values) {
        return build(userId, values);
    }

    /** Builds the own-profile representation without exposing a user identifier. */
    public static NotificationPreferencesResponse own(Map<PreferenceKey, Boolean> values) {
        return build(null, values);
    }

    private static NotificationPreferencesResponse build(UUID userId,
                                                         Map<PreferenceKey, Boolean> values) {
        List<Preference> preferences = java.util.Arrays.stream(PreferenceKey.values())
                .map(key -> new Preference(key.name(),
                        values.getOrDefault(key, key.enabledWhenMissing())))
                .toList();
        return new NotificationPreferencesResponse(userId, preferences);
    }
}
