package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

/**
 * Decision on a pending whitelist request.
 *
 * @param approve whether the request is approved
 * @param rejectionReason required only when {@code approve} is false
 */
public record ResolveWhitelistRequest(boolean approve, String rejectionReason) {
}
