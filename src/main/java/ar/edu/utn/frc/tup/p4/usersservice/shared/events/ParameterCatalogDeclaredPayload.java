package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

import java.util.List;

/**
 * Payload of {@code PARAMETER_CATALOG_DECLARED}: the full snapshot of the
 * parameters this service offers to the Backoffice (snake_case on the wire).
 *
 * @param ownerMicroservice owner id, equal to the Kafka record key
 * @param catalogVersion version of the declared list; only ever increases
 * @param parameters the full list, empty when the service owns none
 */
@SuppressWarnings("PMD.CommentSize")
public record ParameterCatalogDeclaredPayload(
        String ownerMicroservice,
        long catalogVersion,
        List<ParameterCatalogEntry> parameters) {

    /**
     * One declared parameter; names follow the Backoffice catalog contract.
     *
     * @param paramKey key, lowercase and prefixed with {@code t01.}
     * @param name readable name, in Spanish
     * @param description what it controls, in Spanish
     * @param parameterType {@code COURSE} or {@code SYSTEM}
     * @param scope {@code PLATFORM} or {@code ORGANIZATION}; a null value is
     *              read by the Backoffice as {@code ORGANIZATION}
     * @param valueType INTEGER, DECIMAL, BOOLEAN, STRING, OBJECT or ARRAY
     * @param defaultValue factory value, the one the code uses as fallback
     * @param validationRules declarative rules, or null
     * @param readiness {@code READY} or {@code PLANNED}
     */
    public record ParameterCatalogEntry(
            String paramKey,
            String name,
            String description,
            String parameterType,
            String scope,
            String valueType,
            Object defaultValue,
            Object validationRules,
            String readiness) {
    }
}
