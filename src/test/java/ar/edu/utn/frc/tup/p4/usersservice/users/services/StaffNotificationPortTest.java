package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import org.junit.jupiter.api.Test;

import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

class StaffNotificationPortTest {
    @Test
    void exposesTheFrozenRequestAndInvitationOperations() {
        assertThat(java.util.Arrays.stream(StaffNotificationPort.class.getDeclaredMethods())
                .map(java.lang.reflect.Method::getName).collect(Collectors.toSet()))
                .isEqualTo(Set.of("requestSubmitted", "requestResolved", "staffInvitationIssued"));
    }
}
