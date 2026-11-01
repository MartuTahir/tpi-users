package ar.edu.utn.frc.tup.p4.usersservice.auth;

import ar.edu.utn.frc.tup.p4.usersservice.config.KafkaTopicsProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.AccountEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.EmailType;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.NotificationEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.NotificationEventWire;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.OrganizationLogoUrls;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

import java.util.Map;
import java.util.UUID;

/**
 * Decorates the real publisher to capture the reset link token. It never logs
 * it: it only keeps it in memory for the assert. The real e-mail still travels
 * the same production path.
 *
 * <p>Captures ONLY {@code EmailType.RESET_PASSWORD}. The activation token
 * travels the same mechanism but belongs to another lot (U17 has its own
 * {@code TestActivationSpy}): this spy does not branch to serve it.
 */
public class TestResetSpy extends NotificationEventPublisher {

    private volatile String lastLink;

    public TestResetSpy(AccountEventPublisher outbox, KafkaTopicsProperties topics, NotificationEventWire wire,
                        OrganizationRepository organizations, OrganizationLogoUrls logoUrls) {
        super(outbox, topics, wire, organizations, logoUrls);
    }

    @Override
    public UUID send(EmailType type, UUID userId, String to, Map<String, Object> variables) {
        if (type == EmailType.RESET_PASSWORD) {
            this.lastLink = (String) variables.get("enlace");
        }
        return super.send(type, userId, to, variables);
    }

    /** The token inside the captured link, or null if nothing was captured yet. */
    public String lastToken() {
        return lastLink == null ? null : lastLink.substring(lastLink.indexOf("token=") + 6);
    }

    /**
     * ONE single registration: TestResetSpy is a subtype of
     * NotificationEventPublisher, and here it registers itself as @Primary so
     * PasswordService receives IT instead of the real publisher. If it also
     * registered with @Component there would be two instances and the spy
     * would capture links from one nobody uses.
     */
    @TestConfiguration
    public static class Config {
        @Bean @Primary
        TestResetSpy spy(AccountEventPublisher outbox, KafkaTopicsProperties topics, NotificationEventWire wire,
                         OrganizationRepository organizations, OrganizationLogoUrls logoUrls) {
            return new TestResetSpy(outbox, topics, wire, organizations, logoUrls);
        }
    }
}
