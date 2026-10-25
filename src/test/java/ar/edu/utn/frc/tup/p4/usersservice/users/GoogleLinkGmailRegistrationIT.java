package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.support.FakeGoogleVerifier;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.GoogleLinkResult;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.GoogleLinkService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Gmail may self-register (it is in the registration list) and must still be a
 * valid Google address: the backup rule has its own institutional list.
 */
@Import(FakeGoogleVerifier.Config.class)
@TestPropertySource(properties = "users.registration.allowed-domains=utn.edu.ar,gmail.com")
class GoogleLinkGmailRegistrationIT extends AbstractIntegrationTest {

    @Autowired GoogleLinkService google;
    @Autowired UserRepository users;

    @Test
    void aGmailAddressLinksEvenWhenGmailIsAllowedToRegister() {
        User user = User.create("Ana", "Perez", "gr-" + UUID.randomUUID() + "@utn.edu.ar", "hash",
                Role.STUDENT, "v1");
        user.forceStatusForTest(AccountStatus.ACTIVE);
        user = users.saveAndFlush(user);

        var response = google.request(user.getId(),
                FakeGoogleVerifier.credential("sub-" + UUID.randomUUID(), "box-" + UUID.randomUUID() + "@gmail.com"),
                false);

        assertThat(response.result()).isEqualTo(GoogleLinkResult.CODE_REQUIRED);
    }
}
