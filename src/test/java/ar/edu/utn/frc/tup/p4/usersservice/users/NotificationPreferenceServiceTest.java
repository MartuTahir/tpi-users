package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.NotificationPreference;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.NotificationPreferenceRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.NotificationPreferenceService;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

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
        UserRepository users = mock(UserRepository.class);
        UUID userId = UUID.randomUUID();
        UUID anotherUserId = UUID.randomUUID();
        Map<PreferenceId, NotificationPreference> rows = new HashMap<>();
        when(users.findByIdAndDeletedAtIsNull(any())).thenReturn(Optional.of(mock(User.class)));
        when(repository.findByUserId(any())).thenAnswer(invocation -> rows.values().stream()
                .filter(row -> row.getUserId().equals(invocation.getArgument(0)))
                .toList());
        when(repository.findByUserIdAndPreferenceKey(any(), any())).thenAnswer(invocation ->
                Optional.ofNullable(rows.get(new PreferenceId(invocation.getArgument(0),
                        invocation.getArgument(1)))));
        when(repository.save(any())).thenAnswer(invocation -> store(rows, invocation.getArgument(0)));
        when(repository.saveAndFlush(any())).thenAnswer(invocation -> store(rows, invocation.getArgument(0)));
        NotificationPreferenceService service = service(repository, users);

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
        assertThatThrownBy(() -> service.parseKey("UNKNOWN"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.getPreferences(null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void missingUserIsNotFoundAndALostInsertReadsTheStoredRow() {
        NotificationPreferenceRepository repository = mock(NotificationPreferenceRepository.class);
        UserRepository users = mock(UserRepository.class);
        UUID userId = UUID.randomUUID();
        NotificationPreference.PreferenceKey key =
                NotificationPreference.PreferenceKey.STAFF_ACCESS_REQUESTED;
        NotificationPreference stored = NotificationPreference.create(userId, key, true);
        when(users.findByIdAndDeletedAtIsNull(userId)).thenReturn(Optional.empty());
        NotificationPreferenceService missing = service(repository, users);
        assertThatThrownBy(() -> missing.getPreferences(userId)).isInstanceOf(ApiException.class);

        when(users.findByIdAndDeletedAtIsNull(userId)).thenReturn(Optional.of(mock(User.class)));
        when(repository.findByUserIdAndPreferenceKey(userId, key))
                .thenReturn(Optional.empty(), Optional.of(stored));
        when(repository.saveAndFlush(any())).thenThrow(new DataIntegrityViolationException("duplicate"));
        when(repository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        NotificationPreferenceService service = service(repository, users);

        NotificationPreference updated = service.updatePreference(userId, key, false);

        assertThat(updated.isEnabled()).isFalse();
        assertThat(updated.getUserId()).isEqualTo(userId);
    }

    private static NotificationPreference store(Map<PreferenceId, NotificationPreference> rows,
                                                NotificationPreference row) {
        rows.put(new PreferenceId(row.getUserId(), row.getPreferenceKey()), row);
        return row;
    }

    private static NotificationPreferenceService service(NotificationPreferenceRepository repository,
                                                         UserRepository users) {
        TransactionTemplate writes = new TransactionTemplate(mock(PlatformTransactionManager.class)) {
            @Override
            public <T> T execute(TransactionCallback<T> action) {
                return action.doInTransaction(null);
            }
        };
        return new NotificationPreferenceService(repository, users, writes);
    }

    private record PreferenceId(UUID userId, NotificationPreference.PreferenceKey key) { }
}
