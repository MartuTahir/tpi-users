package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

import ar.edu.utn.frc.tup.p4.usersservice.shared.events.ParameterCatalogDeclaredPayload.ParameterCatalogEntry;

import java.util.List;

/**
 * Parameters owned by users, declared to the Backoffice. None today: the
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
    public static final long CATALOG_VERSION = 1;

    /** The declared parameters. */
    public static final List<ParameterCatalogEntry> ENTRIES = List.of();

    private ParameterCatalog() {
    }

    /**
     * @return the payload of the current catalog snapshot
     */
    public static ParameterCatalogDeclaredPayload payload() {
        return new ParameterCatalogDeclaredPayload(OWNER, CATALOG_VERSION, ENTRIES);
    }
}
