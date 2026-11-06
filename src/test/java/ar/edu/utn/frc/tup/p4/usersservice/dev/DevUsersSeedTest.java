package ar.edu.utn.frc.tup.p4.usersservice.dev;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DevUsersSeedTest {

    @Test
    void bindsTheConfiguredValuesAndDefaultsTheRest() {
        MockEnvironment environment = new MockEnvironment();
        environment.setProperty("users.dev.seed.professor-email", "profesor@test.local");

        DevSeedProperties properties = Binder.get(environment)
                .bind("users.dev.seed", DevSeedProperties.class)
                .orElseThrow(() -> new IllegalStateException("seed properties did not bind"));

        assertThat(properties.professorEmail()).isEqualTo("profesor@test.local");
        assertThat(properties.studentEmail()).isEmpty();
        assertThat(properties.studentLegajo()).isEmpty();
    }

    @Test
    void seedsAnActiveProfessorAndStudent() {
        UserRepository repo = mock(UserRepository.class);
        PasswordEncoder encoder = mock(PasswordEncoder.class);
        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
        when(repo.findByOrganizationIdAndEmailAndDeletedAtIsNull(any(), any()))
                .thenReturn(Optional.empty());
        when(encoder.encode(any())).thenReturn("$2a$12$hash");
        when(repo.saveAndFlush(any(User.class))).thenAnswer(invocation -> invocation.getArgument(0));

        DevSeedProperties props = new DevSeedProperties(
                "profesor@test.local", "Profesor-Test-2026",
                "estudiante@test.local", "Estudiante-Test-2026", "12345");
        DevUsersSeed seed = new DevUsersSeed(repo, encoder, new TransactionTemplate(txManager), props, "v1");
        seed.run(null);

        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(repo, times(2)).saveAndFlush(captor.capture());
        List<User> users = captor.getAllValues();

        User professor = users.get(0);
        assertThat(professor.getRole()).isEqualTo(Role.PROFESSOR);
        assertThat(professor.getAccountStatus()).isEqualTo(AccountStatus.ACTIVE);
        assertThat(professor.mustChangePassword()).isFalse();
        assertThat(professor.isFirstLogin()).isFalse();
        assertThat(professor.isGuidedTourCompleted()).isTrue();

        User student = users.get(1);
        assertThat(student.getRole()).isEqualTo(Role.STUDENT);
        assertThat(student.getAccountStatus()).isEqualTo(AccountStatus.ACTIVE);
        assertThat(student.getLegajo()).isEqualTo("12345");
        assertThat(student.mustChangePassword()).isFalse();
        assertThat(student.isFirstLogin()).isFalse();
    }
}
