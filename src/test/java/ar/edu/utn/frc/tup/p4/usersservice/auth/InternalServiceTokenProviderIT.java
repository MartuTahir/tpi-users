package ar.edu.utn.frc.tup.p4.usersservice.auth;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.ServiceTokenProvider;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * users-service is the token issuer, so it signs its own outbound service
 * tokens instead of calling its own client_credentials endpoint. The gateway
 * must not be able to tell them apart from any other micro's token.
 */
class InternalServiceTokenProviderIT extends AbstractIntegrationTest {

    @Autowired ServiceTokenProvider serviceTokens;

    @Test
    void the_token_is_a_service_token_for_the_requested_destination() throws Exception {
        String jwt = serviceTokens.tokenFor("course-service", Set.of("course.enrollment.read"));

        var claims = SignedJWT.parse(jwt).getJWTClaimsSet();
        assertThat(claims.getSubject()).isEqualTo("users-service");
        assertThat(claims.getAudience()).containsExactly("course-service");
        assertThat(claims.getStringClaim("scope")).isEqualTo("course.enrollment.read");
        assertThat(claims.getStringListClaim("roles")).containsExactly("MS");
        assertThat(claims.getStringClaim("type")).isEqualTo("service");
        assertThat(claims.getIssuer()).isEqualTo("users-service");
    }

    @Test
    void the_token_is_reused_for_the_same_destination_and_scopes() {
        String first = serviceTokens.tokenFor("course-service", Set.of("course.enrollment.read"));
        String second = serviceTokens.tokenFor("course-service", Set.of("course.enrollment.read"));

        assertThat(second).isEqualTo(first);
    }

    @Test
    void a_different_destination_gets_its_own_token() {
        // Reusing a token for another destination is a 403 invalid-audience.
        String course = serviceTokens.tokenFor("course-service", Set.of("course.enrollment.read"));
        String users = serviceTokens.tokenFor("users-service", Set.of("users.profile.read"));

        assertThat(users).isNotEqualTo(course);
    }
}
