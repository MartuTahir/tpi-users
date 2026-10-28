package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

import ar.edu.utn.frc.tup.p4.usersservice.shared.events.ParameterCatalogDeclaredPayload.ParameterCatalogEntry;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Parameters owned by users, declared to the Backoffice. The
 * {@code PAR-*}/{@code SYS-*} keys it reads are not re-declared. New keys
 * start with {@code t01.}; any change to the list bumps the version.
 */
public final class ParameterCatalog {

    /** Owner id in the Backoffice vocabulary; also the Kafka record key. */
    public static final String OWNER = "T01_USERS";

    /** Event type of the declaration. */
    public static final String EVENT_TYPE = "PARAMETER_CATALOG_DECLARED";

    /** Contract version of the envelope. */
    public static final int EVENT_VERSION = 1;

    /** Version of the declared list. Bump it with every change of {@link #ENTRIES}. */
    public static final long CATALOG_VERSION = 2;

    /** Refresh-token lifetime, in days. */
    public static final String JWT_REFRESH_TTL_DAYS = "t01.jwt.refresh_ttl_days";

    /** Student invitation code lifetime, in days. */
    public static final String REGISTRATION_INVITATION_TTL_DAYS = "t01.registration.invitation_ttl_days";

    /** Staff invitation lifetime, in hours. */
    public static final String STAFF_INVITATION_TTL_HOURS = "t01.invitations.staff_ttl_hours";

    /** Browser-to-user pair retention of the device history, in days. */
    public static final String DEVICE_HISTORY_RETENTION_DAYS = "t01.device_history.retention_days";

    /** Lifetime of a new whitelist request, in days. */
    public static final String WHITELIST_REQUEST_EXPIRATION_DAYS = "t01.whitelist.request_expiration_days";

    /** The declared parameters; all are integers, so the range is the whole rule. */
    public static final List<ParameterCatalogEntry> ENTRIES = List.of(
            integerEntry(JWT_REFRESH_TTL_DAYS, "Vigencia del refresh token (días)",
                    "Días que dura una sesión sin volver a iniciar sesión. Un valor alto deja sesiones abiertas "
                            + "más tiempo ante un robo de token; uno bajo obliga a iniciar sesión seguido. "
                            + "Aplica a las sesiones nuevas y a las que se renuevan.",
                    7, 1, 30),
            integerEntry(REGISTRATION_INVITATION_TTL_DAYS, "Vigencia del código de invitación de alumnos (días)",
                    "Días que sigue valiendo el código de invitación de un alumno. Aplica a las invitaciones nuevas.",
                    7, 1, 30),
            integerEntry(STAFF_INVITATION_TTL_HOURS, "Vigencia de la invitación de personal (horas)",
                    "Horas que dura una invitación a ADMIN, GESTOR o PROFESOR. Un valor alto deja el enlace "
                            + "utilizable por más tiempo. Aplica a las invitaciones nuevas.",
                    168, 24, 336),
            integerEntry(DEVICE_HISTORY_RETENTION_DAYS, "Retención del historial de dispositivos (días)",
                    "Días que se conserva la relación entre un navegador y un usuario después de su último "
                            + "inicio de sesión. Aplica a lo que se registre desde el cambio.",
                    365, 30, 730),
            integerEntry(WHITELIST_REQUEST_EXPIRATION_DAYS, "Vencimiento de solicitudes de whitelist (días)",
                    "Días que tiene una solicitud de whitelist para ser resuelta antes de vencer. "
                            + "Aplica a las solicitudes nuevas.",
                    7, 1, 30));

    private ParameterCatalog() {
    }

    /**
     * @return the payload of the current catalog snapshot
     */
    public static ParameterCatalogDeclaredPayload payload() {
        return new ParameterCatalogDeclaredPayload(OWNER, CATALOG_VERSION, ENTRIES);
    }

    private static ParameterCatalogEntry integerEntry(String key, String name, String description,
                                                      int factoryDefault, int min, int max) {
        // Ordered, so the serialized list is the same on every run.
        Map<String, Integer> rules = new LinkedHashMap<>();
        rules.put("min", min);
        rules.put("max", max);
        return new ParameterCatalogEntry(key, name, description, "SYSTEM", "INTEGER", factoryDefault,
                rules, "READY");
    }
}
