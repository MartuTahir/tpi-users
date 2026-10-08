package ar.edu.utn.frc.tup.p4.usersservice.shared.google;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.jwk.source.JWKSourceBuilder;
import com.nimbusds.jose.proc.SecurityContext;
import com.nimbusds.jose.util.DefaultResourceRetriever;

import java.io.IOException;
import java.net.URI;
import java.net.URL;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.function.Supplier;

/**
 * Google's signing keys. The address of the key set comes from Google's
 * discovery document ({@code jwks_uri}) the first time a token is verified;
 * after that the Nimbus key source caches and refreshes the keys. A failure to
 * reach Google is not cached, so the next token tries again.
 */
final class GoogleSigningKeys implements Supplier<JWKSource<SecurityContext>> {

    /** Where Google publishes the address of its signing keys. */
    static final String DISCOVERY_URL = "https://accounts.google.com/.well-known/openid-configuration";
    /** Connect and read timeout for every call to Google. */
    private static final int TIMEOUT_MILLIS = 3000;
    /** The only status that carries the discovery document. */
    private static final int HTTP_OK = 200;
    /** Largest key set or discovery document accepted, in bytes. */
    private static final int MAX_BYTES = 512 * 1024;

    /** Reads the discovery document. */
    private final ObjectMapper mapper;
    /** The cached key source, or {@code null} until the first successful call. */
    private volatile JWKSource<SecurityContext> source;

    /** Creates the supplier. Nothing is fetched until the first token is verified. */
    GoogleSigningKeys() {
        this.mapper = new ObjectMapper();
    }

    @Override
    public JWKSource<SecurityContext> get() {
        JWKSource<SecurityContext> current = source;
        if (current != null) {
            return current;
        }
        synchronized (this) {
            if (source == null) {
                source = build(jwksUri());
            }
            return source;
        }
    }

    private static JWKSource<SecurityContext> build(URL jwksUri) {
        return JWKSourceBuilder.create(jwksUri,
                new DefaultResourceRetriever(TIMEOUT_MILLIS, TIMEOUT_MILLIS, MAX_BYTES)).build();
    }

    private URL jwksUri() {
        HttpRequest request = HttpRequest.newBuilder(URI.create(DISCOVERY_URL))
                .timeout(Duration.ofMillis(TIMEOUT_MILLIS)).GET().build();
        try (HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(TIMEOUT_MILLIS)).build()) {
            HttpResponse<byte[]> response = client.send(request, HttpResponse.BodyHandlers.ofByteArray());
            if (response.statusCode() != HTTP_OK || response.body().length > MAX_BYTES) {
                throw new IllegalStateException("Google discovery answered " + response.statusCode());
            }
            JsonNode document = mapper.readTree(response.body());
            URI uri = URI.create(document.path("jwks_uri").asText(""));
            if (!"https".equals(uri.getScheme())) {
                throw new IllegalStateException("Google discovery has no https jwks_uri");
            }
            return uri.toURL();
        } catch (IOException failure) {
            throw new IllegalStateException("Could not read Google discovery", failure);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted reading Google discovery", interrupted);
        }
    }
}
