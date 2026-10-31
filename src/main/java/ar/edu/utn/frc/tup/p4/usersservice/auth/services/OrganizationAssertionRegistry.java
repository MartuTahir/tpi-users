package ar.edu.utn.frc.tup.p4.usersservice.auth.services;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;

/** Reads the generated client registry's organization_assert metadata. */
@Component
public class OrganizationAssertionRegistry {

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

    /** Checks that the client may request every exact scope for this audience with an organization.
     * @param clientId service client identifier
     * @param audience token audience
     * @param scopes requested scopes
     * @return true only when generated registry metadata grants the complete request
     */
    public boolean permits(String clientId, String audience, Set<String> scopes) {
        if (clientId == null || audience == null || scopes == null || scopes.isEmpty()) {
            return false;
        }
        try {
            for (String line : Files.readAllLines(path, StandardCharsets.UTF_8)) {
                if (line.isBlank() || line.startsWith("#")) {
                    continue;
                }
                String[] fields = line.trim().split("\\s+", REGISTRY_FIELD_LIMIT);
                if (fields.length <= ASSERTION_FIELD_INDEX || !clientId.equals(fields[0])
                        || !fields[ASSERTION_FIELD_INDEX].startsWith("organization_assert=")) {
                    continue;
                }
                JsonNode assertion = mapper.readTree(fields[ASSERTION_FIELD_INDEX]
                        .substring("organization_assert=".length()));
                JsonNode allowedScopes = assertion.path("audiences").path(audience);
                if (!allowedScopes.isArray()) {
                    return false;
                }
                Set<String> exact = java.util.stream.StreamSupport.stream(allowedScopes.spliterator(), false)
                        .filter(JsonNode::isTextual).map(JsonNode::textValue)
                        .collect(java.util.stream.Collectors.toSet());
                return exact.stream().noneMatch(scope -> scope.contains("*")) && exact.containsAll(scopes);
            }
        } catch (IOException | RuntimeException ignored) {
            return false;
        }
        return false;
    }
}
