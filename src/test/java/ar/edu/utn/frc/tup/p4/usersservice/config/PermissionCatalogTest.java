package ar.edu.utn.frc.tup.p4.usersservice.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PermissionCatalogTest {

    private static final String EMPTY_REVISION = "4f53cda18c2baa0c0354bb5f9a3ecbe5ed12ab4d8e11ba873c2f11161202b945";

    private static String resource(String name) throws IOException {
        try (InputStream in = PermissionCatalogTest.class.getResourceAsStream("/permission-catalog/" + name)) {
            // A checkout with CRLF endings (Windows) would break the text replacements the tests make.
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).replace("\r\n", "\n");
        }
    }

    @Test
    void acceptsTheFileComposeRendersAndVerifiesItsRevision() throws IOException {
        PermissionCatalog catalog = PermissionCatalog.parse(resource("rendered-by-compose.json"));

        assertThat(catalog.revision()).isEqualTo("3c7719e4493ee47e7b454443146e01f812bad89107732284e052f8413149b9f8");
        assertThat(catalog.codes()).containsExactlyInAnyOrder("course.cohort.read", "course.cohort.write",
                "platform.organization.write", "users.whitelist-requests.resolve");
        assertThat(catalog.find("course.cohort.read")).get()
                .extracting(PermissionCatalog.Entry::label, PermissionCatalog.Entry::scope,
                        PermissionCatalog.Entry::service)
                .containsExactly("Curso: ver", "organization", "course-service");
        assertThat(catalog.find("platform.organization.write")).get()
                .extracting(PermissionCatalog.Entry::description)
                .isEqualTo("Dar de alta organizaciones \"nuevas\" \\ ¿ñ? 😀 con\ttab");
    }

    @Test
    void appliesEnglishSidecarAndFallsBackForMissingCodes() throws IOException {
        PermissionCatalog catalog = PermissionCatalog.parse(resource("rendered-by-compose.json"));
        String sidecar = "{\"revision\":\"3c7719e4493ee47e7b454443146e01f812bad89107732284e052f8413149b9f8\","
                + "\"permissions\":[{\"code\":\"course.cohort.read\",\"label_en\":\"Read cohorts\","
                + "\"description_en\":\"Read cohort details.\"}]}";

        PermissionCatalog translated = catalog.withTranslations(sidecar);

        assertThat(translated.find("course.cohort.read")).get()
                .extracting(PermissionCatalog.Entry::labelEn, PermissionCatalog.Entry::descriptionEn)
                .containsExactly("Read cohorts", "Read cohort details.");
        assertThat(translated.find("course.cohort.write")).get()
                .extracting(PermissionCatalog.Entry::labelEn, PermissionCatalog.Entry::descriptionEn)
                .containsExactly("Curso: crear y editar", "Crear, editar, activar y archivar cursos y sus contenidos");
        assertThat(catalog.find("course.cohort.read")).get().extracting(PermissionCatalog.Entry::labelEn)
                .isEqualTo("Curso: ver");
    }

    @Test
    void rejectsEnglishSidecarWithAnotherRevision() throws IOException {
        PermissionCatalog catalog = PermissionCatalog.parse(resource("rendered-by-compose.json"));

        assertThatThrownBy(() -> catalog.withTranslations("{\"revision\":\"stale\",\"permissions\":[]}"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("does not match permission catalogue revision");
    }

    @Test
    void aThirdActionCarriesItsReasonAndAPlainOneDoesNot() throws IOException {
        PermissionCatalog catalog = PermissionCatalog.parse(resource("rendered-by-compose.json"));

        assertThat(catalog.find("users.whitelist-requests.resolve")).get()
                .extracting(PermissionCatalog.Entry::reason)
                .isEqualTo("GESTOR and ADMIN resolve requests; PROFESSOR only creates them");
        assertThat(catalog.find("course.cohort.read")).get().extracting(PermissionCatalog.Entry::reason).isNull();
    }

    @Test
    void aThirdActionWithoutAReasonIsRejected() {
        assertThatThrownBy(() -> PermissionCatalog.parse(catalogWith("users.users.resolve", "organization")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("needs a non-empty text 'reason'");
    }

    @Test
    void aBlankReasonIsRejectedEvenOnAPlainAction() {
        String content = catalogWith("course.cohort.read", "organization")
                .replace("\"service\":\"s\"", "\"service\":\"s\",\"reason\":\" \"");

        assertThatThrownBy(() -> PermissionCatalog.parse(content))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("needs a non-empty text 'reason'");
    }

    @Test
    void anEmptyCatalogueIsValidAndHasTheRevisionOfAnEmptyList() throws IOException {
        PermissionCatalog parsed = PermissionCatalog.parse(resource("empty-rendered-by-compose.json"));

        assertThat(parsed.size()).isZero();
        assertThat(parsed.revision()).isEqualTo(EMPTY_REVISION);
        assertThat(PermissionCatalog.empty().revision()).isEqualTo(EMPTY_REVISION);
        assertThat(PermissionCatalog.empty().contains("course.cohort.read")).isFalse();
    }

    @Test
    void unknownCodesAreNotFound() throws IOException {
        PermissionCatalog catalog = PermissionCatalog.parse(resource("rendered-by-compose.json"));

        assertThat(catalog.contains("course.cohort.delete")).isFalse();
        assertThat(catalog.find("course.cohort.delete")).isEmpty();
    }

    @Test
    void aRevisionThatDoesNotMatchTheContentIsRejected() throws IOException {
        String edited = resource("rendered-by-compose.json").replace("Curso: ver", "Curso: mirar");

        assertThatThrownBy(() -> PermissionCatalog.parse(edited))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("does not match the content");
    }

    @Test
    void aTruncatedFileIsRejected() throws IOException {
        String content = resource("rendered-by-compose.json");

        assertThatThrownBy(() -> PermissionCatalog.parse(content.substring(0, content.length() / 2)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("not valid JSON");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "",
            "[]",
            "{\"revision\":\"x\"}",
            "{\"revision\":\"x\",\"permissions\":{}}",
            "{\"revision\":\"x\",\"permissions\":[],\"extra\":1}",
            "{\"revision\":\"\",\"permissions\":[]}",
            "{\"revision\":\"x\",\"permissions\":[\"course.cohort.read\"]}"
    })
    void aWrongShapeIsRejected(String content) {
        assertThatThrownBy(() -> PermissionCatalog.parse(content)).isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"course.cohort", "course.cohort.write.all", "course.*.read", "*", "Course.cohort.read"})
    void aCodeThatIsNotThreeLowercasePartsIsRejected(String code) {
        String content = catalogWith(code, "organization");

        assertThatThrownBy(() -> PermissionCatalog.parse(content))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("invalid permission code");
    }

    @Test
    void aScopeOutsideTheClosedSetIsRejected() {
        assertThatThrownBy(() -> PermissionCatalog.parse(catalogWith("course.cohort.read", "global")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("has scope 'global'");
    }

    @Test
    void aDuplicatedCodeIsRejected() {
        String entry = entry("course.cohort.read", "organization");
        String content = "{\"revision\":\"x\",\"permissions\":[" + entry + "," + entry + "]}";

        assertThatThrownBy(() -> PermissionCatalog.parse(content))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("declared twice");
    }

    @Test
    void aBlankLabelIsRejected() {
        String content = catalogWith("course.cohort.read", "organization").replace("\"label\":\"l\"", "\"label\":\" \"");

        assertThatThrownBy(() -> PermissionCatalog.parse(content))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("needs a non-empty text 'label'");
    }

    @Test
    void readsTheDefaultPacksComposeRendersAndHashesThemIntoTheRevision() throws IOException {
        PermissionCatalog catalog = PermissionCatalog.parse(resource("compose-catalogue.json"));

        assertThat(catalog.find("platform.base-packs.write")).get()
                .extracting(PermissionCatalog.Entry::defaultPacks)
                .isEqualTo(java.util.List.of("PLATFORM_SUPER_ADMIN"));
        assertThat(catalog.find("course.surveys.read")).get()
                .extracting(PermissionCatalog.Entry::defaultPacks)
                .isEqualTo(java.util.List.of("ADMIN", "GESTOR", "PROFESSOR"));
        assertThat(catalog.find("course.cohort.read").orElseThrow().defaultPacks())
                .isEqualTo(java.util.List.of("ADMIN", "GESTOR", "PROFESSOR", "STUDENT"));
        String withoutDefaults = resource("compose-catalogue.json")
                .replace(",\n      \"default_packs\": [\n        \"PLATFORM_SUPER_ADMIN\"\n      ]", "");
        assertThatThrownBy(() -> PermissionCatalog.parse(withoutDefaults))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("does not match the content");
    }

    @ParameterizedTest
    @ValueSource(strings = {"[]", "\"ADMIN\"", "[\"PLATFORM_SUPER_ADMIN\"]", "[\"ORG_ADMIN\"]",
        "[\"GESTOR\",\"GESTOR\"]", "[\"PROFESSOR\",\"ADMIN\"]"})
    void anInvalidDefaultPackListIsRejected(String packs) {
        String content = catalogWith("course.cohort.read", "organization")
                .replace("\"service\":\"s\"", "\"service\":\"s\",\"default_packs\":" + packs);

        assertThatThrownBy(() -> PermissionCatalog.parse(content))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("default_packs");
    }

    private static String entry(String code, String scope) {
        return "{\"code\":\"" + code + "\",\"label\":\"l\",\"description\":\"d\",\"scope\":\"" + scope
                + "\",\"service\":\"s\"}";
    }

    private static String catalogWith(String code, String scope) {
        return "{\"revision\":\"x\",\"permissions\":[" + entry(code, scope) + "]}";
    }
}
