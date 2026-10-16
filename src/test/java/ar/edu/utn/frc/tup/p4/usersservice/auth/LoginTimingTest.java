package ar.edu.utn.frc.tup.p4.usersservice.auth;

import ar.edu.utn.frc.tup.p4.usersservice.shared.events.GoogleAccountEvents;
import ar.edu.utn.frc.tup.p4.usersservice.users.SecondaryEmailDomainPolicy;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.CredentialService;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.LoginHistoryService;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.UserProfileDetailsService;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.impl.CredentialServiceImpl;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.impl.CredentialRepositories;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.UniformCostPasswordVerifier;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * HU #3921 - timing regression coverage for login account enumeration.
 * Measures the credential branch directly: HTTP, rate limiting and error
 * mapping are shared by both requests and would only add unrelated noise.
 */
class LoginTimingTest {

    /** BCrypt cost high enough to dominate scheduler and mocking overhead. */
    private static final int BCRYPT_COST = 6;

    /** Calls discarded before measuring so JIT and class loading do not skew the sample. */
    private static final int WARMUP_SAMPLES = 4;

    /** Odd count gives the sample a single, unambiguous median. */
    private static final int MEASURED_SAMPLES = 15;

    /** Maximum allowed gap between the two median verification times. */
    private static final double MAX_MEDIAN_DIFFERENCE = 0.35;

    /** Password used for both rejected login paths. */
    private static final String REJECTED_PASSWORD = "somethingelse1234";

    /** Existing account exercised with the wrong password. */
    private static final String EXISTING_EMAIL = "existing@utn.edu.ar";

    /** Address absent from the repository. */
    private static final String UNKNOWN_EMAIL = "unknown@utn.edu.ar";

    @Test
    void unknown_account_and_wrong_password_have_indistinguishable_median_cost() {
        PasswordEncoder encoder = new BCryptPasswordEncoder(BCRYPT_COST);
        UserRepository repository = repositoryWithOneActiveUser(encoder);
        CredentialService credentials = new CredentialServiceImpl(
                new CredentialRepositories(repository, mock(OrganizationRepository.class)),
                encoder,
                new UniformCostPasswordVerifier(encoder),
                mock(UserProfileDetailsService.class),
                mock(LoginHistoryService.class),
                mock(SecondaryEmailDomainPolicy.class),
                mock(GoogleAccountEvents.class));

        warmUp(credentials);

        List<Long> wrongPasswordSamples = new ArrayList<>(MEASURED_SAMPLES);
        List<Long> unknownAccountSamples = new ArrayList<>(MEASURED_SAMPLES);
        for (int sample = 0; sample < MEASURED_SAMPLES; sample++) {
            // Alternate the order so CPU drift cannot consistently favour one path.
            if (sample % 2 == 0) {
                wrongPasswordSamples.add(measureRejectedLogin(credentials, EXISTING_EMAIL));
                unknownAccountSamples.add(measureRejectedLogin(credentials, UNKNOWN_EMAIL));
            } else {
                unknownAccountSamples.add(measureRejectedLogin(credentials, UNKNOWN_EMAIL));
                wrongPasswordSamples.add(measureRejectedLogin(credentials, EXISTING_EMAIL));
            }
        }

        long wrongPasswordMedian = median(wrongPasswordSamples);
        long unknownAccountMedian = median(unknownAccountSamples);
        double relativeDifference = Math.abs(wrongPasswordMedian - unknownAccountMedian)
                / (double) Math.max(wrongPasswordMedian, unknownAccountMedian);

        assertThat(relativeDifference)
                .as("median timing gap (wrong password: %d ns, unknown account: %d ns)",
                        wrongPasswordMedian, unknownAccountMedian)
                .isLessThanOrEqualTo(MAX_MEDIAN_DIFFERENCE);
    }

    private UserRepository repositoryWithOneActiveUser(PasswordEncoder encoder) {
        User user = User.create("Ana", "Perez", EXISTING_EMAIL,
                encoder.encode("validpassword1"), Role.STUDENT, "v1");
        user.forceStatusForTest(AccountStatus.ACTIVE);

        UserRepository repository = mock(UserRepository.class);
        when(repository.findByOrganizationIdAndEmailAndDeletedAtIsNull(null, EXISTING_EMAIL))
                .thenReturn(Optional.of(user));
        when(repository.findByOrganizationIdAndEmailAndDeletedAtIsNull(null, UNKNOWN_EMAIL))
                .thenReturn(Optional.empty());
        return repository;
    }

    private void warmUp(CredentialService credentials) {
        for (int sample = 0; sample < WARMUP_SAMPLES; sample++) {
            measureRejectedLogin(credentials, EXISTING_EMAIL);
            measureRejectedLogin(credentials, UNKNOWN_EMAIL);
        }
    }

    private long measureRejectedLogin(CredentialService credentials, String email) {
        long startedAt = System.nanoTime();
        CredentialService.VerifiedCredentials result =
                credentials.verifyCredentials(email, REJECTED_PASSWORD, null);
        long elapsed = System.nanoTime() - startedAt;
        assertThat(result).isNull();
        return elapsed;
    }

    private long median(List<Long> samples) {
        List<Long> ordered = new ArrayList<>(samples);
        Collections.sort(ordered);
        return ordered.get(ordered.size() / 2);
    }
}
