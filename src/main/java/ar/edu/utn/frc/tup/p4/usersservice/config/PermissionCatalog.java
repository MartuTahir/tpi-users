package ar.edu.utn.frc.tup.p4.usersservice.config;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * The closed catalogue of person permissions, read once at startup from the
 * file compose generates. Separate from {@link ScopeCatalog}, which lists
 * service scopes. A new permission reaches Users with a redeploy.
 */
// The nested record's Javadoc keeps one @param per field, which does not fit six lines.
// GodClass: catalogue model, parser and validator are one cohesive file on purpose.
@SuppressWarnings({"PMD.CommentSize", "PMD.GodClass"})
public final class PermissionCatalog {

    /** {@code service.entity.action}: three lowercase parts, never a wildcard. */
    private static final Pattern CODE = Pattern.compile("^[a-z][a-z0-9-]*\\.[a-z][a-z0-9-]*\\.[a-z][a-z0-9-]*$");

    /** Who can hold a permission: accounts of an organization, or platform accounts. */
    private static final Set<String> SCOPES = Set.of("organization", "platform");

    /** Keys of the file root. */
    private static final Set<String> ROOT_KEYS = Set.of("revision", "permissions");

    /** Keys every permission has. */
    private static final Set<String> ENTRY_KEYS = Set.of("code", "label", "description", "scope", "service");

    /** System packs a new code of each scope may be seeded into; ADMIN also covers ORG_ADMIN. */
    private static final Map<String, Set<String>> DEFAULT_PACKS = Map.of(
            "organization", Set.of("STUDENT", "PROFESSOR", "GESTOR", "ADMIN"),
            "platform", Set.of("PLATFORM_SUPER_ADMIN", "PLATFORM_VIEWER"));

    /** Optional keys of a permission. */
    private static final Set<String> OPTIONAL_ENTRY_KEYS = Set.of("reason", "default_packs");

    /** Actions that need no justification; any other is a third action and carries a reason. */
    private static final Set<String> PLAIN_ACTIONS = Set.of("read", "write");

    /** Reads the file; only used while parsing. */
    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** Revision stamped by compose and verified against the content. */
    private final String fileRevision;

    /** Permissions by code. */
    private final Map<String, Entry> byCode;

    private PermissionCatalog(String verifiedRevision, List<Entry> entries) {
        this.fileRevision = verifiedRevision;
        this.byCode = entries.stream().collect(Collectors.toUnmodifiableMap(Entry::code, Function.identity()));
    }

    /**
     * One permission as declared in {@code registry/services.yml}.
     *
     * @param code {@code service.entity.action}
     * @param label Spanish name shown where packs are built
     * @param description Spanish explanation shown next to the label
     * @param scope {@code organization} or {@code platform}
     * @param service the service that declared it
     * @param reason why two roles differ today; required for a third action, otherwise {@code null}
     * @param labelEnglish optional English name from the i18n sidecar
     * @param descriptionEnglish optional English description from the i18n sidecar
     * @param defaultPacks the system packs a new code is seeded into, sorted; empty when none
     */
    public record Entry(String code, String label, String description, String scope, String service,
            String reason, String labelEnglish, String descriptionEnglish, List<String> defaultPacks) {

        /**
         * Canonical constructor that keeps the default packs immutable.
         *
         * @param code {@code service.entity.action}
         * @param label Spanish name shown where packs are built
         * @param description Spanish explanation shown next to the label
         * @param scope {@code organization} or {@code platform}
         * @param service the service that declared it
         * @param reason why two roles differ today; required for a third action, otherwise {@code null}
         * @param labelEnglish optional English name from the i18n sidecar
         * @param descriptionEnglish optional English description from the i18n sidecar
         * @param defaultPacks the system packs a new code is seeded into, sorted; empty when none
         */
        @SuppressWarnings({"PMD.CommentSize", "PMD.UnusedAssignment"})
        public Entry {
            defaultPacks = defaultPacks == null ? List.of() : List.copyOf(defaultPacks);
        }

        /** @return the English label, or the Spanish label when no translation is loaded */
        public String labelEn() {
            return labelEnglish == null ? label : labelEnglish;
        }

        /** @return the English description, or the Spanish description when no translation is loaded */
        public String descriptionEn() {
            return descriptionEnglish == null ? description : descriptionEnglish;
        }

        private Entry withEnglish(String translatedLabel, String translatedDescription) {
            return new Entry(code, label, description, scope, service, reason, translatedLabel, translatedDescription,
                    defaultPacks);
        }
    }

    /**
     * Returns the catalogue used when no file is configured: no permission exists.
     *
     * @return an empty catalogue with the revision of an empty list
     */
    public static PermissionCatalog empty() {
        return new PermissionCatalog(PermissionCatalogRevision.of(List.of()), List.of());
    }

    /**
     * Parses and validates the file content. Any problem fails with a message
     * that names it, so a bad file never becomes a half-loaded catalogue.
     *
     * @param json the content of {@code permissions.json}
     * @return the validated catalogue
     * @throws IllegalArgumentException when the content is not a valid catalogue
     */
    public static PermissionCatalog parse(String json) {
        JsonNode root = read(json);
        requireKeys(root, ROOT_KEYS, Set.of(), "the catalogue");
        String declared = text(root, "revision", "the catalogue");
        JsonNode permissions = root.get("permissions");
        if (!permissions.isArray()) {
            throw new IllegalArgumentException("permissions must be a list");
        }
        List<Entry> entries = new ArrayList<>();
        Set<String> codes = new HashSet<>();
        for (JsonNode node : permissions) {
            Entry entry = entry(node);
            if (!codes.add(entry.code())) {
                throw new IllegalArgumentException("permission '" + entry.code() + "' is declared twice");
            }
            entries.add(entry);
        }
        String actual = PermissionCatalogRevision.of(entries);
        if (!actual.equals(declared)) {
            throw new IllegalArgumentException("revision " + declared + " does not match the content (" + actual
                    + "): the file was edited or truncated");
        }
        return new PermissionCatalog(actual, List.copyOf(entries));
    }

    private static JsonNode read(String json) {
        try {
            JsonNode root = MAPPER.readTree(json);
            if (root == null || !root.isObject()) {
                throw new IllegalArgumentException("the catalogue must be a JSON object");
            }
            return root;
        } catch (IOException e) {
            throw new IllegalArgumentException("the catalogue is not valid JSON: " + e.getMessage(), e);
        }
    }

    private static Entry entry(JsonNode node) {
        if (!node.isObject()) {
            throw new IllegalArgumentException("each permission must be an object");
        }
        requireKeys(node, ENTRY_KEYS, OPTIONAL_ENTRY_KEYS, "permission " + node.path("code").asText("?"));
        String code = text(node, "code", "a permission");
        if (!CODE.matcher(code).matches()) {
            throw new IllegalArgumentException("invalid permission code '" + code + "'");
        }
        String where = "permission '" + code + "'";
        String scope = text(node, "scope", where);
        if (!SCOPES.contains(scope)) {
            throw new IllegalArgumentException(where + " has scope '" + scope + "', expected one of " + SCOPES);
        }
        String action = code.substring(code.lastIndexOf('.') + 1);
        String reason = node.has("reason") || !PLAIN_ACTIONS.contains(action) ? text(node, "reason", where) : null;
        return new Entry(code, text(node, "label", where), text(node, "description", where), scope,
                text(node, "service", where), reason, null, null, defaultPacks(node, scope, where));
    }

    private static List<String> defaultPacks(JsonNode node, String scope, String where) {
        JsonNode packs = node.get("default_packs");
        if (packs == null) {
            return List.of();
        }
        if (!packs.isArray() || packs.isEmpty()) {
            throw new IllegalArgumentException(where + " default_packs must be a non-empty list");
        }
        List<String> keys = new ArrayList<>();
        for (JsonNode pack : packs) {
            if (!pack.isTextual() || !DEFAULT_PACKS.get(scope).contains(pack.asText())) {
                throw new IllegalArgumentException(where + " default_packs names '" + pack.asText()
                        + "', expected one of " + DEFAULT_PACKS.get(scope));
            }
            if (keys.contains(pack.asText())) {
                throw new IllegalArgumentException(where + " repeats '" + pack.asText() + "' in default_packs");
            }
            keys.add(pack.asText());
        }
        // The revision hashes them as compose writes them: sorted.
        if (!keys.equals(keys.stream().sorted().toList())) {
            throw new IllegalArgumentException(where + " default_packs must be sorted");
        }
        return keys;
    }

    private static void requireKeys(JsonNode node, Set<String> required, Set<String> optional, String where) {
        Set<String> actual = new HashSet<>();
        for (Iterator<String> it = node.fieldNames(); it.hasNext();) {
            actual.add(it.next());
        }
        Set<String> allowed = new HashSet<>(required);
        allowed.addAll(optional);
        if (!actual.containsAll(required) || !allowed.containsAll(actual)) {
            throw new IllegalArgumentException(where + " must have the keys " + required
                    + (optional.isEmpty() ? "" : " and optionally " + optional) + ", found " + actual);
        }
    }

    private static String text(JsonNode node, String key, String where) {
        JsonNode value = node.get(key);
        if (value == null || !value.isTextual() || value.asText().isBlank()) {
            throw new IllegalArgumentException(where + " needs a non-empty text '" + key + "'");
        }
        return value.asText();
    }

    /**
     * Returns the revision of the loaded file.
     *
     * @return the verified SHA-256 revision
     */
    public String revision() {
        return fileRevision;
    }

    /**
     * Tells whether a permission exists.
     *
     * @param code the permission code
     * @return {@code true} when the catalogue declares it
     */
    public boolean contains(String code) {
        return byCode.containsKey(code);
    }

    /**
     * Looks a permission up.
     *
     * @param code the permission code
     * @return the permission, or empty when the catalogue does not declare it
     */
    public Optional<Entry> find(String code) {
        return Optional.ofNullable(byCode.get(code));
    }

    /**
     * Lists every declared code.
     *
     * @return the codes, in no particular order
     */
    public Set<String> codes() {
        return byCode.keySet();
    }

    /**
     * Lists every declared permission with its label and scope.
     *
     * @return the permissions, sorted by code
     */
    public List<Entry> entries() {
        return byCode.values().stream().sorted(java.util.Comparator.comparing(Entry::code)).toList();
    }

    /**
     * Applies the optional English sidecar generated by compose. The sidecar
     * must carry the same revision as this catalogue; absent codes use Spanish.
     *
     * @param json sidecar content
     * @return a catalogue with translations for matching codes
     */
    public PermissionCatalog withTranslations(String json) {
        PermissionCatalogTranslations.Translations translations = PermissionCatalogTranslations.parse(
                json, fileRevision, byCode.keySet());
        List<Entry> translated = entries().stream().map(entry -> {
            String label = translations.labels().get(entry.code());
            String description = translations.descriptions().get(entry.code());
            return label == null ? entry : entry.withEnglish(label, description);
        }).toList();
        return new PermissionCatalog(fileRevision, translated);
    }

    /**
     * Counts the declared permissions.
     *
     * @return how many permissions the catalogue holds
     */
    public int size() {
        return byCode.size();
    }
}
