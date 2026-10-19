package ar.edu.utn.frc.tup.p4.usersservice.auth.dto;

/**
 * DEC-56: the label the owner wants for a trusted device.
 *
 * @param name the new label; {@code null}, empty or blank removes it. At most 40 characters
 *             after trimming, and no control characters.
 */
@SuppressWarnings("PMD.CommentSize")
public record TrustedDeviceRenameRequest(String name) {
}
