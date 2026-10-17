package ar.edu.utn.frc.tup.p4.usersservice.auth;

import ar.edu.utn.frc.tup.p4.usersservice.auth.tokens.TokenClaims;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TokenClaimsSupportTest {

    @Test
    void support_claim_is_opt_in_and_person_scoped() throws Exception {
        var claims = TokenClaims.forPerson(UUID.randomUUID(), List.of(Role.ADMIN), UUID.randomUUID().toString(),
                        AccountStatus.ACTIVE, false, false, UUID.randomUUID())
                .withSupport().build().toClaimsSet("issuer", Duration.ofMinutes(1));

        assertThat(claims.getBooleanClaim("support")).isTrue();
        assertThat(claims.getStringClaim("org_id")).isNotBlank();
    }

    @Test
    void regular_person_tokens_do_not_receive_support_claim() throws Exception {
        var claims = TokenClaims.forPerson(UUID.randomUUID(), List.of(Role.ADMIN), UUID.randomUUID().toString(),
                        AccountStatus.ACTIVE, false, false)
                .build().toClaimsSet("issuer", Duration.ofMinutes(1));

        assertThat(claims.getClaim("support")).isNull();
    }

    @Test
    void services_cannot_be_marked_as_support_person_tokens() {
        assertThatThrownBy(() -> TokenClaims.forService("course-service", "courses", Set.of("read"))
                .withSupport()).isInstanceOf(IllegalStateException.class);
    }
}
