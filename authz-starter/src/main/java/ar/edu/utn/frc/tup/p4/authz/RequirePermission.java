package ar.edu.utn.frc.tup.p4.authz;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Evaluated on Spring-managed public controller and service methods through a Spring proxy. */
@Target({ElementType.METHOD, ElementType.TYPE})
@Retention(RetentionPolicy.RUNTIME)
public @interface RequirePermission {
    String value();
    String[] legacyRoles() default {};
    /** Service scopes accepted by this endpoint; service identities are denied when this is empty. */
    String[] serviceScopes() default {};
    /** A sensitive operation (reversal, export, download) never uses the stale grace: with Users down it denies. */
    boolean sensitive() default false;
}
