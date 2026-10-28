package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.EmailWhitelist;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.EmailWhitelistRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.RegistrationService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

class LegacyStaffRegistrationIT extends AbstractIntegrationTest {
    @Autowired RegistrationService registration;
    @Autowired EmailWhitelistRepository whitelist;
    @Autowired UserRepository users;

    @Test
    void legacyStaffRegistrationAndActivationCannotBypassInvitation() {
        String authorizedEmail = "legacy-authorized-" + UUID.randomUUID() + "@utn.edu.ar";
        String absentEmail = "legacy-absent-" + UUID.randomUUID() + "@utn.edu.ar";
        whitelist.saveAndFlush(EmailWhitelist.create(authorizedEmail, Role.PROFESSOR, UUID.randomUUID()));

        ApiException authorized = (ApiException) catchThrowable(() -> registration.registerProfessor("A", "B",
                authorizedEmail, "validpassword1", "v1"));
        ApiException absent = (ApiException) catchThrowable(() -> registration.registerProfessor("A", "B",
                absentEmail, "validpassword1", "v1"));
        assertThat(authorized).isNotNull();
        assertThat(absent).isNotNull();
        assertThat(authorized.getType()).isEqualTo(absent.getType());
        assertThat(authorized.getStatus()).isEqualTo(absent.getStatus());
        assertThat(users.findByOrganizationIdAndEmailAndDeletedAtIsNull(null, authorizedEmail)).isEmpty();
    }
}
