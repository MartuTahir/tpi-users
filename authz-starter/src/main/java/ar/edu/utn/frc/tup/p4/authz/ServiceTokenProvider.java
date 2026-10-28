package ar.edu.utn.frc.tup.p4.authz;

/** Supplies a raw service token for Users with scope users.authz.read. Never a person's token. */
@FunctionalInterface
public interface ServiceTokenProvider {
    String token();
}
