package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.UsersErrorCode;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.PlatformSettings;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.PlatformSettingsRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.orm.ObjectOptimisticLockingFailureException;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PlatformSettingsServiceTest {

    private final PlatformSettingsRepository repo = mock(PlatformSettingsRepository.class);
    private final PlatformSettingsService service = new PlatformSettingsService(repo, mock(UserRepository.class));

    @Test
    void a_concurrent_change_that_loses_the_lock_answers_409_conflict() {
        PlatformSettings row = mock(PlatformSettings.class);
        when(repo.findById(PlatformSettings.ID)).thenReturn(Optional.of(row));
        when(repo.saveAndFlush(any())).thenThrow(new ObjectOptimisticLockingFailureException(PlatformSettings.class, 1));

        assertThatThrownBy(() -> service.changeGitLinkRequired(false))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus().value()).isEqualTo(409);
                    assertThat(e.getCode()).isEqualTo(UsersErrorCode.CONFLICT);
                });
    }
}
