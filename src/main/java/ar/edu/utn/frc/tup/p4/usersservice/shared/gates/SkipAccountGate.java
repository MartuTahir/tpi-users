package ar.edu.utn.frc.tup.p4.usersservice.shared.gates;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks an endpoint as exempt from selected account gates.
 * Account gates express status conditions rather than authorization roles, as
 * defined by DEC-14.
 */
// Gates are account-status conditions, not role conditions: @PreAuthorize
// would repeat the same condition in every annotation. It lives in the base
// because three batches WRITE it and only one INTERPRETS it (L4's
// interceptor; L1 on logout/refresh/password change; L6 on onboarding): an
// annotation three batches need to compile is a seam. With nothing reading
// it the gates simply do not apply, and that is fine - it is a marker.
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface SkipAccountGate {

    /**
     * Returns the account gates skipped by the annotated endpoint.
     *
     * @return gates to skip
     */
    Gate[] value();

    /** Account conditions that can be bypassed for an endpoint. */
    enum Gate {
        /** Account-status gate. */
        ACCOUNT_STATUS,

        /** Password-change gate. */
        PASSWORD,

        /** Onboarding-completion gate. */
        ONBOARDING,

        /** Terms-and-conditions acceptance gate (DEC-T01/T04). */
        TERMS
    }
}
