package ar.edu.utn.frc.tup.p4.usersservice.config;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The revision must equal what compose's {@code render_registry.py} computes, so the canonical JSON
 * (sorted keys, compact, ASCII only) is pinned here byte for byte.
 */
class PermissionCatalogRevisionTest {

    private static PermissionCatalog.Entry entry(String label, String reason, List<String> packs) {
        return new PermissionCatalog.Entry("users.user.read", label, "Desc", "organization", "users", reason,
                null, null, packs);
    }

    private static String sha256(String json) throws Exception {
        return HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(json.getBytes(StandardCharsets.US_ASCII)));
    }

    @Test
    void an_empty_list_hashes_the_empty_json_array() throws Exception {
        assertThat(PermissionCatalogRevision.of(List.of())).isEqualTo(sha256("[]"));
    }

    @Test
    void optional_fields_are_omitted_and_keys_are_sorted() throws Exception {
        String expected = "[{\"code\":\"users.user.read\",\"description\":\"Desc\",\"label\":\"Lbl\","
                + "\"scope\":\"organization\",\"service\":\"users\"}]";
        assertThat(PermissionCatalogRevision.of(List.of(entry("Lbl", null, List.of()))))
                .isEqualTo(sha256(expected));
    }

    @Test
    void reason_and_default_packs_are_emitted_in_their_sorted_position() throws Exception {
        String expected = "[{\"code\":\"users.user.read\",\"default_packs\":[\"a\",\"b\"],\"description\":\"Desc\","
                + "\"label\":\"Lbl\",\"reason\":\"why\",\"scope\":\"organization\",\"service\":\"users\"}]";
        assertThat(PermissionCatalogRevision.of(List.of(entry("Lbl", "why", List.of("a", "b")))))
                .isEqualTo(sha256(expected));
    }

    @Test
    void non_ascii_and_control_characters_are_escaped_like_python_json_dumps() throws Exception {
        String expected = "[{\"code\":\"users.user.read\",\"description\":\"Desc\","
                + "\"label\":\"Edici\\u00f3n \\\"x\\\" \\\\ \\n\\t\\u0001\\u007f\","
                + "\"scope\":\"organization\",\"service\":\"users\"}]";
        String label = "Edición \"x\" \\ \n\t\u0001\u007f";
        assertThat(PermissionCatalogRevision.of(List.of(entry(label, null, List.of()))))
                .isEqualTo(sha256(expected));
    }

    @Test
    void entries_are_comma_separated_and_order_sensitive() {
        var a = entry("A", null, List.of());
        var b = entry("B", null, List.of());
        assertThat(PermissionCatalogRevision.of(List.of(a, b)))
                .isNotEqualTo(PermissionCatalogRevision.of(List.of(b, a)))
                .matches("[0-9a-f]{64}");
    }
}
