package ar.edu.utn.frc.tup.p4.usersservice.privacy;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.TestOtpSpy;
import ar.edu.utn.frc.tup.p4.usersservice.auth.twofactor.SecondFactorProvider;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.audit.PrivacyScope;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.security.PrivacyStrongConfirmation;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.security.PrivacyStrongConfirmation.Confirmation;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.support.FakeBackoffice;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The strong confirmation with the real second factor: an account without an authenticator app confirms with
 * the code that the login challenge (also the one forced with {@code force_challenge}) sends to its mailbox,
 * in an organization and in the platform. Nothing here is mocked.
 */
@Import({TestOtpSpy.Config.class, FakeBackoffice.Config.class})
class PrivacyEmailCodeConfirmationIT extends AbstractIntegrationTest {

    private static final String PASSWORD = "validpassword1";

    @Autowired PrivacyStrongConfirmation strong;
    @Autowired SecondFactorProvider secondFactor;
    @Autowired TestOtpSpy otpSpy;
    @Autowired UserRepository repo;
    @Autowired OrganizationRepository organizations;
    @Autowired PasswordEncoder encoder;

    private User organizationPerson(Organization org) {
        User user = User.createForOrganization(org.getId(), "Ana", "Perez",
                "email-code-" + UUID.randomUUID() + "@utn.edu.ar", encoder.encode(PASSWORD), Role.STUDENT, "v1");
        user.forceStatusForTest(AccountStatus.ACTIVE);
        return repo.saveAndFlush(user);
    }

    private User platformAccount() {
        User user = User.create("Plat", "Form", "email-code-" + UUID.randomUUID() + "@utn.edu.ar",
                encoder.encode(PASSWORD), Role.ADMIN, "v1");
        user.forceStatusForTest(AccountStatus.ACTIVE);
        return repo.saveAndFlush(user);
    }

    private Confirmation challengeOf(User user) {
        secondFactor.generateChallenge(user.getId(), user.getEmail(), user.getFirstNames());
        return new Confirmation(PASSWORD, otpSpy.lastCode(), null);
    }

    @Test
    void an_organization_account_without_totp_confirms_with_the_code_of_the_login_challenge() {
        Organization org = organizations.save(Organization.create("ec" + UUID.randomUUID().toString().substring(0, 8),
                "Email code"));
        User person = organizationPerson(org);
        Confirmation confirmation = challengeOf(person);

        assertThatCode(() -> strong.require(person.getId(), org.getId().toString(), confirmation, null))
                .doesNotThrowAnyException();
        assertThatThrownBy(() -> strong.require(person.getId(), org.getId().toString(), confirmation, null))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void a_platform_account_without_totp_confirms_the_same_way() {
        User account = platformAccount();
        Confirmation confirmation = challengeOf(account);

        assertThatCode(() -> strong.require(account.getId(), PrivacyScope.PLATFORM, confirmation, null))
                .doesNotThrowAnyException();
    }

    @Test
    void a_made_up_code_or_a_wrong_password_is_refused() {
        Organization org = organizations.save(Organization.create("ec" + UUID.randomUUID().toString().substring(0, 8),
                "Email code"));
        User person = organizationPerson(org);
        Confirmation real = challengeOf(person);

        assertThatThrownBy(() -> strong.require(person.getId(), org.getId().toString(),
                new Confirmation(PASSWORD, "000000".equals(real.twoFactorCode()) ? "111111" : "000000", null), null))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> strong.require(person.getId(), org.getId().toString(),
                new Confirmation("not-the-password", real.twoFactorCode(), null), null))
                .isInstanceOf(ApiException.class);
    }
}
