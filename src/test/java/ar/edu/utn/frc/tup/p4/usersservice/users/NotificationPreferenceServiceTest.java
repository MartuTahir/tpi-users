package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.NotificationPreference;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.NotificationPreferenceRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.NotificationPreferenceService;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class NotificationPreferenceServiceTest {

    @Test
    void missingPreferenceDefaultsEnabledAndClosedKeysUpdateOwnValue() {
        NotificationPreferenceRepository repository = mock(NotificationPreferenceRepository.class);
        UUID userId = UUID.randomUUID();
        UUID anotherUserId = UUID.randomUUID();
        Map<PreferenceId, NotificationPreference> rows = new HashMap<>();
        NotificationPreferenceService service = new NotificationPreferenceService(repository);
        when(repository.findByUserIdAndPreferenceKey(any(), any())).thenAnswer(invocation ->
                Optional.ofNullable(rows.get(new PreferenceId(invocation.getArgument(0),
                        invocation.getArgument(1)))));
        when(repository.save(any())).thenAnswer(invocation -> {
            NotificationPreference row = invocation.getArgument(0);
            rows.put(new PreferenceId(row.getUserId(), row.getPreferenceKey()), row);
            return row;
        });

        assertThat(service.getPreferences(userId))
                .containsOnlyKeys(NotificationPreference.PreferenceKey.values())
                .allSatisfy((key, enabled) -> assertThat(enabled).isTrue());

        NotificationPreference updated = service.updatePreference(
                userId, NotificationPreference.PreferenceKey.STAFF_ACCESS_REQUESTED, false);
        assertThat(updated.getUserId()).isEqualTo(userId);
        assertThat(updated.getPreferenceKey())
                .isEqualTo(NotificationPreference.PreferenceKey.STAFF_ACCESS_REQUESTED);
        assertThat(updated.isEnabled()).isFalse();
        assertThat(service.getPreferences(userId))
                .containsEntry(NotificationPreference.PreferenceKey.STAFF_ACCESS_REQUESTED, false);
        assertThat(service.getPreferences(anotherUserId))
                .allSatisfy((key, enabled) -> assertThat(enabled).isTrue());
        assertThatThrownBy(() -> service.updatePreference(userId, "UNKNOWN", false))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.getPreferences(null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private record PreferenceId(UUID userId, NotificationPreference.PreferenceKey key) { }
}
