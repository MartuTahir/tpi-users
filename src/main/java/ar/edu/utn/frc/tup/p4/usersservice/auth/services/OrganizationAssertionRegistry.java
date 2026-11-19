package ar.edu.utn.frc.tup.p4.usersservice.auth.services;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;

/** Reads the generated client registry's organization_assert metadata. */
@Component
public class OrganizationAssertionRegistry {

    /** Logger for denied assertions caused by a missing or unreadable registry. */
    private static final Logger LOG = LoggerFactory.getLogger(OrganizationAssertionRegistry.class);

    /** Index of the organization_assert field inside a registry line. */
    private static final int ASSERTION_FIELD_INDEX = 3;

    /** Maximum number of whitespace-separated fields read from a registry line. */
    private static final int REGISTRY_FIELD_LIMIT = 4;

    /** Generated registry file. */
    private final Path path;

    /** Parses the organization_assert JSON payload. */
    private final ObjectMapper mapper = new ObjectMapper();

    /**
     * Creates the registry reader.
     *
     * @param assertionsPath generated registry file
     */
    public OrganizationAssertionRegistry(
            @Value("${users.organization-assertions.path:${ORGANIZATION_ASSERTIONS_PATH:/registry/generated/clients.txt}}")
            String assertionsPath) {
        this.path = Path.of(assertionsPath);
    }

    /** Checks that the client may request these scopes with an organization.
     * @param clientId service client identifier
     * @param audience token audience
     * @param scopes requested scopes
     * @return true only when the registry grants the complete request
     */
    public boolean permits(String clientId, String audience, Set<String> scopes) {
        if (clientId == null || audience == null || scopes == null || scopes.isEmpty()) {
            return false;
        }
        try {
            for (String line : Files.readAllLines(path, StandardCharsets.UTF_8)) {
                Optional<Boolean> decision = decisionFor(line, clientId, audience, scopes);
                if (decision.isPresent()) {
                    return decision.get();
                }
            }
        } catch (IOException | RuntimeException failure) {
            LOG.warn("Organization assertion registry unreadable, request denied: {}",
                    failure.getClass().getSimpleName());
            return false;
        }
        LOG.warn("Organization assertion registry has no entry for the requested client, request denied");
        return false;
    }

    private Optional<Boolean> decisionFor(String line, String clientId, String audience, Set<String> scopes)
            throws IOException {
        if (line.isBlank() || line.startsWith("#")) {
            return Optional.empty();
        }
        String[] fields = line.trim().split("\\s+", REGISTRY_FIELD_LIMIT);
        if (fields.length <= ASSERTION_FIELD_INDEX || !clientId.equals(fields[0])
                || !fields[ASSERTION_FIELD_INDEX].startsWith("organization_assert=")) {
            return Optional.empty();
        }
        JsonNode assertion = mapper.readTree(fields[ASSERTION_FIELD_INDEX]
                .substring("organization_assert=".length()));
        JsonNode allowedScopes = assertion.path("audiences").path(audience);
        if (!allowedScopes.isArray()) {
            return Optional.of(false);
        }
        Set<String> exact = StreamSupport.stream(allowedScopes.spliterator(), false)
                .filter(JsonNode::isTextual).map(JsonNode::textValue).collect(Collectors.toSet());
        return Optional.of(exact.stream().noneMatch(scope -> scope.contains("*")) && exact.containsAll(scopes));
    }
}
