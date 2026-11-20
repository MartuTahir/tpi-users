package ar.edu.utn.frc.tup.p4.usersservice.auth.agent;

import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.AgentTokenCreateRequest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.tokens.AgentScopes;
import ar.edu.utn.frc.tup.p4.usersservice.auth.tokens.TokenClaims;
import ar.edu.utn.frc.tup.p4.usersservice.config.JwtProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.ScopeCatalog;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import com.nimbusds.jwt.JWTClaimsSet;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The shape of the agent JWT and the closed catalogue of agent scopes. */
class AgentTokenClaimsTest {

    private static final Instant ISSUED = Instant.parse("2026-11-18T12:00:00Z");

    private JWTClaimsSet claims() {
        return TokenClaims.forAgent(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "codex",
                Set.of("agent.read", "agent.draft"), AccountStatus.ACTIVE, ISSUED, ISSUED.plusSeconds(600))
                .build().toClaimsSet("users-service", Duration.ZERO);
    }

    @Test
    void theAgentTokenCarriesEveryClaimOfTheContractAndNothingElse() throws java.text.ParseException {
        JWTClaimsSet set = claims();

        assertThat(set.getClaims().keySet()).containsExactlyInAnyOrder("iss", "sub", "type", "aud", "org_id",
                "pat_id", "client_id", "scope", "roles", "est", "pwd", "onb", "jti", "iat", "exp");
        assertThat(set.getClaim("aud")).isEqualTo("api-gateway");
        assertThat(set.getAudience()).containsExactly("api-gateway");
        assertThat(set.getStringListClaim("roles")).containsExactly("PROFESSOR");
        assertThat(set.getStringClaim("scope")).isEqualTo("agent.draft agent.read");
        assertThat(set.getExpirationTime().getTime() - set.getIssueTime().getTime()).isEqualTo(600_000L);
    }

    @Test
    void aTokenWithoutScopesCannotBeBuilt() {
        assertThatThrownBy(() -> TokenClaims.forAgent(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "codex",
                Set.of(), AccountStatus.ACTIVE, ISSUED, ISSUED.plusSeconds(600)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aTokenWithoutOrganizationCannotBeBuilt() {
        assertThatThrownBy(() -> TokenClaims.forAgent(UUID.randomUUID(), null, UUID.randomUUID(), "codex",
                Set.of("agent.read"), AccountStatus.ACTIVE, ISSUED, ISSUED.plusSeconds(600)))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    void agentScopesAreNotIssuableThroughTheServiceScopeCatalogue() {
        ScopeCatalog catalog = new ScopeCatalog("users.profile.read:users-service");

        for (String scope : AgentScopes.ALL) {
            assertThat(catalog.isIssuable(scope)).as(scope).isFalse();
        }
    }

    @Test
    void theAgentLifetimeCannotExceedFifteenMinutes() {
        JwtProperties legacyShape = new JwtProperties("users-service", Duration.ofMinutes(10), Duration.ofDays(7),
                Duration.ofMinutes(5), Duration.ofHours(8), "key", "jwks", "kid", Duration.ofSeconds(30), Duration.ofMinutes(10));
        assertThat(legacyShape.agentTtl()).isEqualTo(Duration.ofMinutes(10));

        assertThatThrownBy(() -> new JwtProperties("users-service", Duration.ofMinutes(10), Duration.ofDays(7),
                Duration.ofMinutes(5), Duration.ofHours(8), "key", "jwks", "kid", Duration.ofSeconds(30),
                Duration.ofMinutes(16))).isInstanceOf(IllegalArgumentException.class);
        assertThat(new JwtProperties("users-service", Duration.ofMinutes(10), Duration.ofDays(7),
                Duration.ofMinutes(5), Duration.ofHours(8), "key", "jwks", "kid", Duration.ofSeconds(30),
                Duration.ofMinutes(15)).agentTtl()).isEqualTo(Duration.ofMinutes(15));
    }

    @Test
    void theRequestAndItsLogLineNeverShowThePasswordOrTheCode() {
        AgentTokenCreateRequest request = new AgentTokenCreateRequest("x", "codex", List.of("agent.read"), null,
                "Super-Secret-Passw0rd", "123456");

        assertThat(request.toString()).doesNotContain("Super-Secret").doesNotContain("123456");
    }
}
