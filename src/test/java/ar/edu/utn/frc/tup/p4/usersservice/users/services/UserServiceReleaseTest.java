package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Who /me may release from onboarding, and when it touches the setting. */
@ExtendWith(MockitoExtension.class)
class UserServiceReleaseTest {

    @Mock UserRepository repo;
    @Mock GitProviderLinkService gitLinks;
    @InjectMocks UserService service;

    private final AtomicInteger settingReads = new AtomicInteger();
    private final BooleanSupplier setting = () -> {
        settingReads.incrementAndGet();
        return false;
    };

    private User account(Role role, AccountStatus status, boolean firstLogin) {
        User u = User.create("Ana", "P", "rel-" + role + status + "@utn.edu.ar", "$2a$12$h", role, "v1");
        u.forceStatusForTest(status);
        u.completeOnboarding(true);
        if (!firstLogin) {
            u.clearFirstLogin();
        }
        when(repo.findByIdAndDeletedAtIsNull(u.getId())).thenReturn(Optional.of(u));
        return u;
    }

    @Test
    void an_active_student_still_in_onboarding_is_handed_to_the_close_rule() {
        User u = account(Role.STUDENT, AccountStatus.ACTIVE, true);

        service.releaseOnboardingIfReady(u.getId(), setting);

        verify(gitLinks).closeOnboardingIfReady(same(u), same(setting));
    }

    @Test
    void a_student_whose_onboarding_is_closed_never_reads_the_setting() {
        User u = account(Role.STUDENT, AccountStatus.ACTIVE, false);

        service.releaseOnboardingIfReady(u.getId(), setting);

        verify(gitLinks, never()).closeOnboardingIfReady(any(), any());
        assertThat(settingReads).hasValue(0);
    }

    @Test
    void only_an_active_student_is_released() {
        for (User u : new User[] {account(Role.PROFESSOR, AccountStatus.ACTIVE, true),
                account(Role.ADMIN, AccountStatus.ACTIVE, true),
                account(Role.STUDENT, AccountStatus.PENDING_COURSE, true)}) {
            service.releaseOnboardingIfReady(u.getId(), setting);
        }

        verify(gitLinks, never()).closeOnboardingIfReady(any(), any());
        assertThat(settingReads).hasValue(0);
    }
}
