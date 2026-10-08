package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.LastLoginProjection;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.EmailWhitelist;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.LoginHistory;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.UserProfileDetails;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.EmailWhitelistRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.LoginHistoryRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserProfileDetailsRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Task 1 repository lookups for the batch roster endpoint: active_email index
 * lookups on users and email_whitelist, and the last login read from profile details.
 */
class UserBatchRepositoryIT extends AbstractIntegrationTest {

    @Autowired
    private UserRepository users;

    @Autowired
    private EmailWhitelistRepository whitelist;

    @Autowired
    private LoginHistoryRepository loginHistory;

    @Autowired
    private UserProfileDetailsRepository profileDetails;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void findByActiveEmailIn_returns_only_active_users_case_insensitively() {
        String suffix = "-" + UUID.randomUUID() + "@utn.edu.ar";
        String activeEmail = "active" + suffix;
        String deletedEmail = "deleted" + suffix;
        String missingEmail = "missing" + suffix;

        User active = users.saveAndFlush(
                User.create("Ana", "Pérez", activeEmail, "$2a$12$h", Role.STUDENT, "v1"));
        User deleted = users.saveAndFlush(
                User.create("Beto", "Gómez", deletedEmail, "$2a$12$h", Role.PROFESSOR, "v1"));
        deleted.deactivate();
        users.saveAndFlush(deleted);

        List<User> found = users.findByActiveEmailIn(
                List.of(activeEmail.toUpperCase(Locale.ROOT), deletedEmail, missingEmail));

        assertThat(found)
                .extracting(User::getId)
                .containsExactly(active.getId());
    }

    @Test
    void findActiveEmailsIn_returns_only_active_whitelist_emails() {
        String suffix = "-" + UUID.randomUUID() + "@utn.edu.ar";
        String activeEmail = "invited" + suffix;
        String removedEmail = "removed" + suffix;
        String missingEmail = "unknown" + suffix;
        UUID adminId = UUID.randomUUID();

        whitelist.saveAndFlush(EmailWhitelist.create(activeEmail, Role.STUDENT, adminId));
        EmailWhitelist removed = whitelist.saveAndFlush(
                EmailWhitelist.create(removedEmail, Role.PROFESSOR, adminId));
        removed.remove();
        whitelist.saveAndFlush(removed);

        List<String> found = whitelist.findActiveEmailsIn(
                List.of(activeEmail.toUpperCase(Locale.ROOT), removedEmail, missingEmail));

        assertThat(found).containsExactly(activeEmail);
    }

    @Test
    void findLastLoginByUserIds_reads_last_access_of_active_profile_details_not_login_history() {
        String suffix = "-" + UUID.randomUUID() + "@utn.edu.ar";
        User withAccess = users.saveAndFlush(
                User.create("Ana", "Uno", "access" + suffix, "$2a$12$h", Role.STUDENT, "v1"));
        User withoutDetails = users.saveAndFlush(
                User.create("Beto", "Dos", "nodetails" + suffix, "$2a$12$h", Role.STUDENT, "v1"));
        User neverAccessed = users.saveAndFlush(
                User.create("Carla", "Tres", "never" + suffix, "$2a$12$h", Role.STUDENT, "v1"));
        User deletedDetails = users.saveAndFlush(
                User.create("Dani", "Cuatro", "deleteddetails" + suffix, "$2a$12$h", Role.STUDENT, "v1"));

        Instant lastAccess = Instant.parse("2026-10-05T20:15:30Z");
        lastAccessAt(withAccess.getId(), lastAccess);
        profileDetails.saveAndFlush(UserProfileDetails.create(neverAccessed.getId()));
        lastAccessAt(deletedDetails.getId(), lastAccess);
        jdbc.update("update user_profile_details set deleted_at = UTC_TIMESTAMP(6) where user_id = ?",
                deletedDetails.getId().toString());
        // A newer history row must not win: the history is purged on a retention
        // window (#131), so it is no longer the source of the last login.
        loginHistory.saveAndFlush(LoginHistory.create(withAccess.getId(),
                Instant.parse("2026-10-06T22:00:00Z"), "203.0.113.1", "UA", "AR", "Cordoba"));

        List<LastLoginProjection> rows = profileDetails.findLastLoginByUserIds(List.of(
                withAccess.getId(), withoutDetails.getId(), neverAccessed.getId(), deletedDetails.getId()));

        Map<UUID, Instant> byUser = rows.stream()
                .collect(Collectors.toMap(
                        LastLoginProjection::getUserId,
                        LastLoginProjection::getLastLoginAt));

        assertThat(byUser)
                .containsOnlyKeys(withAccess.getId())
                .containsEntry(withAccess.getId(), lastAccess);
    }

    private void lastAccessAt(UUID userId, Instant at) {
        UserProfileDetails details = UserProfileDetails.create(userId);
        ReflectionTestUtils.setField(details, "firstAccessAt", at);
        ReflectionTestUtils.setField(details, "lastAccessAt", at);
        ReflectionTestUtils.setField(details, "updatedAt", at);
        profileDetails.saveAndFlush(details);
    }
}
