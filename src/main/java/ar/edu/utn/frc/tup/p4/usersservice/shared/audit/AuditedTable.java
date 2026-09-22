package ar.edu.utn.frc.tup.p4.usersservice.shared.audit;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks an entity class as audited and specifies the target audit table name.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
public @interface AuditedTable {

    /**
     * Name of the audit log table that tracks changes for this entity.
     *
     * @return the audit table name, or empty string to use default
     */
    String auditTable() default "";
}
