package ar.edu.utn.frc.tup.p4.usersservice.config;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class CourseOriginPropertiesTest {

    private static final UUID TUP_ID = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final UUID OTHER_ORG_ID = UUID.fromString("00000000-0000-4000-8000-000000000002");

    @Test
    void missing_Courses_origin_uses_the_temporary_source_only_for_the_same_requested_organization() {
        CourseOriginProperties properties = new CourseOriginProperties(TUP_ID);

        assertThat(properties.resolveRequest(null, TUP_ID)).isEqualTo(TUP_ID);
        assertThat(properties.resolveRequest(null, OTHER_ORG_ID)).isNull();
    }

    @Test
    void an_explicit_Courses_origin_is_used_without_substituting_the_requested_organization() {
        CourseOriginProperties properties = new CourseOriginProperties(TUP_ID);

        assertThat(properties.resolveRequest(OTHER_ORG_ID, TUP_ID)).isEqualTo(OTHER_ORG_ID);
    }
}
