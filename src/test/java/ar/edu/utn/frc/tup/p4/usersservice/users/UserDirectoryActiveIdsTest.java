package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.users.dto.ActiveUserIdsPageResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.ActiveAccountRow;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.UserDirectoryService;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The active-ids page names the organization of every account, and a service may limit it to one. */
class UserDirectoryActiveIdsTest {

    private static final UUID TUP = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final UUID UBA = UUID.fromString("00000000-0000-4000-8000-0000000000b2");

    private final UserRepository users = mock(UserRepository.class);
    private final UserDirectoryService service = new UserDirectoryService(users);

    private static ActiveAccountRow row(UUID id, UUID organizationId) {
        return new ActiveAccountRow() {
            @Override
            public UUID getId() {
                return id;
            }

            @Override
            public UUID getOrganizationId() {
                return organizationId;
            }
        };
    }

    @Test
    void without_an_organization_every_account_is_listed_with_its_organization() {
        UUID tupUser = UUID.randomUUID();
        UUID ubaUser = UUID.randomUUID();
        UUID platformUser = UUID.randomUUID();
        when(users.findActiveAccounts(any(Pageable.class))).thenReturn(new PageImpl<>(
                List.of(row(tupUser, TUP), row(ubaUser, UBA), row(platformUser, null)), PageRequest.of(0, 100), 3));

        ActiveUserIdsPageResponse page = service.activeIds(0, 100, null);

        assertThat(page.content()).containsExactly(tupUser.toString(), ubaUser.toString(), platformUser.toString());
        assertThat(page.items()).containsExactly(
                new ActiveUserIdsPageResponse.Item(tupUser.toString(), TUP.toString()),
                new ActiveUserIdsPageResponse.Item(ubaUser.toString(), UBA.toString()),
                new ActiveUserIdsPageResponse.Item(platformUser.toString(), null));
        assertThat(page.totalElements()).isEqualTo(3);
        verify(users, never()).findActiveAccountsByOrganizationId(any(), any());
    }

    @Test
    void an_asserted_organization_limits_the_page_to_its_accounts() {
        UUID ubaUser = UUID.randomUUID();
        when(users.findActiveAccountsByOrganizationId(any(UUID.class), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(row(ubaUser, UBA)), PageRequest.of(0, 100), 1));

        ActiveUserIdsPageResponse page = service.activeIds(0, 100, UBA);

        assertThat(page.content()).containsExactly(ubaUser.toString());
        verify(users).findActiveAccountsByOrganizationId(UBA, PageRequest.of(0, 100));
        verify(users, never()).findActiveAccounts(any());
    }
}
