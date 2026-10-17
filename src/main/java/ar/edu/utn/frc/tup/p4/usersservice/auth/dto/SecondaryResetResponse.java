package ar.edu.utn.frc.tup.p4.usersservice.auth.dto;

/**
 * Constant public acknowledgement for a secondary-address reset request.
 * @param message same public response for every submitted account address
 */
public record SecondaryResetResponse(String message) {

    /** Public acknowledgement that does not reveal account existence or delivery. */
    public static final String ACKNOWLEDGEMENT =
            "Si la cuenta existe y tiene un correo alternativo verificado, se enviará un enlace.";

    /** @return the constant anti-enumeration acknowledgement */
    public static SecondaryResetResponse acknowledged() {
        return new SecondaryResetResponse(ACKNOWLEDGEMENT);
    }
}
