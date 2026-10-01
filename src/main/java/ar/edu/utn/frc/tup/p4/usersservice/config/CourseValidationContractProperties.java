package ar.edu.utn.frc.tup.p4.usersservice.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.Name;

import java.util.Set;

/**
 * Configurable contract for course-validation events consumed from Courses.
 *
 * @param eventType the expected event type
 * @param eventVersion the expected event version
 * @param producer the expected producer name
 * @param enablingResults the result values that activate the account
 * @param payload the names of the payload fields
 */
// 5 components need 5 @param tags; the 6-line Javadoc cap cannot fit them.
@SuppressWarnings("PMD.CommentSize")
@ConfigurationProperties(prefix = "users.kafka.course-validation")
public record CourseValidationContractProperties(
        @Name("event-type") String eventType,
        @Name("event-version") int eventVersion,
        String producer,
        @Name("enabling-results") Set<String> enablingResults,
        PayloadFields payload) {

    /**
     * Field names inside the event payload.
     *
     * @param userId the field holding the user id
     * @param result the field holding the validation result
     * @param courseId the field holding the course id
     */
    public record PayloadFields(
            @Name("user-id") String userId,
            String result,
            @Name("course-id") String courseId) {
    }
}
