package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.shared.events.GoogleAccountEvents;
import ar.edu.utn.frc.tup.p4.usersservice.users.SecondaryEmailDomainPolicy;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.UniformCostPasswordVerifier;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.impl.CredentialServiceImpl;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.impl.CredentialRepositories;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * DoD criterion #8: it is invoked DIRECTLY, from a unit test, WITHOUT
 * starting any HTTP server. It is the proof that the boundary between modules
 * is a Java call and not a network call.
 */
class CredentialServiceTest {

    PasswordEncoder encoder = new BCryptPasswordEncoder(4);   // low cost: this is a test
    UserRepository repo = mock(UserRepository.class);
    UniformCostPasswordVerifier passwords = new UniformCostPasswordVerifier(encoder);
    UserProfileDetailsService profileDetails = mock(UserProfileDetailsService.class);
    LoginHistoryService loginHistory = mock(LoginHistoryService.class);
    SecondaryEmailDomainPolicy domainPolicy = mock(SecondaryEmailDomainPolicy.class);
    GoogleAccountEvents googleEvents = mock(GoogleAccountEvents.class);
    CredentialService service = new CredentialServiceImpl(
            new CredentialRepositories(repo, mock(OrganizationRepository.class)), encoder, passwords, profileDetails, loginHistory,
            domainPolicy, googleEvents);

    private User active(String password) {
        User u = User.create("Ana", "Perez", "ana@utn.edu.ar", encoder.encode(password), Role.STUDENT, "v1");
        u.forceStatusForTest(AccountStatus.ACTIVE);
        return u;
    }

    @Test
    void valid_credentials_return_the_user_data() {
        when(repo.findByOrganizationIdAndEmailAndDeletedAtIsNull(null, "ana@utn.edu.ar"))
                .thenReturn(Optional.of(active("validpassword1")));

        var r = service.verifyCredentials("ana@utn.edu.ar", "validpassword1", null);

        assertThat(r).isNotNull();
        assertThat(r.roles()).containsExactly(Role.STUDENT);
        assertThat(r.accountStatus()).isEqualTo(AccountStatus.ACTIVE);
        assertThat(r.firstNames()).isEqualTo("Ana");
    }

    @Test
    void a_wrong_password_returns_null() {
        when(repo.findByOrganizationIdAndEmailAndDeletedAtIsNull(isNull(), any()))
                .thenReturn(Optional.of(active("validpassword1")));
        assertThat(service.verifyCredentials("ana@utn.edu.ar", "somethingelse1234", null)).isNull();
    }

    @Test
    void an_unknown_email_returns_null_just_like_a_wrong_password() {
        // Anti-enumeration: the caller cannot tell the two cases apart.
        when(repo.findByOrganizationIdAndEmailAndDeletedAtIsNull(isNull(), any())).thenReturn(Optional.empty());
        assertThat(service.verifyCredentials("nobody@utn.edu.ar", "anything1234", null)).isNull();
    }

    @Test
    void the_email_is_looked_up_lowercased() {
        when(repo.findByOrganizationIdAndEmailAndDeletedAtIsNull(null, "ana@utn.edu.ar"))
                .thenReturn(Optional.of(active("validpassword1")));
        assertThat(service.verifyCredentials("ANA@UTN.EDU.AR", "validpassword1", null)).isNotNull();
    }

    @Test
    void the_hash_never_leaves_the_call() {
        when(repo.findByOrganizationIdAndEmailAndDeletedAtIsNull(isNull(), any()))
                .thenReturn(Optional.of(active("validpassword1")));
        var r = service.verifyCredentials("ana@utn.edu.ar", "validpassword1", null);
        assertThat(r.toString()).doesNotContain("$2a$");
    }

    @Test
    void a_duplicate_key_race_recording_a_login_is_retried_once() {
        UUID userId = UUID.randomUUID();
        doThrow(new DataIntegrityViolationException("uq_user_profile_details_user"))
                .doNothing().when(profileDetails).recordAccess(userId);

        service.recordLogin(userId);

        verify(profileDetails, times(2)).recordAccess(userId);
    }

    @Test
    void a_failure_recording_a_login_never_aborts_it() {
        UUID userId = UUID.randomUUID();
        doThrow(new IllegalStateException("db down")).when(profileDetails).recordAccess(userId);

        assertThatCode(() -> service.recordLogin(userId)).doesNotThrowAnyException();

        verify(profileDetails, times(1)).recordAccess(userId);
    }

    @Test
    void a_second_duplicate_key_failure_is_swallowed_too() {
        UUID userId = UUID.randomUUID();
        doThrow(new DataIntegrityViolationException("uq_user_profile_details_user"))
                .when(profileDetails).recordAccess(userId);

        assertThatCode(() -> service.recordLogin(userId)).doesNotThrowAnyException();

        verify(profileDetails, times(2)).recordAccess(userId);
    }
}
