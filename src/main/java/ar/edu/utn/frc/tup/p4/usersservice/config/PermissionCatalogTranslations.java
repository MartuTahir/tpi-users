package ar.edu.utn.frc.tup.p4.usersservice.config;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;

/** Parses the optional English sidecar for the permission catalogue. */
final class PermissionCatalogTranslations {

    /** Property that identifies a permission in either generated file. */
    private static final String CODE = "code";

    /** Required translation item keys. */
    private static final Set<String> ENTRY_KEYS = Set.of(CODE, "label_en", "description_en");

    /** JSON parser used at startup. */
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private PermissionCatalogTranslations() { }

    /** Translations indexed by permission code.
     * @param labels English labels
     * @param descriptions English descriptions
     */
    record Translations(Map<String, String> labels, Map<String, String> descriptions) { }

    /** Parses the sidecar for one permission revision.
     * @param json sidecar content
     * @param revision expected permission revision
     * @param codes known permission codes
     * @return translations for known permission codes
     */
    static Translations parse(String json, String revision, Set<String> codes) {
        JsonNode root = read(json);
        requireKeys(root, Set.of("revision", "permissions"), "the translation catalogue");
        String declared = text(root, "revision", "the translation catalogue");
        if (!declared.equals(revision)) {
            throw new IllegalArgumentException("translation revision " + declared
                    + " does not match permission catalogue revision " + revision);
        }
        JsonNode items = root.get("permissions");
        if (!items.isArray()) {
            throw new IllegalArgumentException("translation permissions must be a list");
        }
        Map<String, String> labels = new HashMap<>();
        Map<String, String> descriptions = new HashMap<>();
        for (JsonNode item : items) {
            if (!item.isObject()) {
                throw new IllegalArgumentException("each translation must be an object");
            }
            requireKeys(item, ENTRY_KEYS, "a permission translation");
            String code = text(item, CODE, "a permission translation");
            if (codes.contains(code)) {
                if (labels.putIfAbsent(code, text(item, "label_en", code)) != null) {
                    throw new IllegalArgumentException("permission translation '" + code + "' is declared twice");
                }
                descriptions.put(code, text(item, "description_en", code));
            }
        }
        return new Translations(Map.copyOf(labels), Map.copyOf(descriptions));
    }

    private static JsonNode read(String json) {
        try {
            JsonNode root = MAPPER.readTree(json);
            if (root == null || !root.isObject()) {
                throw new IllegalArgumentException("the translation catalogue must be a JSON object");
            }
            return root;
        } catch (IOException e) {
            throw new IllegalArgumentException("the translation catalogue is not valid JSON: " + e.getMessage(), e);
        }
    }

    private static void requireKeys(JsonNode node, Set<String> required, String where) {
        Set<String> actual = new java.util.HashSet<>();
        for (Iterator<String> it = node.fieldNames(); it.hasNext();) {
            actual.add(it.next());
        }
        if (!actual.containsAll(required) || !required.containsAll(actual)) {
            throw new IllegalArgumentException(where + " must have the keys " + required + ", found " + actual);
        }
    }

    private static String text(JsonNode node, String key, String where) {
        JsonNode value = node.get(key);
        if (value == null || !value.isTextual() || value.asText().isBlank()) {
            throw new IllegalArgumentException(where + " needs a non-empty text '" + key + "'");
        }
        return value.asText();
    }
}
