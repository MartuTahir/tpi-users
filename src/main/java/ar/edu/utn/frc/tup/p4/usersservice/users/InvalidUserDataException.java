package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.UsersErrorCode;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Thrown when a domain invariant on {@code User} is violated, regardless of
 * the caller: HTTP request, provider callback, or a future non-HTTP job.
 *
 * <p>It may carry a business {@code code} and {@code params}, or the invalid
 * field with its failure, so the HTTP layer never parses the message.
 */
public class InvalidUserDataException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /** Code of the error body. */
    private final UsersErrorCode errorCode;

    /** Named variables of the message, in camelCase. */
    private final Map<String, Object> params;

    /** Wire name of the invalid field, or null. */
    private final String field;

    /** Code of the field failure, or null. */
    private final UsersErrorCode fieldCode;

    /** Named variables of the field failure. */
    private final Map<String, Object> fieldParams;

    /**
     * Creates the exception describing the rejected value.
     *
     * @param message why the value is rejected
     */
    public InvalidUserDataException(String message) {
        this(message, UsersErrorCode.VALIDATION_ERROR, Map.of(), null, null, Map.of());
    }

    /**
     * Creates the exception of a business rule that has a code of its own.
     *
     * @param message why the operation is rejected
     * @param businessCode the code the error body carries
     */
    public InvalidUserDataException(String message, UsersErrorCode businessCode) {
        this(message, businessCode, Map.of(), null, null, Map.of());
    }

    /**
     * Creates the exception of a business rule whose message has variables.
     *
     * @param message why the operation is rejected
     * @param businessCode the code the error body carries
     * @param businessParams named variables of the message, in camelCase
     */
    public InvalidUserDataException(String message, UsersErrorCode businessCode,
                                    Map<String, Object> businessParams) {
        this(message, businessCode, businessParams, null, null, Map.of());
    }

    /**
     * Creates the exception of an invalid input field.
     *
     * @param message why the value is rejected
     * @param invalidField wire name of the invalid field
     * @param failure code of the failure in {@code errors[]}
     */
    public InvalidUserDataException(String message, String invalidField, UsersErrorCode failure) {
        this(message, UsersErrorCode.VALIDATION_ERROR, Map.of(), invalidField, failure, Map.of());
    }

    /**
     * Creates the exception of an invalid input field whose failure has variables.
     *
     * @param message why the value is rejected
     * @param invalidField wire name of the invalid field
     * @param failure code of the failure in {@code errors[]}
     * @param failureParams named variables of the failure, e.g. {@code max}
     */
    public InvalidUserDataException(String message, String invalidField, UsersErrorCode failure,
                                    Map<String, Object> failureParams) {
        this(message, UsersErrorCode.VALIDATION_ERROR, Map.of(), invalidField, failure, failureParams);
    }

    private InvalidUserDataException(String message, UsersErrorCode businessCode, Map<String, Object> businessParams,
                                     String invalidField, UsersErrorCode failure, Map<String, Object> failureParams) {
        super(message);
        this.errorCode = businessCode;
        this.params = Collections.unmodifiableMap(new LinkedHashMap<>(businessParams));
        this.field = invalidField;
        this.fieldCode = failure;
        this.fieldParams = Collections.unmodifiableMap(new LinkedHashMap<>(failureParams));
    }

    /** @return the code the error body carries */
    public UsersErrorCode getErrorCode() {
        return errorCode;
    }

    /** @return the named variables of the message; empty when it has none */
    public Map<String, Object> getParams() {
        return params;
    }

    /** @return the wire name of the invalid field, or {@code null} */
    public String getField() {
        return field;
    }

    /** @return the code of the field failure, or {@code null} */
    public UsersErrorCode getFieldCode() {
        return fieldCode;
    }

    /** @return the named variables of the field failure; empty when it has none */
    public Map<String, Object> getFieldParams() {
        return fieldParams;
    }
}
