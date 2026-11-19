package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.config.KafkaTopicsProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.AccountEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.UserUpsertedPayload;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class UserUpsertedPublisherTest {

    private final AccountEventPublisher events = mock(AccountEventPublisher.class);
    private final KafkaTopicsProperties topics = mock(KafkaTopicsProperties.class);
    private final UserUpsertedPublisher publisher = new UserUpsertedPublisher(events, topics);

    private User account(Role role) {
        User user = User.create("Sofía", "Gómez", "upsert-" + UUID.randomUUID() + "@utn.edu.ar",
                "$2a$12$h", role, "v1");
        user.activate();
        return user;
    }

    @Test
    void publishesTheWholeCurrentStateKeyedByUserId() {
        when(topics.usersEvents()).thenReturn("users.events");
        User professor = account(Role.PROFESSOR);

        publisher.publish(professor);

        ArgumentCaptor<Object> payload = ArgumentCaptor.forClass(Object.class);
        verify(events).publish(eq("users.events"), eq(professor.getId().toString()), eq("USER_UPSERTED"),
                eq(1), eq("user"), eq(professor.getId()), payload.capture());
        assertThat(payload.getValue()).isEqualTo(new UserUpsertedPayload(professor.getId().toString(),
                "Sofía", "Gómez", "PROFESSOR", "ACTIVE"));
    }

    @Test
    void neverPublishesAnAdmin() {
        publisher.publish(account(Role.ADMIN));

        verify(events, never()).publish(anyString(), anyString(), anyString(), anyInt(), anyString(),
                any(UUID.class), any());
    }
}
