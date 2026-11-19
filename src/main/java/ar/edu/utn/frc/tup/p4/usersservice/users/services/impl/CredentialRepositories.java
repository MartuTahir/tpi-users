package ar.edu.utn.frc.tup.p4.usersservice.users.services.impl;

import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import org.springframework.stereotype.Component;

/** Repositories used together by the credential implementation.
 *
 * @param users persistence for account records
 * @param organizations persistence for organization records
 */
@Component
public record CredentialRepositories(UserRepository users, OrganizationRepository organizations) { }
