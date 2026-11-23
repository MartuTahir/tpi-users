package ar.edu.utn.frc.tup.p4.usersservice.users.permissions;

import ar.edu.utn.frc.tup.p4.usersservice.config.PermissionCatalog;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** The factory packs and the catalogue compose generates must say the same thing. */
class FactoryPackCatalogueTest {

    private static PermissionCatalog catalogue;

    @BeforeAll
    static void load() throws IOException {
        try (InputStream in = FactoryPackCatalogueTest.class.getResourceAsStream(
                "/permission-catalog/compose-catalogue.json")) {
            catalogue = PermissionCatalog.parse(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    @ParameterizedTest
    @EnumSource(FactoryPack.class)
    void everyPermissionOfAPackIsDeclaredWithTheScopeOfItsHolder(FactoryPack pack) {
        for (String code : pack.permissions()) {
            assertThat(catalogue.find(code)).as(code).isPresent();
            assertThat(catalogue.find(code).orElseThrow().scope()).as(code).isEqualTo(pack.kind().scope());
        }
    }

    @Test
    void everyPermissionOfUsersIsHeldByAtLeastOnePack() {
        var held = new java.util.HashSet<String>();
        for (FactoryPack pack : FactoryPack.values()) {
            held.addAll(pack.permissions());
        }
        // A code seeded from its catalogue default packs is held without a FactoryPack entry.
        BasePacks.catalogDefaults(catalogue).values().forEach(held::addAll);
        var usersOwned = catalogue.codes().stream()
                .filter(code -> code.startsWith("users.") || code.startsWith("platform."))
                .filter(code -> !held.contains(code)).toList();

        assertThat(usersOwned).isEmpty();
    }

    @Test
    void theComposeSnapshotContainsTheServiceHandoffPermissions() {
        assertThat(catalogue.size()).isEqualTo(344);
        assertThat(catalogue.codes()).contains(
                "backoffice.parameter.read", "engine-challenge.marketplace.read",
                "notifications.moderation-history.read", "notifications.retention.write",
                "practical-challenge.review-mark.write", "llm.calibrations.read",
                "community.audit.read", "notifications.mail-log.read",
                "market.assigned-market.read", "llm.catalog.read", "theoretical-challenge.attempt.read",
                "llm.my-budget.read", "llm.my-evaluation.read", "llm.course-admin.write",
                "llm.course-agent.read", "llm.course-agent.write", "llm.personal-key.read", "llm.personal-key.write",
                "community.cohort-oversight.read", "theoretical-challenge.integrity.audit",
                "theoretical-challenge.item.audit",
                "notifications.challenge-publish.write", "notifications.chat-broadcast.write",
                "notifications.participant-directory.read", "practical-challenge.attempt-evaluation.write",
                "practical-challenge.challenge-authoring.read", "practical-challenge.my-workspace.read",
                "practical-challenge.sokoban-authoring.read", "practical-challenge.workspace-status.read",
                "course.attendances.read", "course.attendance.self", "course.attendance.write",
                "course.cohort.configure", "course.cohort.read", "course.cohort.write",
                "course.content.read", "course.content.write", "course.course-base.read", "course.course-base.write",
                "course.enrollment.self", "course.enrollment.write", "course.enrollments.read",
                "course.groups.write", "course.institution.write", "course.progress.self",
                "sandbox.pipeline-target.read", "sandbox.pipeline-target.write",
                "sandbox.target-assignment.read", "sandbox.target-assignment.write");
        assertThat(catalogue.find("llm.calibration.read")).isEmpty();
        assertThat(catalogue.find("llm.my-rag.read")).isEmpty();
        assertThat(catalogue.find("course.enrollment.read")).isEmpty();
        assertThat(catalogue.find("notifications.mail.read")).isEmpty();
    }

    @Test
    void everyFactoryPackMatchesTheComposePermissionsInThePackageMatrix() throws IOException {
        JsonNode matrix;
        try (InputStream in = FactoryPackCatalogueTest.class.getResourceAsStream(
                "/permission-catalog/factory-packs-compose-matrix.json")) {
            matrix = new ObjectMapper().readTree(in);
        }

        for (FactoryPack pack : FactoryPack.values()) {
            List<String> expected = new ArrayList<>();
            matrix.path("packs").path(pack.name()).forEach(code -> expected.add(code.asText()));
            assertThat(pack.permissions()).as(pack.name()).containsExactlyInAnyOrderElementsOf(expected);
        }
    }

    @Test
    void organizationBackofficeConfigurationWritesBelongToAdministrators() {
        var configurationWrites = java.util.Set.of(
                "backoffice.parameters.write", "backoffice.settings.write", "backoffice.llm.write");

        assertThat(FactoryPack.ADMIN.permissions()).containsAll(configurationWrites);
        assertThat(FactoryPack.ORG_ADMIN.permissions()).containsAll(configurationWrites);
        for (FactoryPack pack : FactoryPack.values()) {
            if (pack != FactoryPack.ADMIN && pack != FactoryPack.ORG_ADMIN) {
                assertThat(pack.permissions()).doesNotContainAnyElementsOf(configurationWrites);
            }
        }
    }

    @Test
    void legalTermsPermissionsBelongOnlyToThePlatformSuperAdministrator() {
        var legalTerms = java.util.Set.of("users.legal-terms.read", "users.legal-terms.write");

        assertThat(FactoryPack.PLATFORM_SUPER_ADMIN.permissions()).containsAll(legalTerms);
        for (FactoryPack pack : FactoryPack.values()) {
            if (pack != FactoryPack.PLATFORM_SUPER_ADMIN) {
                assertThat(pack.permissions()).as(pack.name()).doesNotContainAnyElementsOf(legalTerms);
            }
        }
        assertThat(FactoryPack.ADMIN.permissions()).doesNotContainAnyElementsOf(legalTerms);
        assertThat(FactoryPack.ORG_ADMIN.permissions()).doesNotContainAnyElementsOf(legalTerms);
        assertThat(FactoryPack.PLATFORM_VIEWER.permissions()).doesNotContainAnyElementsOf(legalTerms);
    }
}
