package ar.edu.utn.frc.tup.p4.usersservice.auth.services;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Set;

/** Reads the generated client registry's organization_assert metadata. */
@Component
public class OrganizationAssertionRegistry {
    private final Path path;
    private final ObjectMapper mapper = new ObjectMapper();

    public OrganizationAssertionRegistry(@Value("${users.organization-assertions.path:${ORGANIZATION_ASSERTIONS_PATH:/registry/generated/clients.txt}}")
                                        String path) {
        this.path = Path.of(path);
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
                String[] fields = line.trim().split("\\s+", 4);
                if (fields.length < 4 || !clientId.equals(fields[0])
                        || !fields[3].startsWith("organization_assert=")) {
                    continue;
                }
                JsonNode assertion = mapper.readTree(fields[3].substring("organization_assert=".length()));
                JsonNode allowedScopes = assertion.path("audiences").path(audience);
                if (!allowedScopes.isArray()) {
                    return false;
                }
                Set<String> exact = java.util.stream.StreamSupport.stream(allowedScopes.spliterator(), false)
                        .filter(JsonNode::isTextual).map(JsonNode::textValue).collect(java.util.stream.Collectors.toSet());
                return exact.stream().noneMatch(scope -> scope.contains("*")) && exact.containsAll(scopes);
            }
        } catch (IOException | RuntimeException ignored) {
            return false;
        }
        return false;
    }
}
