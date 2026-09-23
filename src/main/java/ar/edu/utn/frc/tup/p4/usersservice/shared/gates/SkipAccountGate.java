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
        ONBOARDING
    }
}
