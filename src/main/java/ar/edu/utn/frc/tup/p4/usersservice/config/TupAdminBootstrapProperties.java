package ar.edu.utn.frc.tup.p4.usersservice.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Configuration for the initial administrator seeded inside TUP.
 *
 * @param email configured login address, empty to disable the seed
 * @param password required configured password when the seed email is set
 * @param firstNames administrator first names
 * @param lastNames administrator last names
 * @param termsVersion legal terms version accepted by the seeded account
 */
// Checkstyle requires documentation for every record component, exceeding PMD's Javadoc size cap.
@SuppressWarnings("PMD.CommentSize")
@ConfigurationProperties(prefix = "users.bootstrap.tup-admin")
public record TupAdminBootstrapProperties(String email, String password, String firstNames,
                                          String lastNames, String termsVersion) { }
