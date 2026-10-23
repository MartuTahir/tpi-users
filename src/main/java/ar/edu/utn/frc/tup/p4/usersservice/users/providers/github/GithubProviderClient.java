package ar.edu.utn.frc.tup.p4.usersservice.users.providers.github;

import ar.edu.utn.frc.tup.p4.usersservice.config.GitProviderProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.GitProvider;
import ar.edu.utn.frc.tup.p4.usersservice.users.providers.GitProviderClient;
import ar.edu.utn.frc.tup.p4.usersservice.users.providers.GitProviderIdentity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Map;

/**
 * GitHub implementation of {@link GitProviderClient}.
 * Keeps the provider wire protocol and transient access tokens outside the
 * domain, according to the git-provider linking specification.
 */
// Only this class knows the provider wire protocol. The domain sees
// identities, never tokens (DEC-GL-02): the access token is used once for
// GET /user and discarded (DEC-GL-04); avatar_url is never read or stored
// (DEC-GL-21); nothing is logged, never the client_secret, the code or the
// token. It registers only when linking is enabled AND a client-id is set
// (DEC-GL-05), otherwise every endpoint answers provider-not-supported.
@Component
@ConditionalOnExpression(GitProviderProperties.ACTIVE_CONDITION)
public class GithubProviderClient implements GitProviderClient {

    /** Logger for provider failures that do not expose credentials. */
    private static final Logger LOG = LoggerFactory.getLogger(GithubProviderClient.class);

    /** GitHub authorization endpoint path. */
    private static final String AUTHORIZE_PATH = "/login/oauth/authorize";

    /** GitHub access-token endpoint path. */
    private static final String TOKEN_PATH = "/login/oauth/access_token";

    /** GitHub user-profile endpoint path. */
    private static final String USER_PATH = "/user";

    /** GitHub email-list endpoint path. */
    private static final String EMAILS_PATH = "/user/emails";

    // Both timeouts are required: the callback runs on a Tomcat worker, so a
    // provider that accepts the connection and then goes quiet would pin that
    // thread for good and the provider-unavailable path would never run.
    /** Maximum duration allowed to establish a provider connection. */
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(5);

    /** Maximum duration allowed to receive a provider response. */
    private static final Duration READ_TIMEOUT = Duration.ofSeconds(10);

    /** GitHub linking configuration. */
    private final GitProviderProperties props;

    /** HTTP client used for GitHub API requests. */
    private final RestClient rest;

    /** Base URL for GitHub browser endpoints. */
    private final String webBase;

    /** Base URL for GitHub API endpoints. */
    private final String apiBase;

    /**
     * Creates a GitHub client using the production endpoints.
     *
     * @param properties GitHub linking configuration
     */
    @Autowired
    public GithubProviderClient(GitProviderProperties properties) {
        this(properties, "https://github.com", "https://api.github.com");
    }

    /**
     * Creates a client against custom endpoints for testing.
     *
     * @param properties GitHub linking configuration
     * @param webBaseUrl base URL for browser endpoints
     * @param apiBaseUrl base URL for API endpoints
     */
    GithubProviderClient(GitProviderProperties properties, String webBaseUrl,
                         String apiBaseUrl) {
        this(properties, webBaseUrl, apiBaseUrl, CONNECT_TIMEOUT, READ_TIMEOUT);
    }

    /**
     * Creates a test client with custom endpoints and timeouts.
     * @param properties GitHub linking configuration
     * @param webBaseUrl base URL for browser endpoints
     * @param apiBaseUrl base URL for API endpoints
     * @param connectTimeout maximum connection duration
     * @param readTimeout maximum response duration
     */
    GithubProviderClient(GitProviderProperties properties, String webBaseUrl, String apiBaseUrl,
                         Duration connectTimeout, Duration readTimeout) {
        this.props = properties;
        // Static factory, not an injected builder: no container bean required.
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(connectTimeout).build());
        factory.setReadTimeout(readTimeout);
        this.rest = RestClient.builder().requestFactory(factory).build();
        this.webBase = webBaseUrl;
        this.apiBase = apiBaseUrl;
    }

    /**
     * Returns this client's provider; overrides must continue identifying GitHub.
     *
     * @return GitHub provider identifier
     */
    @Override
    public GitProvider provider() {
        return GitProvider.GITHUB;
    }

    /**
     * Builds the GitHub authorization URI; overrides must retain the state value.
     *
     * @param state anti-forgery state value
     * @return provider authorization URI
     */
    @Override
    public URI authorizationUrl(String state) {
        // DEC-GL-10: scope comes from config and is empty by default.
        return UriComponentsBuilder.fromUriString(webBase + AUTHORIZE_PATH)
                .queryParam("client_id", props.clientId())
                .queryParam("redirect_uri", props.redirectUri())
                .queryParam("scope", props.scope())
                .queryParam("state", state)
                .queryParam("prompt", "select_account")
                .encode()
                .build()
                .toUri();
    }

    /**
     * Exchanges an authorization code; overrides must not expose token material.
     *
     * @param authorizationCode one-time authorization code
     * @return linked GitHub identity
     */
    // Preserve domain errors without attaching potentially sensitive provider data.
    @SuppressWarnings({"PMD.AvoidRethrowingException", "PMD.PreserveStackTrace"})
    @Override
    public GitProviderIdentity exchange(String authorizationCode) {
        try {
            TokenResponse token = rest.post().uri(webBase + TOKEN_PATH)
                    .accept(MediaType.APPLICATION_JSON)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of(
                            "client_id", props.clientId(),
                            "client_secret", props.clientSecret(),
                            "code", authorizationCode,
                            "redirect_uri", props.redirectUri()))
                    .retrieve()
                    .onStatus(s -> s.is4xxClientError() || s.is5xxServerError(),
                            (req, res) -> {
                                throw ApiException.providerUnavailable(GitProvider.GITHUB);
                            })
                    .body(TokenResponse.class);
            if (token == null) {
                throw ApiException.providerUnavailable(GitProvider.GITHUB);
            }
            // GitHub answers 200 with an `error` body when the code expired or
            // was already spent, which is the commonest failure a person can
            // cause. The status hooks above never see it, so without this the
            // user reads "the provider did not respond". Reported as
            // invalid-link-state: same 400, same way out (start again), and the
            // front already has copy for it — a new type would need a front
            // release to match.
            if (token.error() != null && !token.error().isBlank()) {
                LOG.warn("GitHub rejected the authorization code: {}", token.error());
                throw ApiException.invalidLinkState();
            }
            if (token.access_token() == null || token.access_token().isBlank()) {
                throw ApiException.providerUnavailable(GitProvider.GITHUB);
            }
            UserResponse me = rest.get().uri(apiBase + USER_PATH)
                    .headers(h -> h.setBearerAuth(token.access_token()))
                    .retrieve()
                    .onStatus(s -> s.is4xxClientError() || s.is5xxServerError(),
                            (req, res) -> {
                                throw ApiException.providerUnavailable(GitProvider.GITHUB);
                            })
                    .body(UserResponse.class);
            if (me == null || me.login() == null || me.login().isBlank()) {
                throw ApiException.providerUnavailable(GitProvider.GITHUB);
            }
            String authorEmail = primaryVerifiedEmail(token.access_token());
            // DEC-GL-01: the key is the numeric id, never the login.
            return new GitProviderIdentity(String.valueOf(me.id()), me.login(), authorEmail);
        } catch (ApiException e) {
            throw e;
        } catch (ResourceAccessException e) {
            // Timeouts, refused connections, DNS: the message carries the URI
            // and nothing else, so it is safe to log, and it is the only clue
            // anyone gets about why a callback failed (§4.5 #4).
            LOG.warn("GitHub is unreachable: {}", e.getMessage());
            throw ApiException.providerUnavailable(GitProvider.GITHUB);
        } catch (RuntimeException e) {
            // Unreadable body, mapping errors, a null client secret. The
            // message of these can quote the response, which carries the
            // access token, so only the type is logged.
            LOG.warn("GitHub exchange failed: {}", e.getClass().getName());
            throw ApiException.providerUnavailable(GitProvider.GITHUB);
        }
    }

    private String primaryVerifiedEmail(String accessToken) {
        EmailResponse[] emails = rest.get().uri(apiBase + EMAILS_PATH)
                    .headers(h -> h.setBearerAuth(accessToken))
                    .retrieve()
                    // GitHub answers 404, not 403, when the OAuth app was not
                    // granted the user:email scope; it is the documented
                    // "check your authentication" status. Treating it as an
                    // outage would tell the student "GitHub did not respond"
                    // for a permission they can actually fix.
                    .onStatus(s -> s.value() == HttpStatus.UNAUTHORIZED.value()
                                    || s.value() == HttpStatus.FORBIDDEN.value()
                                    || s.value() == HttpStatus.NOT_FOUND.value(),
                            (req, res) -> {
                                throw ApiException.githubEmailPermissionRequired();
                            })
                    .onStatus(s -> s.is4xxClientError() || s.is5xxServerError(),
                            (req, res) -> {
                                throw ApiException.providerUnavailable(GitProvider.GITHUB);
                            })
                    .body(EmailResponse[].class);
        if (emails == null) {
            throw ApiException.githubEmailUnavailable();
        }
        return java.util.Arrays.stream(emails)
                .filter(email -> email != null && email.primary() && email.verified())
                .map(EmailResponse::email)
                .filter(email -> email != null && !email.isBlank())
                .findFirst()
                .orElseThrow(ApiException::githubEmailUnavailable);
    }

    private record TokenResponse(String access_token, String token_type, String scope, String error) { }

    /**
     * Minimal GitHub profile projection; avatar data is intentionally ignored.
     *
     * @param id stable numeric GitHub identifier
     * @param login current GitHub login
     */
    private record UserResponse(long id, String login) { }

    /**
     * Minimal projection of GitHub's authenticated-user email list.
     * @param email email address
     * @param primary whether GitHub marks the address as primary
     * @param verified whether GitHub marks the address as verified
     */
    private record EmailResponse(String email, boolean primary, boolean verified) { }
}
