package ar.edu.utn.frc.tup.p4.usersservice.auth;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.PasswordService;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.UserService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Issue #101 - {@code /me} exposes the instant of the last password change. */
@Import(TestResetSpy.Config.class)
class PasswordChangedAtIT extends AbstractIntegrationTest {

    private static final UUID ORGANIZATION_ID = UUID.fromString("00000000-0000-4000-8000-000000000001");

    @Autowired ar.edu.utn.frc.tup.p4.usersservice.users.permissions.FactoryPackSeeder packSeeder;
    @Autowired ar.edu.utn.frc.tup.p4.usersservice.users.permissions.InitialPackAssignment initialPacks;

    /** Gives the saved account the factory pack of its role, as account creation does. */
    private User withPack(User saved) {
        packSeeder.seed();
        initialPacks.forRole(saved.getId(), saved.getRole());
        return saved;
    }

    private static final String SUF = "-" + UUID.randomUUID() + "@utn.edu.ar";
    private static final String WIRE_NAME = "password_changed_at";
    /** The service-caller legajo flag of {@code profile(...)}: irrelevant to these tests. */
    private static final boolean NO_SERVICE_LEGAJO = false;

    @Autowired PasswordService passwords;
    @Autowired UserService users;
    @Autowired UserRepository repo;
    @Autowired PasswordEncoder encoder;
    @Autowired TestResetSpy spy;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper mapper;

    private User createUser(String email, Role role) {
        User user = User.create("Ana", "P", email, encoder.encode("validpassword1"), role, "v1");
        user.forceStatusForTest(AccountStatus.ACTIVE);
        return withPack(repo.saveAndFlush(user));
    }

    private User createOrganizationUser(String email, Role role) {
        User user = User.createForOrganization(ORGANIZATION_ID, "Ana", "P", email,
                encoder.encode("validpassword1"), role, "v1");
        user.forceStatusForTest(AccountStatus.ACTIVE);
        return withPack(repo.saveAndFlush(user));
    }

    @Test
    void an_account_that_never_changed_its_password_reports_null() {
        User user = createUser("never" + SUF, Role.STUDENT);

        assertThat(users.me(user.getId()).passwordChangedAt()).isNull();
    }

    @Test
    void a_user_initiated_change_stamps_the_date() {
        User user = createUser("change" + SUF, Role.STUDENT);
        Instant before = Instant.now().minusSeconds(1);

        passwords.change(user.getId(), "validpassword1", "newvalidpassword1");

        assertThat(users.me(user.getId()).passwordChangedAt())
                .isAfterOrEqualTo(before).isBeforeOrEqualTo(Instant.now());
    }

    @Test
    void the_forced_first_change_stamps_the_date_and_clears_the_flag() {
        User admin = User.createAdminForOrganization(ORGANIZATION_ID, "Root", "Admin", "forced" + SUF,
                encoder.encode("validpassword1"), "v1");
        withPack(repo.saveAndFlush(admin));
        assertThat(admin.mustChangePassword()).isTrue();
        Instant before = Instant.now().minusSeconds(1);

        passwords.change(admin.getId(), "validpassword1", "newvalidpassword1");

        assertThat(users.me(admin.getId()).passwordChangedAt()).isAfterOrEqualTo(before);
        assertThat(users.me(admin.getId()).mustChangePassword()).isFalse();
    }

    @Test
    void a_reset_stamps_the_date() {
        User user = createUser("reset" + SUF, Role.STUDENT);
        Instant before = Instant.now().minusSeconds(1);

        passwords.requestReset("reset" + SUF);
        passwords.confirmReset(spy.lastToken(), "newvalidpassword1");

        assertThat(users.me(user.getId()).passwordChangedAt())
                .isAfterOrEqualTo(before).isBeforeOrEqualTo(Instant.now());
    }

    @Test
    void a_reset_with_an_unknown_token_leaves_the_date_null() {
        User user = createUser("badtoken" + SUF, Role.STUDENT);

        assertThatThrownBy(() -> passwords.confirmReset("not-a-real-token", "newvalidpassword1"))
                .isInstanceOf(ApiException.class);

        assertThat(users.me(user.getId()).passwordChangedAt()).isNull();
    }

    @Test
    void a_reset_that_violates_the_password_policy_leaves_the_date_null() {
        User user = createUser("policy" + SUF, Role.STUDENT);
        passwords.requestReset("policy" + SUF);

        assertThatThrownBy(() -> passwords.confirmReset(spy.lastToken(), "short"))
                .isInstanceOf(ApiException.class);

        assertThat(users.me(user.getId()).passwordChangedAt()).isNull();
    }

    @Test
    void a_change_with_the_wrong_current_password_leaves_the_date_null() {
        User user = createUser("wrongcur" + SUF, Role.STUDENT);

        assertThatThrownBy(() -> passwords.change(user.getId(), "not-the-password", "newvalidpassword1"))
                .isInstanceOf(ApiException.class);

        assertThat(users.me(user.getId()).passwordChangedAt()).isNull();
    }

    @Test
    void the_wire_name_is_snake_case() {
        User user = createUser("wire" + SUF, Role.STUDENT);
        passwords.change(user.getId(), "validpassword1", "newvalidpassword1");

        JsonNode json = mapper.valueToTree(users.me(user.getId()));

        assertThat(json.has(WIRE_NAME)).isTrue();
        assertThat(json.has("passwordChangedAt")).isFalse();
    }

    @Test
    void the_public_profile_never_exposes_it_not_even_to_an_admin() {
        User admin = createOrganizationUser("admin" + SUF, Role.ADMIN);
        User target = createOrganizationUser("target" + SUF, Role.STUDENT);
        passwords.change(target.getId(), "validpassword1", "newvalidpassword1");

        JsonNode json = mapper.valueToTree(users.profile(admin.getId(), target.getId(), NO_SERVICE_LEGAJO));

        assertThat(json.has(WIRE_NAME)).isFalse();
        assertThat(json.has("passwordChangedAt")).isFalse();
    }

    @Test
    void the_audit_snapshot_keeps_the_previous_date() {
        User user = createUser("audit" + SUF, Role.STUDENT);
        passwords.change(user.getId(), "validpassword1", "newvalidpassword1");
        // Read through the same JDBC path as the snapshot below, so the
        // comparison never depends on the session or JVM time zone.
        LocalDateTime afterFirstChange = jdbc.queryForObject(
                "SELECT password_changed_at FROM users WHERE id = ?",
                LocalDateTime.class, user.getId().toString());

        passwords.change(user.getId(), "newvalidpassword1", "anothervalidpassword2");

        // The snapshot is taken right before each update, so the newest one
        // holds the state the first change left behind.
        List<LocalDateTime> snapshots = jdbc.queryForList(
                "SELECT password_changed_at FROM users_audit WHERE id = ? ORDER BY version",
                LocalDateTime.class, user.getId().toString());
        assertThat(snapshots).isNotEmpty();
        assertThat(snapshots.get(snapshots.size() - 1)).isEqualTo(afterFirstChange);
    }
}
