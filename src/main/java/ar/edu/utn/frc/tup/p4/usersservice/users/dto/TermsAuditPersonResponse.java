package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

/**
 * A person named in the audit log.
 *
 * @param id the account id
 * @param name the account holder's name, or {@code null} when the account is gone
 * @param email the account's email, or {@code null} when the account is gone
 */
public record TermsAuditPersonResponse(String id, String name, String email) {
}
