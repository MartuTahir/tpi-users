package ar.edu.utn.frc.tup.p4.usersservice.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.Name;

import java.time.Duration;

/**
 * Outbound calls to Courses, always through the gateway.
 *
 * @param baseUrl the gateway base URL
 * @param rosterMembershipPath the roster-membership endpoint path
 * @param audience the destination service named in the token
 * @param scope the scope the roster lookup needs
 * @param timeout connect and read timeout for one call
 */
// 5 components need 5 @param tags; the 6-line Javadoc cap cannot fit them.
@SuppressWarnings("PMD.CommentSize")
@ConfigurationProperties(prefix = "users.courses")
public record CourseClientProperties(
        @Name("base-url") String baseUrl,
        @Name("roster-membership-path") String rosterMembershipPath,
        String audience,
        String scope,
        Duration timeout) {
}
