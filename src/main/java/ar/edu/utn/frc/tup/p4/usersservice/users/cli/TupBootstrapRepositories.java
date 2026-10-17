package ar.edu.utn.frc.tup.p4.usersservice.users.cli;

import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import org.springframework.stereotype.Component;

/** Persistence used by the TUP seed.
 *
 * @param users user accounts
 * @param organizations organization records
 */
@Component
public record TupBootstrapRepositories(UserRepository users, OrganizationRepository organizations) { }
