package ar.edu.utn.frc.tup.p4.usersservice.users.providers.gitlab;

import ar.edu.utn.frc.tup.p4.usersservice.config.GitlabProviderProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.GitProvider;
import ar.edu.utn.frc.tup.p4.usersservice.users.providers.GitProviderClient;
import ar.edu.utn.frc.tup.p4.usersservice.users.providers.GitProviderIdentity;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;

/**
 * GitLab implementation of {@link GitProviderClient}.
 * The access token and the refresh token are used once to read the account
 * and then discarded. A rejected token exchange is logged as a warning. The
 * secret, the code, the tokens, and the email are not.
 */
@Component
@ConditionalOnExpression(GitlabProviderProperties.ACTIVE_CONDITION)
@SuppressWarnings("PMD.GodClass")
public class GitlabProviderClient implements GitProviderClient {

    /** Logger for provider failures that do not expose credentials. */
    private static final Logger LOG = LoggerFactory.getLogger(GitlabProviderClient.class);

    /** GitLab consent endpoint path. */
    private static final String AUTHORIZE_PATH = "/oauth/authorize";

    /** GitLab token endpoint path. */
    private static final String TOKEN_PATH = "/oauth/token";

    /** GitLab current-user endpoint path. */
    private static final String USER_PATH = "/api/v4/user";

    /** Instance used when no base URL is configured. */
    private static final String DEFAULT_BASE_URL = "https://gitlab.com";

    /** Scope requested when none is configured. */
    private static final String DEFAULT_SCOPE = "read_user";

    /** Maximum duration allowed to establish a provider connection. */
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(5);

    /** Maximum duration allowed to receive a provider response. */
    private static final Duration READ_TIMEOUT = Duration.ofSeconds(10);

    /** GitLab linking configuration. */
    private final GitlabProviderProperties props;

    /** HTTP client used for GitLab requests. */
    private final RestClient rest;

    /** Base URL of the GitLab instance, without a trailing slash. */
    private final String baseUrl;

    /**
     * Creates a GitLab client for the configured instance.
     *
     * @param properties GitLab linking configuration
     */
    @Autowired
    public GitlabProviderClient(GitlabProviderProperties properties) {
        this(properties, normalizeBaseUrl(properties.baseUrl()));
    }

    /**
     * Creates a client against a custom instance for testing.
     *
     * @param properties GitLab linking configuration
     * @param instanceBaseUrl base URL used for the browser, token and API endpoints
     */
    GitlabProviderClient(GitlabProviderProperties properties, String instanceBaseUrl) {
        this.props = properties;
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT).build());
        factory.setReadTimeout(READ_TIMEOUT);
        this.rest = RestClient.builder().requestFactory(factory).build();
        this.baseUrl = instanceBaseUrl;
    }

    /**
     * Returns this client's provider.
     *
     * @return GitLab
     */
    @Override
    public GitProvider provider() {
        return GitProvider.GITLAB;
    }

    /**
     * Builds the consent URL with the configured scope ({@code read_user} by default).
     *
     * @param state anti-forgery state value
     * @return provider authorization URI
     */
    @Override
    public URI authorizationUrl(String state) {
        return UriComponentsBuilder.fromUriString(baseUrl + AUTHORIZE_PATH)
                .queryParam("client_id", props.clientId())
                .queryParam("redirect_uri", props.redirectUri())
                .queryParam("response_type", "code")
                .queryParam("state", state)
                .queryParam("scope", scope())
                .encode()
                .build()
                .toUri();
    }

    /**
     * Exchanges the code for the identity and its confirmed email.
     * The access token and the refresh token are not stored.
     *
     * @param authorizationCode one-time authorization code
     * @return linked GitLab identity, including the author email
     */
    @SuppressWarnings({"PMD.AvoidRethrowingException", "PMD.PreserveStackTrace"})
    @Override
    public GitProviderIdentity exchange(String authorizationCode) {
        try {
            String accessToken = accessToken(requestToken(authorizationCode));
            return identityOf(requestUser(accessToken));
        } catch (ApiException e) {
            throw e;
        } catch (ResourceAccessException e) {
            LOG.warn("GitLab is unreachable: {}", e.getMessage());
            throw ApiException.providerUnavailable(GitProvider.GITLAB);
        } catch (RuntimeException e) {
            LOG.warn("GitLab exchange failed: {}", e.getClass().getName());
            throw ApiException.providerUnavailable(GitProvider.GITLAB);
        }
    }

    private TokenResponse requestToken(String authorizationCode) {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("client_id", props.clientId());
        form.add("client_secret", props.clientSecret());
        form.add("code", authorizationCode);
        form.add("grant_type", "authorization_code");
        // Required by GitLab: must match the redirect_uri of the consent URL.
        form.add("redirect_uri", props.redirectUri());
        TokenResponse token = rest.post().uri(baseUrl + TOKEN_PATH)
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(form)
                .retrieve()
                .onStatus(status -> status.value() == HttpStatus.BAD_REQUEST.value(),
                        (req, res) -> {
                            LOG.warn("GitLab rejected the token exchange with HTTP 400");
                            throw ApiException.invalidLinkState();
                        })
                .onStatus(status -> status.is4xxClientError() || status.is5xxServerError(),
                        (req, res) -> {
                            throw ApiException.providerUnavailable(GitProvider.GITLAB);
                        })
                .body(TokenResponse.class);
        if (token == null) {
            throw ApiException.providerUnavailable(GitProvider.GITLAB);
        }
        if (token.error() != null && !token.error().isBlank()) {
            throw ApiException.invalidLinkState();
        }
        return token;
    }

    private static String accessToken(TokenResponse token) {
        if (token.accessToken() == null || token.accessToken().isBlank()) {
            throw ApiException.providerUnavailable(GitProvider.GITLAB);
        }
        return token.accessToken();
    }

    private UserResponse requestUser(String accessToken) {
        UserResponse user = rest.get().uri(baseUrl + USER_PATH)
                .headers(h -> h.setBearerAuth(accessToken))
                .retrieve()
                .onStatus(status -> status.is4xxClientError() || status.is5xxServerError(),
                        (req, res) -> {
                            throw ApiException.providerUnavailable(GitProvider.GITLAB);
                        })
                .body(UserResponse.class);
        if (user == null) {
            throw ApiException.providerUnavailable(GitProvider.GITLAB);
        }
        return user;
    }

    /**
     * Builds the identity from the profile. The numeric id is the stable
     * identity; the e-mail must be the account's confirmed primary address.
     *
     * @param user profile returned by GitLab
     * @return the identity to link
     */
    private static GitProviderIdentity identityOf(UserResponse user) {
        if (user.id() == null || isBlank(user.username()) || isBlank(user.email())
                || isBlank(user.confirmedAt())) {
            throw ApiException.providerInvalidIdentity();
        }
        return new GitProviderIdentity(String.valueOf(user.id()), user.username(), user.email());
    }

    private String scope() {
        return isBlank(props.scope()) ? DEFAULT_SCOPE : props.scope().strip();
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static String normalizeBaseUrl(String configured) {
        if (isBlank(configured)) {
            return DEFAULT_BASE_URL;
        }
        String url = configured.strip();
        while (url.endsWith("/")) {
            url = url.substring(0, url.length() - 1);
        }
        return url;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record TokenResponse(
            @JsonProperty("access_token") String accessToken,
            String error) { }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record UserResponse(
            Long id,
            String username,
            String email,
            @JsonProperty("confirmed_at") String confirmedAt) { }
}
