package ar.edu.utn.frc.tup.p4.usersservice.users.controllers;

import ar.edu.utn.frc.tup.p4.usersservice.auth.store.EphemeralTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.GitLinkCallbackRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.GitLinkResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.GitProvider;
import ar.edu.utn.frc.tup.p4.usersservice.users.providers.GitProviderClient;
import ar.edu.utn.frc.tup.p4.usersservice.users.providers.GitProviderClientRegistry;
import ar.edu.utn.frc.tup.p4.usersservice.users.providers.GitProviderIdentity;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.GitProviderLinkService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The provider callback redeems a single-use state before anything else: the state has to name
 * this very person and this very provider, and whatever fails afterwards has already burned it.
 */
class GitProviderLinkCallbackTest {

    private final GitProviderLinkService links = mock(GitProviderLinkService.class);
    private final GitProviderClientRegistry registry = mock(GitProviderClientRegistry.class);
    private final EphemeralTokenService ephemeral = mock(EphemeralTokenService.class);
    private final GitProviderClient client = mock(GitProviderClient.class);
    private final GitProviderLinkController controller =
            new GitProviderLinkController(links, registry, ephemeral, Duration.ofMinutes(5));
    private final UUID caller = UUID.randomUUID();
    private final GatewayPrincipal person = new GatewayPrincipal("user", caller, null);
    private final GitProviderIdentity identity = new GitProviderIdentity("42", "ana-dev", "ana@example.test");

    @BeforeEach
    void theProviderIsConfigured() {
        when(registry.require(GitProvider.GITHUB)).thenReturn(client);
    }

    private static GitLinkCallbackRequest body() {
        return new GitLinkCallbackRequest("auth-code", "the-state");
    }

    private void stateIs(String stored) {
        when(ephemeral.consume("gitlink:the-state")).thenReturn(Optional.ofNullable(stored));
    }

    private void assertInvalidState(String stored) {
        stateIs(stored);

        assertThatThrownBy(() -> controller.callback(person, "github", body())).isInstanceOfSatisfying(
                ApiException.class, e -> assertThat(e.getCode()).isEqualTo(ApiException.invalidLinkState().getCode()));

        verify(client, never()).exchange(any());
        verify(links, never()).link(any(), any(), any());
    }

    @Test
    void onlyAPersonCanCompleteALink() {
        stateIs(caller + ":github");

        for (GatewayPrincipal other : new GatewayPrincipal[] {null, new GatewayPrincipal("service", caller, "x"),
            new GatewayPrincipal("user", null, null)}) {
            assertThatThrownBy(() -> controller.callback(other, "github", body())).isInstanceOfSatisfying(
                    ApiException.class, e -> assertThat(e.getCode()).isEqualTo(ApiException.accessDenied().getCode()));
        }

        verify(ephemeral, never()).consume(any());
    }

    @Test
    void aProviderThatIsNotSupportedIsRefused() {
        assertThatThrownBy(() -> controller.callback(person, "svn", body())).isInstanceOfSatisfying(
                ApiException.class, e -> assertThat(e.getCode()).isEqualTo(ApiException.providerNotSupported().getCode()));
    }

    @Test
    void anUnknownStateIsInvalid() {
        assertInvalidState(null);
    }

    @Test
    void aStateCanBeRedeemedOnlyOnceAndIsConsumedBeforeTheProviderIsAsked() {
        when(ephemeral.consume("gitlink:the-state"))
                .thenReturn(Optional.of(caller + ":github"), Optional.empty());
        when(client.exchange("auth-code")).thenReturn(identity);

        controller.callback(person, "github", body());
        assertThatThrownBy(() -> controller.callback(person, "github", body())).isInstanceOfSatisfying(
                ApiException.class, e -> assertThat(e.getCode()).isEqualTo(ApiException.invalidLinkState().getCode()));

        InOrder order = inOrder(ephemeral, client, links);
        order.verify(ephemeral).consume("gitlink:the-state");
        order.verify(client).exchange("auth-code");
        order.verify(links).link(caller, GitProvider.GITHUB, identity);
        verify(client, times(1)).exchange(any());
        verify(links, times(1)).link(any(), any(), any());
    }

    @Test
    void aStoredStateWithoutAProviderPartIsInvalid() {
        assertInvalidState(caller.toString());
    }

    @Test
    void aStoredStateWhoseUserIsNotAnIdIsInvalid() {
        assertInvalidState("not-a-uuid:github");
    }

    @Test
    void aStoredStateWhoseProviderIsUnknownIsInvalidAndNotAnUnsupportedProvider() {
        assertInvalidState(caller + ":svn");
    }

    @Test
    void aStateStartedForAnotherProviderIsInvalid() {
        assertInvalidState(caller + ":bitbucket");
    }

    @Test
    void aStateStartedByAnotherPersonIsAMismatchNotAnAuthenticationFailure() {
        stateIs(UUID.randomUUID() + ":github");

        assertThatThrownBy(() -> controller.callback(person, "github", body())).isInstanceOfSatisfying(
                ApiException.class, e -> assertThat(e.getCode()).isEqualTo(ApiException.linkUserMismatch().getCode()));

        verify(client, never()).exchange(any());
    }

    @Test
    void aDomainErrorFromTheProviderKeepsItsOwnAnswer() {
        stateIs(caller + ":github");
        ApiException refused = ApiException.providerUnavailable(GitProvider.GITHUB);
        when(client.exchange("auth-code")).thenThrow(refused);

        assertThatThrownBy(() -> controller.callback(person, "github", body())).isSameAs(refused);
    }

    @Test
    void anyOtherFailureOfTheProviderIsReportedAsUnavailableWithoutItsDetails() {
        stateIs(caller + ":github");
        when(client.exchange("auth-code")).thenThrow(new IllegalStateException("token=secret-value"));

        assertThatThrownBy(() -> controller.callback(person, "github", body())).isInstanceOfSatisfying(
                ApiException.class, e -> {
                    assertThat(e.getCode()).isEqualTo(ApiException.providerUnavailable(GitProvider.GITHUB).getCode());
                    assertThat(e.getCause()).isNull();
                    assertThat(String.valueOf(e.getMessage())).doesNotContain("secret-value");
                });

        verify(links, never()).link(any(), any(), any());
    }

    @Test
    void aValidStateLinksTheIdentityTheProviderGave() {
        stateIs(caller + ":github");
        when(client.exchange("auth-code")).thenReturn(identity);

        GitLinkResponse response = controller.callback(person, "GitHub", body());

        verify(links).link(caller, GitProvider.GITHUB, identity);
        assertThat(response.provider()).isEqualTo(GitProvider.GITHUB);
        assertThat(response.username()).isEqualTo("ana-dev");
    }
}
