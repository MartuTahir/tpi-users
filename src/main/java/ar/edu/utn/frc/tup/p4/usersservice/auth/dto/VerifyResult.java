package ar.edu.utn.frc.tup.p4.usersservice.auth.dto;

/**
 * DEC-55: the session issued by a verified second factor and whether the browser was
 * remembered along the way.
 *
 * @param tokens the issued session, to be written as cookies
 * @param trustedDevice whether this browser is now a trusted device
 */
@SuppressWarnings("PMD.CommentSize")
public record VerifyResult(TokenResponse tokens, boolean trustedDevice) {
}
