package ar.edu.utn.frc.tup.p4.usersservice.users.providers.bitbucket;

import ar.edu.utn.frc.tup.p4.usersservice.config.BitbucketProviderProperties;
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
import java.util.List;

/**
 * Bitbucket Cloud implementation of {@link GitProviderClient}.
 * The access token and the refresh token are used once to read the account
 * and then discarded (DEC-BB-11). A rejected token exchange is logged as a
 * warning. The secret, the code, the tokens, and the email are not.
 */
@Component
@ConditionalOnExpression(BitbucketProviderProperties.ACTIVE_CONDITION)
@SuppressWarnings("PMD.GodClass")
public class BitbucketProviderClient implements GitProviderClient {

    /** Logger for provider failures that do not expose credentials. */
    private static final Logger LOG = LoggerFactory.getLogger(BitbucketProviderClient.class);

    /** Bitbucket consent endpoint path. */
    private static final String AUTHORIZE_PATH = "/site/oauth2/authorize";

    /** Bitbucket token endpoint path. */
    private static final String TOKEN_PATH = "/site/oauth2/access_token";

    /** Bitbucket current-user endpoint path. */
    private static final String USER_PATH = "/2.0/user";

    /** Bitbucket email endpoint path. */
    private static final String EMAILS_PATH = "/2.0/user/emails";

    /** Maximum duration allowed to establish a provider connection. */
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(5);

    /** Maximum duration allowed to receive a provider response. */
    private static final Duration READ_TIMEOUT = Duration.ofSeconds(10);

    /** Bitbucket linking configuration. */
    private final BitbucketProviderProperties props;

    /** HTTP client used for Bitbucket API requests. */
    private final RestClient rest;

    /** Base URL for Bitbucket browser and token endpoints. */
    private final String webBase;

    /** Base URL for the Bitbucket REST API. */
    private final String apiBase;

    /**
     * Creates a Bitbucket client using the production endpoints.
     *
     * @param properties Bitbucket linking configuration
     */
    @Autowired
    public BitbucketProviderClient(BitbucketProviderProperties properties) {
        this(properties, "https://bitbucket.org", "https://api.bitbucket.org");
    }

    /**
     * Creates a client against custom endpoints for testing.
     *
     * @param properties Bitbucket linking configuration
     * @param webBaseUrl base URL for browser and token endpoints
     * @param apiBaseUrl base URL for the REST API
     */
    BitbucketProviderClient(BitbucketProviderProperties properties, String webBaseUrl,
                            String apiBaseUrl) {
        this.props = properties;
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT).build());
        factory.setReadTimeout(READ_TIMEOUT);
        this.rest = RestClient.builder().requestFactory(factory).build();
        this.webBase = webBaseUrl;
        this.apiBase = apiBaseUrl;
    }

    /**
     * Returns this client's provider.
     *
     * @return Bitbucket
     */
    @Override
    public GitProvider provider() {
        return GitProvider.BITBUCKET;
    }

    /**
     * Builds the consent URL. DEC-BB-01: no {@code scope} parameter. Permissions
     * are the consumer's (account and email), not part of each grant.
     *
     * @param state anti-forgery state value
     * @return provider authorization URI
     */
    @Override
    public URI authorizationUrl(String state) {
        return UriComponentsBuilder.fromUriString(webBase + AUTHORIZE_PATH)
                .queryParam("client_id", props.clientId())
                .queryParam("response_type", "code")
                .queryParam("state", state)
                .queryParam("redirect_uri", props.redirectUri())
                .encode()
                .build()
                .toUri();
    }

    /**
     * Exchanges the code for the identity and its confirmed email.
     * The access token and the refresh token are not stored.
     *
     * @param authorizationCode one-time authorization code
     * @return linked Bitbucket identity, including the author email
     */
    @SuppressWarnings({"PMD.AvoidRethrowingException", "PMD.PreserveStackTrace"})
    @Override
    public GitProviderIdentity exchange(String authorizationCode) {
        try {
            String accessToken = accessToken(requestToken(authorizationCode));
            UserResponse user = requestUser(accessToken);
            return new GitProviderIdentity(requireUuid(user), displayName(user),
                    confirmedEmail(requestEmails(accessToken)));
        } catch (ApiException e) {
            throw e;
        } catch (ResourceAccessException e) {
            LOG.warn("Bitbucket is unreachable: {}", e.getMessage());
            throw ApiException.providerUnavailable(GitProvider.BITBUCKET);
        } catch (RuntimeException e) {
            LOG.warn("Bitbucket exchange failed: {}", e.getClass().getName());
            throw ApiException.providerUnavailable(GitProvider.BITBUCKET);
        }
    }

    private TokenResponse requestToken(String authorizationCode) {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("grant_type", "authorization_code");
        form.add("code", authorizationCode);
        // Required when the consent URL included redirect_uri (RFC 6749).
        form.add("redirect_uri", props.redirectUri());
        TokenResponse token = rest.post().uri(webBase + TOKEN_PATH)
                .headers(h -> h.setBasicAuth(props.clientId(), props.clientSecret()))
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(form)
                .retrieve()
                .onStatus(status -> status.value() == HttpStatus.BAD_REQUEST.value(),
                        (req, res) -> {
                            LOG.warn("Bitbucket rejected the token exchange with HTTP 400");
                            throw ApiException.invalidLinkState();
                        })
                .onStatus(status -> status.is4xxClientError() || status.is5xxServerError(),
                        (req, res) -> {
                            throw ApiException.providerUnavailable(GitProvider.BITBUCKET);
                        })
                .body(TokenResponse.class);
        if (token == null) {
            throw ApiException.providerUnavailable(GitProvider.BITBUCKET);
        }
        if (token.error() != null && !token.error().isBlank()) {
            throw ApiException.invalidLinkState();
        }
        return token;
    }

    private static String accessToken(TokenResponse token) {
        if (token.accessToken() == null || token.accessToken().isBlank()) {
            throw ApiException.providerUnavailable(GitProvider.BITBUCKET);
        }
        return token.accessToken();
    }

    private UserResponse requestUser(String accessToken) {
        UserResponse user = rest.get().uri(apiBase + USER_PATH)
                .headers(h -> h.setBearerAuth(accessToken))
                .retrieve()
                .onStatus(status -> status.is4xxClientError() || status.is5xxServerError(),
                        (req, res) -> {
                            throw ApiException.providerUnavailable(GitProvider.BITBUCKET);
                        })
                .body(UserResponse.class);
        if (user == null) {
            throw ApiException.providerUnavailable(GitProvider.BITBUCKET);
        }
        return user;
    }

    private EmailsResponse requestEmails(String accessToken) {
        EmailsResponse emails = rest.get().uri(apiBase + EMAILS_PATH)
                .headers(h -> h.setBearerAuth(accessToken))
                .retrieve()
                .onStatus(status -> status.is4xxClientError() || status.is5xxServerError(),
                        (req, res) -> {
                            throw ApiException.providerUnavailable(GitProvider.BITBUCKET);
                        })
                .body(EmailsResponse.class);
        if (emails == null) {
            throw ApiException.providerUnavailable(GitProvider.BITBUCKET);
        }
        return emails;
    }

    private static String requireUuid(UserResponse user) {
        if (user.uuid() == null || user.uuid().isBlank()) {
            throw ApiException.providerInvalidIdentity();
        }
        return user.uuid();
    }

    /**
     * Nickname, or the display name when the nickname is empty.
     *
     * @param user profile returned by Bitbucket
     * @return the name to show for the link
     */
    private static String displayName(UserResponse user) {
        if (user.nickname() != null && !user.nickname().isBlank()) {
            return user.nickname();
        }
        if (user.displayName() != null && !user.displayName().isBlank()) {
            return user.displayName();
        }
        throw ApiException.providerInvalidIdentity();
    }

    /**
     * Primary confirmed email, else the first confirmed one.
     *
     * @param emails emails returned by Bitbucket
     * @return the confirmed address stored as the commit author
     */
    private static String confirmedEmail(EmailsResponse emails) {
        String firstConfirmed = null;
        if (emails.values() != null) {
            for (EmailEntry entry : emails.values()) {
                if (entry == null || entry.email() == null || entry.email().isBlank()
                        || !entry.confirmed()) {
                    continue;
                }
                if (entry.primary()) {
                    return entry.email();
                }
                if (firstConfirmed == null) {
                    firstConfirmed = entry.email();
                }
            }
        }
        if (firstConfirmed == null) {
            throw ApiException.providerInvalidIdentity();
        }
        return firstConfirmed;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record TokenResponse(
            @JsonProperty("access_token") String accessToken,
            String error) { }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record UserResponse(
            String uuid,
            String nickname,
            @JsonProperty("display_name") String displayName) { }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record EmailsResponse(List<EmailEntry> values) { }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record EmailEntry(
            String email,
            @JsonProperty("is_primary") boolean primary,
            @JsonProperty("is_confirmed") boolean confirmed) { }
}
