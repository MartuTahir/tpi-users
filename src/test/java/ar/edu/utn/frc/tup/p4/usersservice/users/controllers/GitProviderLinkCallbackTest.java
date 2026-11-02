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
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The provider callback redeems a single-use state before anything else, and whatever fails
 * afterwards has already burned it. What the state has to say (this person, this organization, this
 * provider, signed, used once) is decided by {@link EphemeralTokenService#consumeProviderState}, which
 * {@code GitProviderLinkIT} exercises against Redis; here the controller is checked to ask it, in
 * order, and to stop at what it refuses.
 */
class GitProviderLinkCallbackTest {

    private static final String STATE = "the-state";

    private final GitProviderLinkService links = mock(GitProviderLinkService.class);
    private final GitProviderClientRegistry registry = mock(GitProviderClientRegistry.class);
    private final EphemeralTokenService ephemeral = mock(EphemeralTokenService.class);
    private final GitProviderClient client = mock(GitProviderClient.class);
    private final GitProviderLinkController controller =
            new GitProviderLinkController(links, registry, ephemeral, Duration.ofMinutes(5));
    private final UUID caller = UUID.randomUUID();
    private final UUID organization = UUID.randomUUID();
    private final GatewayPrincipal person = new GatewayPrincipal("user", caller, null);
    private final GitProviderIdentity identity = new GitProviderIdentity("42", "ana-dev", "ana@example.test");

    @BeforeEach
    void theProviderIsConfigured() {
        when(registry.require(GitProvider.GITHUB)).thenReturn(client);
        when(links.organizationId(caller)).thenReturn(organization);
    }

    private static GitLinkCallbackRequest body() {
        return new GitLinkCallbackRequest("auth-code", STATE);
    }

    private void stateIsRefusedWith(ApiException refusal) {
        doThrow(refusal).when(ephemeral).consumeProviderState(STATE, caller, organization, "GITHUB");
    }

    private void assertRefusedBeforeTheProvider(ApiException refusal) {
        stateIsRefusedWith(refusal);

        assertThatThrownBy(() -> controller.callback(person, "github", body())).isSameAs(refusal);

        verify(client, never()).exchange(any());
        verify(links, never()).link(any(), any(), any());
    }

    @Test
    void onlyAPersonCanCompleteALink() {
        for (GatewayPrincipal other : new GatewayPrincipal[] {null, new GatewayPrincipal("service", caller, "x"),
            new GatewayPrincipal("user", null, null)}) {
            assertThatThrownBy(() -> controller.callback(other, "github", body())).isInstanceOfSatisfying(
                    ApiException.class, e -> assertThat(e.getCode()).isEqualTo(ApiException.accessDenied().getCode()));
        }

        verify(ephemeral, never()).consumeProviderState(any(), any(), any(), any());
    }

    @Test
    void aProviderThatIsNotSupportedIsRefused() {
        assertThatThrownBy(() -> controller.callback(person, "svn", body())).isInstanceOfSatisfying(
                ApiException.class, e -> assertThat(e.getCode()).isEqualTo(ApiException.providerNotSupported().getCode()));

        verify(ephemeral, never()).consumeProviderState(any(), any(), any(), any());
    }

    @Test
    void theStateIsRedeemedForThisPersonThisOrganizationAndThisProvider() {
        when(client.exchange("auth-code")).thenReturn(identity);

        controller.callback(person, "GitHub", body());

        verify(ephemeral).consumeProviderState(STATE, caller, organization, "GITHUB");
    }

    @Test
    void aStateTheStoreRefusesAsInvalidNeverReachesTheProvider() {
        assertRefusedBeforeTheProvider(ApiException.invalidLinkState());
    }

    @Test
    void aStateStartedByAnotherPersonIsAMismatchNotAnAuthenticationFailure() {
        ApiException mismatch = ApiException.linkUserMismatch();

        assertRefusedBeforeTheProvider(mismatch);

        assertThat(mismatch.getCode()).isNotEqualTo(ApiException.accessDenied().getCode());
    }

    @Test
    void aStateCanBeRedeemedOnlyOnceAndIsConsumedBeforeTheProviderIsAsked() {
        ApiException used = ApiException.invalidLinkState();
        doNothing().doThrow(used).when(ephemeral).consumeProviderState(STATE, caller, organization, "GITHUB");
        when(client.exchange("auth-code")).thenReturn(identity);

        controller.callback(person, "github", body());
        assertThatThrownBy(() -> controller.callback(person, "github", body())).isSameAs(used);

        InOrder order = inOrder(ephemeral, client, links);
        order.verify(ephemeral).consumeProviderState(STATE, caller, organization, "GITHUB");
        order.verify(client).exchange("auth-code");
        order.verify(links).link(caller, GitProvider.GITHUB, identity);
        verify(client, times(1)).exchange(any());
        verify(links, times(1)).link(any(), any(), any());
    }

    @Test
    void aDomainErrorFromTheProviderKeepsItsOwnAnswer() {
        ApiException refused = ApiException.providerUnavailable(GitProvider.GITHUB);
        when(client.exchange("auth-code")).thenThrow(refused);

        assertThatThrownBy(() -> controller.callback(person, "github", body())).isSameAs(refused);
    }

    @Test
    void anyOtherFailureOfTheProviderIsReportedAsUnavailableWithoutItsDetails() {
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
        when(client.exchange("auth-code")).thenReturn(identity);

        GitLinkResponse response = controller.callback(person, "GitHub", body());

        verify(links).link(caller, GitProvider.GITHUB, identity);
        assertThat(response.provider()).isEqualTo(GitProvider.GITHUB);
        assertThat(response.username()).isEqualTo("ana-dev");
    }
}
