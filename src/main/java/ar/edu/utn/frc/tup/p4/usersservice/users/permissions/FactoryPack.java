package ar.edu.utn.frc.tup.p4.usersservice.users.permissions;

import java.util.LinkedHashSet;
import java.util.Set;

import static ar.edu.utn.frc.tup.p4.usersservice.users.permissions.UsersPermissions.ACCESS_HISTORY_READ;
import static ar.edu.utn.frc.tup.p4.usersservice.users.permissions.UsersPermissions.ACCESS_READ;
import static ar.edu.utn.frc.tup.p4.usersservice.users.permissions.UsersPermissions.ACCESS_WRITE;
import static ar.edu.utn.frc.tup.p4.usersservice.users.permissions.UsersPermissions.AUDIT_READ;
import static ar.edu.utn.frc.tup.p4.usersservice.users.permissions.UsersPermissions.INVITATIONS_WRITE;
import static ar.edu.utn.frc.tup.p4.usersservice.users.permissions.UsersPermissions.ORGANIZATION_READ;
import static ar.edu.utn.frc.tup.p4.usersservice.users.permissions.UsersPermissions.ORGANIZATION_WRITE;
import static ar.edu.utn.frc.tup.p4.usersservice.users.permissions.UsersPermissions.PACK_READ;
import static ar.edu.utn.frc.tup.p4.usersservice.users.permissions.UsersPermissions.PACK_WRITE;
import static ar.edu.utn.frc.tup.p4.usersservice.users.permissions.UsersPermissions.PLATFORM_ACCESS_READ;
import static ar.edu.utn.frc.tup.p4.usersservice.users.permissions.UsersPermissions.PLATFORM_ACCESS_WRITE;
import static ar.edu.utn.frc.tup.p4.usersservice.users.permissions.UsersPermissions.PLATFORM_ACCOUNT_READ;
import static ar.edu.utn.frc.tup.p4.usersservice.users.permissions.UsersPermissions.PLATFORM_ACCOUNT_WRITE;
import static ar.edu.utn.frc.tup.p4.usersservice.users.permissions.UsersPermissions.PLATFORM_ORGANIZATION_WRITE;
import static ar.edu.utn.frc.tup.p4.usersservice.users.permissions.UsersPermissions.PLATFORM_ORGANIZATION_READ;
import static ar.edu.utn.frc.tup.p4.usersservice.users.permissions.UsersPermissions.PLATFORM_ORGANIZATION_SUSPEND;
import static ar.edu.utn.frc.tup.p4.usersservice.users.permissions.UsersPermissions.PLATFORM_PACK_WRITE;
import static ar.edu.utn.frc.tup.p4.usersservice.users.permissions.UsersPermissions.PLATFORM_SUPPORT_ACCESS;
import static ar.edu.utn.frc.tup.p4.usersservice.users.permissions.UsersPermissions.PLATFORM_SUPPORT_WRITE;
import static ar.edu.utn.frc.tup.p4.usersservice.users.permissions.UsersPermissions.ROLES_WRITE;
import static ar.edu.utn.frc.tup.p4.usersservice.users.permissions.UsersPermissions.STAFF_INVITATIONS_WRITE;
import static ar.edu.utn.frc.tup.p4.usersservice.users.permissions.UsersPermissions.USERS_CREATE;
import static ar.edu.utn.frc.tup.p4.usersservice.users.permissions.UsersPermissions.USERS_READ;
import static ar.edu.utn.frc.tup.p4.usersservice.users.permissions.UsersPermissions.USERS_WRITE;
import static ar.edu.utn.frc.tup.p4.usersservice.users.permissions.UsersPermissions.WHITELIST_READ;
import static ar.edu.utn.frc.tup.p4.usersservice.users.permissions.UsersPermissions.WHITELIST_REQUESTS_READ;
import static ar.edu.utn.frc.tup.p4.usersservice.users.permissions.UsersPermissions.WHITELIST_REQUESTS_RESOLVE;
import static ar.edu.utn.frc.tup.p4.usersservice.users.permissions.UsersPermissions.WHITELIST_REQUESTS_WRITE;
import static ar.edu.utn.frc.tup.p4.usersservice.users.permissions.UsersPermissions.WHITELIST_WRITE;

/**
 * The six system packs every organization starts with. The four role packs
 * preserve their earlier role access, with organization settings available to
 * {@code ADMIN}; {@code ORG_ADMIN} adds pack and access administration and
 * {@code PLATFORM_SUPER_ADMIN} operates the platform. They are definitions:
 * seeding them and assigning accounts is a separate task.
 */
public enum FactoryPack {

    /** Students: nothing in this service. */
    STUDENT(AccountKind.ORGANIZATION, Set.of(), "Estudiante", "Student",
            "Sin permisos adicionales.", "No additional permissions."),

    /** Professors. */
    PROFESSOR(AccountKind.ORGANIZATION, Set.of(USERS_READ, WHITELIST_REQUESTS_WRITE), "Profesor", "Professor",
            "Consulta usuarios y crea solicitudes de inclusión.", "Can read users and create whitelist requests."),

    /** Managers. */
    GESTOR(AccountKind.ORGANIZATION, Set.of(USERS_READ, USERS_WRITE, ROLES_WRITE, WHITELIST_READ,
            WHITELIST_WRITE, WHITELIST_REQUESTS_READ, WHITELIST_REQUESTS_RESOLVE, STAFF_INVITATIONS_WRITE),
            "Gestor", "Manager", "Gestiona usuarios docentes, roles e inclusiones.",
            "Manages staff accounts, roles, and whitelist entries."),

    /** Administrators, as the role was. */
    ADMIN(AccountKind.ORGANIZATION, adminPermissions(), "Administrador", "Administrator",
            "Administra las cuentas y la configuración de la organización.",
            "Manages organization accounts and settings."),

    /** Administers an organization: all of ADMIN plus packs and access. */
    ORG_ADMIN(AccountKind.ORGANIZATION, union(adminPermissions(), Set.of(ORGANIZATION_READ, ORGANIZATION_WRITE,
            PACK_READ, PACK_WRITE, ACCESS_READ, ACCESS_WRITE)), "Administrador de organización", "Organization admin",
            "Administra la organización y sus permisos de acceso.",
            "Manages the organization and its access permissions."),

    /** Operates the platform; held by platform accounts only. */
    PLATFORM_SUPER_ADMIN(AccountKind.PLATFORM, Set.of(PLATFORM_ORGANIZATION_READ, PLATFORM_ORGANIZATION_WRITE,
            PLATFORM_ORGANIZATION_SUSPEND, PLATFORM_SUPPORT_ACCESS,
            PLATFORM_SUPPORT_WRITE, PLATFORM_ACCESS_READ, PLATFORM_ACCESS_WRITE,
            PLATFORM_ACCOUNT_READ, PLATFORM_ACCOUNT_WRITE, PLATFORM_PACK_WRITE),
            "Superadministrador de plataforma", "Platform super admin",
            "Administra organizaciones y cuentas de la plataforma.",
            "Manages platform organizations and accounts.");

    /** The kind of account that may hold this pack. */
    private final AccountKind holder;

    /** The permissions of the pack. */
    private final Set<String> codes;

    /** Spanish display name. */
    private final String spanishName;

    /** English display name. */
    private final String englishName;

    /** Spanish explanation. */
    private final String spanishDescription;

    /** English explanation. */
    private final String englishDescription;

    FactoryPack(AccountKind accountKind, Set<String> permissionCodes, String nameEs, String nameEn,
                String descriptionEs, String descriptionEn) {
        this.holder = accountKind;
        this.codes = Set.copyOf(permissionCodes);
        this.spanishName = nameEs;
        this.englishName = nameEn;
        this.spanishDescription = descriptionEs;
        this.englishDescription = descriptionEn;
    }

    /** @return the Spanish display name */
    public String nameEs() {
        return spanishName;
    }

    /** @return the English display name */
    public String nameEn() {
        return englishName;
    }

    /** @return the Spanish description */
    public String descriptionEs() {
        return spanishDescription;
    }

    /** @return the English description */
    public String descriptionEn() {
        return englishDescription;
    }

    private static Set<String> adminPermissions() {
        // Not WHITELIST_REQUESTS_WRITE: only PROFESSOR could ask for a whitelisting.
        return Set.of(USERS_READ, USERS_WRITE, USERS_CREATE, ORGANIZATION_READ, ORGANIZATION_WRITE,
                ROLES_WRITE, WHITELIST_READ, WHITELIST_WRITE,
                WHITELIST_REQUESTS_READ, WHITELIST_REQUESTS_RESOLVE, STAFF_INVITATIONS_WRITE, INVITATIONS_WRITE,
                ACCESS_HISTORY_READ, AUDIT_READ);
    }

    private static Set<String> union(Set<String> first, Set<String> second) {
        Set<String> all = new LinkedHashSet<>(first);
        all.addAll(second);
        return all;
    }

    /**
     * Returns the kind of account that may hold this pack.
     *
     * @return organization for the role packs and {@code ORG_ADMIN}, platform
     *     for {@code PLATFORM_SUPER_ADMIN}
     */
    public AccountKind kind() {
        return holder;
    }

    /**
     * Returns the permissions of the pack.
     *
     * @return an immutable set
     */
    public Set<String> permissions() {
        return codes;
    }

    /**
     * Returns the pack that gives the access a role had.
     *
     * @param role the role name: STUDENT, PROFESSOR, GESTOR or ADMIN
     * @return the matching pack
     * @throws IllegalArgumentException for any other name
     */
    public static FactoryPack forRole(String role) {
        FactoryPack pack = valueOf(role);
        if (pack == ORG_ADMIN || pack == PLATFORM_SUPER_ADMIN) {
            throw new IllegalArgumentException(role + " is not a role");
        }
        return pack;
    }
}
