package ar.edu.utn.frc.tup.p4.usersservice.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.Name;

import java.time.Duration;

/**
 * Outbound calls to Backoffice (Tema 12) for global parameters, always through
 * the gateway.
 *
 * @param baseUrl the gateway base URL
 * @param parametersPath the parameter endpoint path, with the key appended
 * @param audience the destination service named in the token
 * @param scope the scope the parameter read needs
 * @param domainKey the parameter key holding the institutional domains
 * @param timeout connect and read timeout for one call
 */
// Six components need six @param tags; the Javadoc size cap cannot fit them.
@SuppressWarnings("PMD.CommentSize")
@ConfigurationProperties(prefix = "users.backoffice")
public record BackofficeClientProperties(
        @Name("base-url") String baseUrl,
        @Name("parameters-path") String parametersPath,
        String audience,
        String scope,
        @Name("domain-key") String domainKey,
        Duration timeout) {
}
