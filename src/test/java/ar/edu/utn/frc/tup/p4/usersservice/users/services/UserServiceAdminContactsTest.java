package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.users.dto.AdminContactResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The staff chat's administrator contacts: what is asked and what is returned. */
@ExtendWith(MockitoExtension.class)
class UserServiceAdminContactsTest {

    @Mock UserRepository repo;
    @InjectMocks UserService service;

    private User admin(String first, String last) {
        return User.create(first, last, "contact-" + UUID.randomUUID() + "@utn.edu.ar", "$2a$12$h",
                Role.ADMIN, "v1");
    }

    @Test
    void passes_the_caller_to_the_query_and_keeps_its_order() {
        UUID caller = UUID.randomUUID();
        UUID organization = UUID.randomUUID();
        User ana = admin("Ana", "Alfa");
        User bea = admin("Bea", "Zeta");
        when(repo.adminContacts(caller, organization)).thenReturn(List.of(ana, bea));

        List<AdminContactResponse> contacts = service.adminContacts(caller, organization);

        verify(repo).adminContacts(caller, organization);
        assertThat(contacts).extracting(AdminContactResponse::id)
                .containsExactly(ana.getId().toString(), bea.getId().toString());
    }

    @Test
    void maps_only_id_and_names() {
        UUID caller = UUID.randomUUID();
        UUID organization = UUID.randomUUID();
        User ana = admin("Ana Maria", "Alfa Beta");
        when(repo.adminContacts(caller, organization)).thenReturn(List.of(ana));

        assertThat(service.adminContacts(caller, organization)).containsExactly(
                new AdminContactResponse(ana.getId().toString(), "Ana Maria", "Alfa Beta"));
    }

    @Test
    void an_empty_result_is_an_empty_list() {
        UUID caller = UUID.randomUUID();
        UUID organization = UUID.randomUUID();
        when(repo.adminContacts(caller, organization)).thenReturn(List.of());

        assertThat(service.adminContacts(caller, organization)).isEmpty();
    }
}
