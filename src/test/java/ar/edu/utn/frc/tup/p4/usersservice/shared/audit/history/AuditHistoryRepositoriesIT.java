package ar.edu.utn.frc.tup.p4.usersservice.shared.audit.history;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.EmailWhitelist;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.WhitelistRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.RequestStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.EmailWhitelistRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.WhitelistRequestRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.support.TransactionTemplate;

import java.lang.reflect.Method;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class AuditHistoryRepositoriesIT extends AbstractIntegrationTest {

    @Autowired UserRepository users;
    @Autowired EmailWhitelistRepository whitelist;
    @Autowired WhitelistRequestRepository whitelistRequests;
    @Autowired UserAuditRepository userHistory;
    @Autowired EmailWhitelistAuditRepository whitelistHistory;
    @Autowired WhitelistRequestAuditRepository requestHistory;
    @Autowired ServiceClientAuditRepository serviceClientHistory;
    @Autowired GitProviderLinkAuditRepository gitLinkHistory;
    @Autowired PasswordEncoder passwordEncoder;
    @Autowired TransactionTemplate transactions;

    @Test
    void user_history_exposes_the_previous_state_of_an_updated_user() {
        User user = users.saveAndFlush(User.create(
                "Audit", "History", uniqueEmail("user"),
                passwordEncoder.encode("password-value"), Role.PROFESSOR, "v1"));

        transactions.executeWithoutResult(status -> {
            User managed = users.findById(user.getId()).orElseThrow();
            managed.changeRole(Role.STUDENT);
            users.saveAndFlush(managed);
        });

        List<UserAudit> history = userHistory.findByEntityIdOrderByVersionAsc(user.getId());
        assertThat(history).hasSize(1);
        UserAudit snapshot = history.get(0);
        assertThat(snapshot.getEntityId()).isEqualTo(user.getId());
        assertThat(snapshot.getRole()).isEqualTo(Role.PROFESSOR);
        assertThat(snapshot.getEmail()).isEqualTo(user.getEmail());
        assertThat(snapshot.getLockVersion()).isZero();
        assertThat(snapshot.getVersion()).isNotNull();
    }

    @Test
    void user_history_preserves_the_previous_banner_reference() {
        User user = User.create("Banner", "History", uniqueEmail("banner"),
                passwordEncoder.encode("password-value"), Role.STUDENT, "v1");
        String previous = "banners/" + user.getId() + "/previous.webp";
        user.changeBanner(previous);
        users.saveAndFlush(user);

        transactions.executeWithoutResult(status -> {
            User managed = users.findById(user.getId()).orElseThrow();
            managed.changeBanner("banners/" + user.getId() + "/current.webp");
            users.saveAndFlush(managed);
        });

        List<UserAudit> history = userHistory.findByEntityIdOrderByVersionAsc(user.getId());
        assertThat(history).hasSize(1);
        assertThat(history.get(0).getBannerRef()).isEqualTo(previous);
    }

    @Test
    void whitelist_and_request_history_expose_the_previous_state() {
        UUID actor = UUID.randomUUID();
        EmailWhitelist entry = whitelist.saveAndFlush(
                EmailWhitelist.create(uniqueEmail("whitelist"), Role.PROFESSOR, actor));
        WhitelistRequest request = whitelistRequests.saveAndFlush(
                WhitelistRequest.create(uniqueEmail("request"), actor, "Course access",
                        Instant.parse("2030-01-01T00:00:00Z"), Instant.parse("2030-01-08T00:00:00Z")));

        transactions.executeWithoutResult(status -> {
            EmailWhitelist managedEntry = whitelist.findById(entry.getId()).orElseThrow();
            WhitelistRequest managedRequest =
                    whitelistRequests.findById(request.getId()).orElseThrow();
            managedEntry.remove();
            whitelist.saveAndFlush(managedEntry);
            managedRequest.approve(actor);
            whitelistRequests.saveAndFlush(managedRequest);
        });

        EmailWhitelistAudit entrySnapshot =
                whitelistHistory.findByEntityIdOrderByVersionAsc(entry.getId()).get(0);
        assertThat(entrySnapshot.getRole()).isEqualTo(Role.PROFESSOR);
        assertThat(entrySnapshot.getAddedBy()).isEqualTo(actor);
        assertThat(entrySnapshot.getDeletedAt()).isNull();

        WhitelistRequestAudit requestSnapshot =
                requestHistory.findByEntityIdOrderByVersionAsc(request.getId()).get(0);
        assertThat(requestSnapshot.getStatus()).isEqualTo(RequestStatus.PENDING);
        assertThat(requestSnapshot.getRequestedBy()).isEqualTo(actor);
    }

    @Test
    void every_audit_table_is_mapped_and_queryable() {
        assertThat(serviceClientHistory.count()).isNotNegative();
        assertThat(gitLinkHistory.count()).isNotNegative();
        assertThat(serviceClientHistory.count((root, query, builder) -> builder.conjunction()))
                .isEqualTo(serviceClientHistory.count());
    }

    @Test
    void history_repositories_expose_no_write_methods() {
        List<Class<?>> repositories = List.of(
                UserAuditRepository.class, EmailWhitelistAuditRepository.class,
                ServiceClientAuditRepository.class, WhitelistRequestAuditRepository.class,
                GitProviderLinkAuditRepository.class);

        for (Class<?> repository : repositories) {
            List<String> writers = Arrays.stream(repository.getMethods())
                    .map(Method::getName)
                    .filter(name -> name.startsWith("save") || name.startsWith("delete"))
                    .toList();
            assertThat(writers).as(repository.getSimpleName()).isEmpty();
        }
    }

    private String uniqueEmail(String prefix) {
        return prefix + "-" + UUID.randomUUID() + "@utn.edu.ar";
    }
}
