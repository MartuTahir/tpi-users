package ar.edu.utn.frc.tup.p4.usersservice.users.providers;

/**
 * The only thing this service needs to know about an external identity. DEC-GL-21.
 *
 * @param externalUserId the provider's stable id for the account
 * @param username the account's display name on the provider
 */
public record GitProviderIdentity(String externalUserId, String username) { }
