package ar.edu.utn.frc.tup.p4.usersservice.shared.web;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.net.URI;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class UsersErrorCodeTest {

    private static final String SCREAMING_SNAKE_CASE = "[A-Z][A-Z0-9]*(_[A-Z0-9]+)*";

    @Test
    void no_two_constants_share_a_name() {
        List<String> names = Arrays.stream(UsersErrorCode.values()).map(Enum::name).toList();

        assertThat(names).doesNotHaveDuplicates();
    }

    @Test
    void every_code_is_screaming_snake_case() {
        for (UsersErrorCode code : UsersErrorCode.values()) {
            assertThat(code.name()).as("code %s", code).matches(SCREAMING_SNAKE_CASE);
        }
    }

    @Test
    void every_type_uri_is_one_of_the_error_types_the_service_publishes() throws IllegalAccessException {
        Set<URI> published = new HashSet<>();
        for (Field field : ErrorTypes.class.getDeclaredFields()) {
            if (Modifier.isPublic(field.getModifiers()) && field.getType() == URI.class) {
                published.add((URI) field.get(null));
            }
        }

        for (UsersErrorCode code : UsersErrorCode.values()) {
            assertThat(published).as("type of %s", code).contains(code.type());
        }
    }

    @Test
    void every_error_type_the_service_published_before_is_still_reachable_from_a_code() throws IllegalAccessException {
        // A type nobody can emit any more would be a silent removal the front cannot see coming.
        Set<URI> reachable = new HashSet<>();
        for (UsersErrorCode code : UsersErrorCode.values()) {
            reachable.add(code.type());
        }
        // These types are emitted with an explicit type next to a shared code (the three dependency
        // 503s) or by the security chain; the rest must be the type of some code.
        Set<URI> explicitlyEmitted = Set.of(ErrorTypes.STORAGE_UNAVAILABLE, ErrorTypes.COURSE_UNAVAILABLE,
                ErrorTypes.GOOGLE_UNAVAILABLE, ErrorTypes.PROVIDER_UNAVAILABLE);

        for (Field field : ErrorTypes.class.getDeclaredFields()) {
            if (Modifier.isPublic(field.getModifiers()) && field.getType() == URI.class) {
                URI type = (URI) field.get(null);
                assertThat(reachable.contains(type) || explicitlyEmitted.contains(type))
                        .as("type %s is emitted by some code", type).isTrue();
            }
        }
    }

    @Test
    void the_generic_codes_the_front_relies_on_exist() {
        assertThat(UsersErrorCode.valueOf("VALIDATION_ERROR").defaultStatus().value()).isEqualTo(400);
        assertThat(UsersErrorCode.valueOf("UNAUTHENTICATED").defaultStatus().value()).isEqualTo(401);
        assertThat(UsersErrorCode.valueOf("FORBIDDEN").defaultStatus().value()).isEqualTo(403);
        assertThat(UsersErrorCode.valueOf("ROUTE_NOT_FOUND").defaultStatus().value()).isEqualTo(404);
        assertThat(UsersErrorCode.valueOf("METHOD_NOT_ALLOWED").defaultStatus().value()).isEqualTo(405);
        assertThat(UsersErrorCode.valueOf("NOT_ACCEPTABLE").defaultStatus().value()).isEqualTo(406);
        assertThat(UsersErrorCode.valueOf("PAYLOAD_TOO_LARGE").defaultStatus().value()).isEqualTo(413);
        assertThat(UsersErrorCode.valueOf("UNSUPPORTED_MEDIA_TYPE").defaultStatus().value()).isEqualTo(415);
        assertThat(UsersErrorCode.valueOf("INTERNAL_ERROR").defaultStatus().value()).isEqualTo(500);
        assertThat(UsersErrorCode.valueOf("BAD_GATEWAY").defaultStatus().value()).isEqualTo(502);
        assertThat(UsersErrorCode.valueOf("SERVICE_UNAVAILABLE").defaultStatus().value()).isEqualTo(503);
        assertThat(UsersErrorCode.valueOf("CONFLICT").defaultStatus().value()).isEqualTo(409);
    }

    @Test
    void the_whitelist_state_conflicts_keep_the_validation_type_and_status() {
        for (UsersErrorCode code : List.of(UsersErrorCode.USERS_EMAIL_ALREADY_WHITELISTED,
                UsersErrorCode.USERS_EMAIL_WHITELISTED_UNDER_OTHER_ROLE,
                UsersErrorCode.USERS_WHITELIST_REQUEST_ALREADY_RESOLVED)) {
            assertThat(code.type()).as("type of %s", code).isEqualTo(ErrorTypes.VALIDATION);
            assertThat(code.defaultStatus().value()).as("status of %s", code).isEqualTo(400);
        }
    }

    @Test
    void oversized_bodies_and_methods_keep_the_type_they_had_before_the_contract() {
        assertThat(UsersErrorCode.PAYLOAD_TOO_LARGE.type()).isEqualTo(ErrorTypes.VALIDATION);
        assertThat(UsersErrorCode.METHOD_NOT_ALLOWED.type()).isEqualTo(ErrorTypes.ROUTE_NOT_FOUND);
        assertThat(UsersErrorCode.UNAUTHENTICATED.type()).isEqualTo(ErrorTypes.NOT_AUTHENTICATED);
        assertThat(UsersErrorCode.FORBIDDEN.type()).isEqualTo(ErrorTypes.ACCESS_DENIED);
    }
}
