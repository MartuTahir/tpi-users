package ar.edu.utn.frc.tup.p4.usersservice.dev;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.boot.context.properties.bind.Name;

/**
 * Test-only seed values, all optional and empty by default.
 *
 * @param professorEmail professor account email
 * @param professorPassword professor account password
 * @param studentEmail student account email
 * @param studentPassword student account password
 * @param studentLegajo student file number
 */
@ConfigurationProperties(prefix = "users.dev.seed")
@SuppressWarnings("PMD.CommentSize")
public record DevSeedProperties(
        @DefaultValue("") @Name("professor-email") String professorEmail,
        @DefaultValue("") @Name("professor-password") String professorPassword,
        @DefaultValue("") @Name("student-email") String studentEmail,
        @DefaultValue("") @Name("student-password") String studentPassword,
        @DefaultValue("") @Name("student-legajo") String studentLegajo) {
}
