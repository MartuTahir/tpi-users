package ar.edu.utn.frc.tup.p4.usersservice.auth;

import ar.edu.utn.frc.tup.p4.usersservice.auth.controllers.TokenController;
import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.ClientCredentialsRequest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.entities.ServiceClient;
import ar.edu.utn.frc.tup.p4.usersservice.auth.keys.SigningKeyProvider;
import ar.edu.utn.frc.tup.p4.usersservice.auth.repositories.ServiceClientRepository;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.ServiceClientService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.TokenService;
import ar.edu.utn.frc.tup.p4.usersservice.config.JwtProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.ScopeCatalog;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.UniformCostPasswordVerifier;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ServiceClientDelegationTest {

    private static final String CLIENT_ID = "backoffice-service";
    private static final String CLIENT_SECRET = "client-secret";
    private static final String CLIENT_SECRET_HASH = "client-secret-hash";
    private static final String SCOPE = "users.profile.read";
    private static final String AUDIENCE = "users-service";

    private final ServiceClientRepository clients = mock(ServiceClientRepository.class);
    private final UserRepository users = mock(UserRepository.class);
    private final UniformCostPasswordVerifier secrets = mock(UniformCostPasswordVerifier.class);
    private final RSAKey signingKey = generateKey();
    private final JwtProperties jwtProperties = new JwtProperties("users-service",
            Duration.ofMinutes(15), Duration.ofDays(7), Duration.ofMinutes(5), Duration.ofHours(1),
            "unused-private-key", "unused-public-keys", "delegation-test-key",
            Duration.ofSeconds(30));
    private final ServiceClientService service = new ServiceClientService(
            clients, secrets, new TokenService(keyProvider(), jwtProperties),
            new ScopeCatalog(SCOPE + ":" + AUDIENCE), users);
    private final TokenController controller = new TokenController(service, jwtProperties);

    @BeforeEach
    void authenticateTheTestClient() {
        when(secrets.matches(eq(CLIENT_SECRET), any())).thenReturn(true);
    }

    @Test
    void request_accepts_the_optional_snake_case_actor_field() throws Exception {
        UUID actorId = UUID.randomUUID();
        String json = "{\"client_id\":\"" + CLIENT_ID + "\",\"client_secret\":\""
                + CLIENT_SECRET + "\",\"grant_type\":\"client_credentials\",\"scope\":\""
                + SCOPE + "\",\"audience\":\"" + AUDIENCE + "\",\"on_behalf_of\":\""
                + actorId + "\"}";

        ClientCredentialsRequest request = new ObjectMapper().readValue(json, ClientCredentialsRequest.class);

        assertThat(request.onBehalfOf()).isEqualTo(actorId.toString());
        assertThat(new ObjectMapper().readValue(json.replace(",\"on_behalf_of\":\"" + actorId + "\"", ""),
                ClientCredentialsRequest.class).onBehalfOf()).isNull();
    }

    @Test
    void an_enabled_client_gets_a_signed_token_with_the_active_actor_claim() throws Exception {
        UUID actorId = UUID.randomUUID();
        allowClientToDelegate();
        activeActor(actorId);

        String token = accessToken(controller.token(request(actorId.toString())));
        SignedJWT jwt = SignedJWT.parse(token);

        assertThat(jwt.verify(new RSASSAVerifier(signingKey.toRSAPublicKey()))).isTrue();
        assertThat(jwt.getJWTClaimsSet().getStringClaim("on_behalf_of")).isEqualTo(actorId.toString());
        assertThat(jwt.getJWTClaimsSet().getAudience()).containsExactly(AUDIENCE);
        assertThat(jwt.getJWTClaimsSet().getStringClaim("scope")).isEqualTo(SCOPE);
    }

    @Test
    void omitting_the_actor_keeps_a_regular_service_token() throws Exception {
        registerClient(false);

        SignedJWT jwt = SignedJWT.parse(accessToken(controller.token(request(null))));

        assertThat(jwt.verify(new RSASSAVerifier(signingKey.toRSAPublicKey()))).isTrue();
        assertThat(jwt.getJWTClaimsSet().getClaim("on_behalf_of")).isNull();
        assertThat(jwt.getJWTClaimsSet().getAudience()).containsExactly(AUDIENCE);
        assertThat(jwt.getJWTClaimsSet().getStringClaim("scope")).isEqualTo(SCOPE);
    }

    @Test
    void a_client_without_the_delegation_grant_cannot_supply_an_actor() {
        registerClient(false);

        assertThatThrownBy(() -> controller.token(request(UUID.randomUUID().toString())))
                .isInstanceOf(ApiException.class)
                .satisfies(error -> assertThat(((ApiException) error).getStatus().value()).isEqualTo(400));
        verifyNoInteractions(users);
    }

    @Test
    void an_unknown_actor_is_rejected() {
        UUID actorId = UUID.randomUUID();
        allowClientToDelegate();
        when(users.findByIdAndDeletedAtIsNull(actorId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> controller.token(request(actorId.toString())))
                .isInstanceOf(ApiException.class)
                .satisfies(error -> assertThat(((ApiException) error).getStatus().value()).isEqualTo(400));
    }

    @Test
    void an_inactive_actor_is_rejected() {
        UUID actorId = UUID.randomUUID();
        allowClientToDelegate();
        User actor = mock(User.class);
        when(actor.getAccountStatus()).thenReturn(AccountStatus.SUSPENDED);
        when(users.findByIdAndDeletedAtIsNull(actorId)).thenReturn(Optional.of(actor));

        assertThatThrownBy(() -> controller.token(request(actorId.toString())))
                .isInstanceOf(ApiException.class)
                .satisfies(error -> assertThat(((ApiException) error).getStatus().value()).isEqualTo(400));
    }

    private void allowClientToDelegate() {
        registerClient(true);
    }

    private void registerClient(boolean delegationEnabled) {
        Set<String> scopes = delegationEnabled
                ? Set.of(SCOPE, ServiceClientService.ON_BEHALF_OF_SCOPE) : Set.of(SCOPE);
        ServiceClient client = ServiceClient.create(CLIENT_ID, CLIENT_SECRET_HASH, "Backoffice", scopes);
        when(clients.findByClientIdAndDeletedAtIsNull(CLIENT_ID)).thenReturn(Optional.of(client));
    }

    private void activeActor(UUID actorId) {
        User actor = mock(User.class);
        when(actor.getId()).thenReturn(actorId);
        when(actor.getAccountStatus()).thenReturn(AccountStatus.ACTIVE);
        when(users.findByIdAndDeletedAtIsNull(actorId)).thenReturn(Optional.of(actor));
    }

    private ClientCredentialsRequest request(String actorId) {
        return new ClientCredentialsRequest(CLIENT_ID, CLIENT_SECRET, "client_credentials", SCOPE, AUDIENCE,
                actorId);
    }

    private String accessToken(Map<String, Object> response) {
        return (String) response.get("access_token");
    }

    private SigningKeyProvider keyProvider() {
        return new SigningKeyProvider() {
            @Override
            public RSAKey signingKey() {
                return signingKey;
            }

            @Override
            public JWKSet publicJwks() {
                return new JWKSet(signingKey.toPublicJWK());
            }
        };
    }

    private static RSAKey generateKey() {
        try {
            return new RSAKeyGenerator(2048).keyID("delegation-test-key").generate();
        } catch (JOSEException exception) {
            throw new IllegalStateException("Could not create the test signing key", exception);
        }
    }
}
