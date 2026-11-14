package ar.edu.utn.frc.tup.p4.usersservice.config;

import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Strict parsing of the English sidecar: a bad file must stop startup, never be half-applied. */
class PermissionCatalogTranslationsTest {

    private static final Set<String> CODES = Set.of("users.user.read", "users.user.write");

    private static String item(String code) {
        return "{\"code\":\"" + code + "\",\"label_en\":\"L " + code + "\",\"description_en\":\"D " + code + "\"}";
    }

    private static String file(String revision, String... items) {
        return "{\"revision\":\"" + revision + "\",\"permissions\":[" + String.join(",", items) + "]}";
    }

    @Test
    void parses_labels_and_descriptions_by_code() {
        var t = PermissionCatalogTranslations.parse(file("r1", item("users.user.read")), "r1", CODES);
        assertThat(t.labels()).containsEntry("users.user.read", "L users.user.read");
        assertThat(t.descriptions()).containsEntry("users.user.read", "D users.user.read");
    }

    @Test
    void ignores_translations_for_codes_the_catalogue_does_not_know() {
        var t = PermissionCatalogTranslations.parse(file("r1", item("other.code.x")), "r1", CODES);
        assertThat(t.labels()).isEmpty();
        assertThat(t.descriptions()).isEmpty();
    }

    @Test
    void a_stale_revision_is_rejected() {
        assertThatThrownBy(() -> PermissionCatalogTranslations.parse(file("old"), "new", CODES))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("old").hasMessageContaining("new");
    }

    @Test
    void a_duplicated_code_is_rejected() {
        assertThatThrownBy(() -> PermissionCatalogTranslations.parse(
                file("r1", item("users.user.read"), item("users.user.read")), "r1", CODES))
                .hasMessageContaining("declared twice");
    }

    @Test
    void duplicates_of_unknown_codes_are_not_reported() {
        var t = PermissionCatalogTranslations.parse(file("r1", item("zzz.a.b"), item("zzz.a.b")), "r1", CODES);
        assertThat(t.labels()).isEmpty();
    }

    @Test
    void invalid_json_is_rejected_with_a_clear_message() {
        assertThatThrownBy(() -> PermissionCatalogTranslations.parse("{not json", "r1", CODES))
                .hasMessageContaining("not valid JSON");
    }

    @Test
    void a_non_object_root_is_rejected() {
        assertThatThrownBy(() -> PermissionCatalogTranslations.parse("[]", "r1", CODES))
                .hasMessageContaining("must be a JSON object");
    }

    @Test
    void unexpected_or_missing_root_keys_are_rejected() {
        assertThatThrownBy(() -> PermissionCatalogTranslations.parse("{\"revision\":\"r1\"}", "r1", CODES))
                .hasMessageContaining("must have the keys");
        assertThatThrownBy(() -> PermissionCatalogTranslations.parse(
                "{\"revision\":\"r1\",\"permissions\":[],\"extra\":1}", "r1", CODES))
                .hasMessageContaining("must have the keys");
    }

    @Test
    void permissions_must_be_a_list_of_objects() {
        assertThatThrownBy(() -> PermissionCatalogTranslations.parse(
                "{\"revision\":\"r1\",\"permissions\":{}}", "r1", CODES))
                .hasMessageContaining("must be a list");
        assertThatThrownBy(() -> PermissionCatalogTranslations.parse(
                "{\"revision\":\"r1\",\"permissions\":[\"x\"]}", "r1", CODES))
                .hasMessageContaining("must be an object");
    }

    @Test
    void an_item_with_a_blank_or_non_text_field_is_rejected() {
        String blank = "{\"code\":\"users.user.read\",\"label_en\":\" \",\"description_en\":\"d\"}";
        String number = "{\"code\":\"users.user.read\",\"label_en\":\"l\",\"description_en\":3}";
        assertThatThrownBy(() -> PermissionCatalogTranslations.parse(file("r1", blank), "r1", CODES))
                .hasMessageContaining("label_en");
        assertThatThrownBy(() -> PermissionCatalogTranslations.parse(file("r1", number), "r1", CODES))
                .hasMessageContaining("description_en");
    }

    @Test
    void an_item_with_an_extra_key_is_rejected() {
        String extra = "{\"code\":\"users.user.read\",\"label_en\":\"l\",\"description_en\":\"d\",\"x\":1}";
        assertThatThrownBy(() -> PermissionCatalogTranslations.parse(file("r1", extra), "r1", CODES))
                .hasMessageContaining("a permission translation must have the keys");
    }
}
