package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.UserListItemResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.ProfileImageStorage;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.UserCollectionService;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.UserService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.util.LinkedMultiValueMap;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;

/** Both directory endpoints carry the presigned avatar URL, and only for accounts that have a photo. */
class UserDirectoryAvatarIT extends AbstractIntegrationTest {

    private static final UUID TUP_ID = UUID.fromString("00000000-0000-4000-8000-000000000001");

    @Autowired ar.edu.utn.frc.tup.p4.usersservice.users.permissions.FactoryPackSeeder packSeeder;
    @Autowired ar.edu.utn.frc.tup.p4.usersservice.users.permissions.InitialPackAssignment initialPacks;
    /** Shared by the three e-mails so the paged listing, which the whole suite fills, can be narrowed to them. */
    private final String tag = UUID.randomUUID().toString();

    @Autowired UserService users;
    @Autowired UserCollectionService collections;
    @Autowired UserRepository repo;
    @Autowired PasswordEncoder encoder;
    @MockitoSpyBean ProfileImageStorage images;

    @Test
    void the_legacy_and_the_paged_directory_return_the_avatar_url_of_accounts_with_a_photo() {
        User admin = repo.saveAndFlush(User.createAdminForOrganization(TUP_ID, "Ad", "Min", mail("avatar-admin"),
                encoder.encode("validpassword1"), "v1"));
        // The directory is decided by the effective permissions, which come from the pack of the role.
        packSeeder.seed();
        initialPacks.forRole(admin.getId(), Role.ADMIN);
        User withPhoto = student(mail("avatar-with"));
        String ref = "avatars/" + withPhoto.getId() + "/a.png";
        withPhoto.changeAvatar(ref);
        repo.saveAndFlush(withPhoto);
        User withoutPhoto = student(mail("avatar-without"));
        doReturn("https://storage/avatar").when(images).readUrl(ref);

        List<UserListItemResponse> legacy = users.list(admin.getId());
        List<UserListItemResponse> paged = collections.list(admin.getId(), new LinkedMultiValueMap<>(java.util.Map.of("q", List.of(tag)))).content();

        for (List<UserListItemResponse> rows : List.of(legacy, paged)) {
            assertThat(urlOf(rows, withPhoto)).isEqualTo("https://storage/avatar");
            assertThat(urlOf(rows, withoutPhoto)).isNull();
        }
    }

    private static String urlOf(List<UserListItemResponse> rows, User account) {
        return rows.stream().filter(row -> row.id().equals(account.getId().toString()))
                .findFirst().orElseThrow().avatarUrl();
    }

    private User student(String email) {
        return repo.saveAndFlush(User.createForOrganization(TUP_ID, "First", "Last", email,
                encoder.encode("validpassword1"), Role.STUDENT, "v1"));
    }

    private String mail(String prefix) {
        return prefix + "-" + tag + "-" + UUID.randomUUID() + "@utn.edu.ar";
    }
}
