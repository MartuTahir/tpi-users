package ar.edu.utn.frc.tup.p4.usersservice.auth;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.DeliveryChannel;
import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.LoginResult;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.AuthService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.TrustedDeviceTransport;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ClientContext;
import ar.edu.utn.frc.tup.p4.usersservice.support.FakeGoogleVerifier;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A Google challenge never sends its code to the Gmail that signed in, for as long as the challenge
 * lives. The lifetime is short here on purpose: asking for the code again renews the challenge, and the
 * mark that says "Google opened it" has to be renewed with it, or it would expire first and the Gmail
 * would become a valid destination again.
 */
@Import(FakeGoogleVerifier.Config.class)
@TestPropertySource(properties = "users.otp.two-factor-ttl=PT4S")
class GoogleChallengeMarkIT extends AbstractIntegrationTest {

    private static final long HALF_TTL_MS = 2500;

    @Autowired AuthService auth;
    @Autowired UserRepository users;

    @Test
    void theGmailStaysRefusedAfterTheFirstLifetimeWhenTheChallengeWasRenewed() throws Exception {
        String sub = "sub-" + UUID.randomUUID();
        String gmail = "box-" + UUID.randomUUID() + "@gmail.com";
        User user = User.create("Ana", "Perez", "gl-mark-" + UUID.randomUUID() + "@utn.edu.ar", "hash",
                Role.STUDENT, "v1");
        user.forceStatusForTest(AccountStatus.ACTIVE);
        user.linkGoogle(sub, gmail);
        users.saveAndFlush(user);

        LoginResult result = auth.loginWithGoogle(FakeGoogleVerifier.credential(sub, gmail), ClientContext.NONE,
                null, TrustedDeviceTransport.NONE);
        String challengeId = ((LoginResult.Challenge) result).response().challengeId();
        assertThat(((LoginResult.Challenge) result).response().alternateAvailable()).isFalse();
        assertGmailRefused(challengeId);

        // Half of the lifetime later the institutional mailbox is asked again: that renews the challenge.
        Thread.sleep(HALF_TTL_MS);
        assertThat(auth.sendAlternateCode(challengeId, DeliveryChannel.INSTITUTIONAL, null).channel())
                .isEqualTo(DeliveryChannel.INSTITUTIONAL);

        // Another half later the first lifetime is over and the renewed one is not: the Gmail is still refused.
        Thread.sleep(HALF_TTL_MS);
        assertGmailRefused(challengeId);
    }

    private void assertGmailRefused(String challengeId) {
        assertThatThrownBy(() -> auth.sendAlternateCode(challengeId, DeliveryChannel.SECONDARY, null))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getCode()).isEqualTo(ApiException.invalidCode().getCode()));
    }
}
