package ar.edu.utn.frc.tup.p4.usersservice;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchRule;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

/**
 * The auth/ <-> users/ boundary is what makes this service TWO
 * modules and not a monolith with folders. Without these tests, the boundary
 * exactamente hasta el primer import de conveniencia.
 */
class ArchitectureTest {

    private static final String RAIZ = "ar.edu.utn.frc.tup.p4.usersservice";
    private static JavaClasses clases;

    @BeforeAll
    static void importar() {
        clases = new ClassFileImporter()
                .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages(RAIZ);
    }

    @Test
    void auth_no_importa_entidades_ni_repositorios_de_users() {
        // The ONLY door is CredentialService (plus the enums and the DTOs).
        ArchRule regla = noClasses().that().resideInAPackage(RAIZ + ".auth..")
                .should().dependOnClassesThat()
                .resideInAnyPackage(RAIZ + ".users.entities..", RAIZ + ".users.repositories..");
        regla.check(clases);
    }

    @Test
    void auth_solo_cruza_a_users_services_por_las_puertas_declaradas() {
        // SPEC §5.3: auth/ consumes users/ ONLY through the service
        // interfaces, CredentialService and InvitationRedemptionService. The
        // rule makes a third door FAIL instead of silently widening the
        // boundary; the prefix match covers their nested types (…$TokenData,
        // …$CourseCheck).
        ArchRule regla = noClasses().that().resideInAPackage(RAIZ + ".auth..")
                .should().dependOnClassesThat(
                        com.tngtech.archunit.base.DescribedPredicate.describe(
                                "reside en users.services y no es una puerta declarada",
                                clase -> clase.getPackageName().startsWith(RAIZ + ".users.services")
                                        && !esPuertaDeclarada(clase)));
        regla.check(clases);
    }

    private static boolean esPuertaDeclarada(com.tngtech.archunit.core.domain.JavaClass clase) {
        return clase.getName().startsWith(RAIZ + ".users.services.CredentialService")
                || clase.getName().startsWith(RAIZ + ".users.services.InvitationRedemptionService")
                || clase.getName().startsWith(RAIZ + ".users.services.LoginAlertPolicy");
    }

    @Test
    void users_no_conoce_Redis() {
        // users/ accede a lo efimero SOLO via EphemeralTokenService.
        ArchRule regla = noClasses().that().resideInAPackage(RAIZ + ".users..")
                .should().dependOnClassesThat().resideInAnyPackage("org.springframework.data.redis..");
        regla.check(clases);
    }

    @Test
    void users_solo_cruza_la_frontera_por_EphemeralTokenService() {
        // SPEC §5.3 rule U4, as an ALLOWLIST. It used to be a denylist of
        // auth packages, and a denylist cannot express "only this one is
        // allowed": every auth package missing from the list passed. That is
        // how users/ came to import TokenStore (auth.store, not the listed
        // auth.store.impl) and SecondFactorProvider (auth.twofactor, never
        // listed) with the suite green. Written this way, a new auth package
        // fails the rule instead of silently widening the boundary.
        ArchRule regla = noClasses().that().resideInAPackage(RAIZ + ".users..")
                .should().dependOnClassesThat(
                        com.tngtech.archunit.base.DescribedPredicate.describe(
                                        "reside en auth.. y no son EphemeralTokenService",
                                        clase -> clase.getPackageName().startsWith(RAIZ + ".auth")
                                        && !clase.getName().equals(RAIZ + ".auth.store.EphemeralTokenService")
                                        && !clase.getName().equals(RAIZ
                                                + ".auth.store.EphemeralTokenService$SupportSessionRequest")));
        regla.check(clases);
    }

    @Test
    void staffInvitationFlowUsesDeclaredDoorsOnly() {
        ArchRule rule = noClasses().that().resideInAPackage(RAIZ + ".users.invitations.staff..")
                .should().dependOnClassesThat(
                        com.tngtech.archunit.base.DescribedPredicate.describe(
                                "resides in auth and is not EphemeralTokenService",
                                type -> type.getPackageName().startsWith(RAIZ + ".auth")
                                        && !type.getName().equals(RAIZ + ".auth.store.EphemeralTokenService")));
        rule.check(clases);
    }

    @Test
    void ninguna_clase_de_dominio_depende_de_los_controllers() {
        ArchRule regla = noClasses().that().resideInAnyPackage(
                        RAIZ + ".users.services..", RAIZ + ".auth.services..",
                        RAIZ + ".users.entities..", RAIZ + ".auth.entities..")
                .should().dependOnClassesThat().resideInAnyPackage(RAIZ + "..controllers..");
        regla.check(clases);
    }

    @Test
    void users_and_auth_never_depend_on_privacy() {
        ArchRule rule = noClasses().that().resideInAnyPackage(RAIZ + ".users..", RAIZ + ".auth..")
                .should().dependOnClassesThat().resideInAPackage(RAIZ + ".privacy..");
        rule.check(clases);
    }

    @Test
    void privacy_reaches_auth_only_through_its_declared_doors() {
        ArchRule rule = noClasses().that().resideInAPackage(RAIZ + ".privacy..")
                .should().dependOnClassesThat(
                        com.tngtech.archunit.base.DescribedPredicate.describe(
                                "reside in auth and are not EphemeralTokenService or AuthPersonalDataPort",
                                type -> type.getPackageName().startsWith(RAIZ + ".auth")
                                        && !type.getName().startsWith(RAIZ + ".auth.store.EphemeralTokenService")
                                        && !type.getName().equals(RAIZ + ".auth.store.AuthPersonalDataPort")));
        rule.check(clases);
    }

    @Test
    void privacy_does_not_know_redis_or_kafka() {
        // Kafka only through the outbox; Redis only through the auth doors and shared/locks.
        ArchRule rule = noClasses().that().resideInAPackage(RAIZ + ".privacy..")
                .should().dependOnClassesThat().resideInAnyPackage(
                        "org.springframework.data.redis..", "org.springframework.kafka..");
        rule.check(clases);
    }

    @Test
    void privacy_domain_does_not_depend_on_controllers() {
        ArchRule rule = noClasses().that().resideInAnyPackage(
                        RAIZ + ".privacy.requests..", RAIZ + ".privacy.calendar..",
                        RAIZ + ".privacy.retention..", RAIZ + ".privacy.audit..", RAIZ + ".privacy.security..")
                .should().dependOnClassesThat().resideInAPackage(RAIZ + ".privacy.controllers..");
        rule.check(clases);
    }

    @Test
    void nadie_usa_un_JwtDecoder() {
        // DEC-08: no validamos JWT en el camino de request.
        ArchRule regla = noClasses().that().resideInAPackage(RAIZ + "..")
                .should().dependOnClassesThat()
                .resideInAnyPackage("org.springframework.security.oauth2.server.resource..");
        regla.check(clases);
    }

    @Test
    void nadie_publica_a_Kafka_directamente_salvo_el_OutboxPoller() {
        // DEC-45b: every event goes through the outbox. A loose KafkaTemplate in
        // un servicio de negocio saltea la garantia transaccional.
        ArchRule regla = noClasses().that().resideOutsideOfPackage(RAIZ + ".shared.events..")
                .should().dependOnClassesThat().haveFullyQualifiedName(
                        "org.springframework.kafka.core.KafkaTemplate");
        regla.check(clases);
    }
}
