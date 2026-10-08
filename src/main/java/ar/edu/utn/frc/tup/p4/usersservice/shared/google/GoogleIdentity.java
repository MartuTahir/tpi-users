package ar.edu.utn.frc.tup.p4.usersservice.shared.google;

/**
 * What a verified Google token says about the person. The address is already
 * trimmed and lowercase.
 *
 * @param subject       Google's stable id for the account (the {@code sub} claim)
 * @param email         the address Google reported
 * @param emailVerified whether Google marks that address as verified
 */
public record GoogleIdentity(String subject, String email, boolean emailVerified) { }
