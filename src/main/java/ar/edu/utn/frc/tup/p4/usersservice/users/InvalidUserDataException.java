package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.UsersErrorCode;

/**
 * Thrown when a domain invariant on {@code User} is violated, regardless of
 * the caller: HTTP request, provider callback, or a future non-HTTP job.
 *
 * <p>It may name the {@code code} of a business rule, or the invalid field and
 * the code of its failure, so the HTTP layer can fill {@code code} and
 * {@code errors[]} without parsing the message.
 */
public class InvalidUserDataException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /** Code of the error body. */
    private final UsersErrorCode errorCode;

    /** Wire name of the invalid field, or null. */
    private final String field;

    /** Code of the field failure, or null. */
    private final UsersErrorCode fieldCode;

    /**
     * Creates the exception describing the rejected value.
     *
     * @param message why the value is rejected
     */
    public InvalidUserDataException(String message) {
        this(message, UsersErrorCode.VALIDATION_ERROR, null, null);
    }

    /**
     * Creates the exception of a business rule that has a code of its own.
     *
     * @param message why the operation is rejected
     * @param businessCode the code the error body carries
     */
    public InvalidUserDataException(String message, UsersErrorCode businessCode) {
        this(message, businessCode, null, null);
    }

    /**
     * Creates the exception of an invalid input field.
     *
     * @param message why the value is rejected
     * @param invalidField wire name of the invalid field
     * @param failure code of the failure in {@code errors[]}
     */
    public InvalidUserDataException(String message, String invalidField, UsersErrorCode failure) {
        this(message, UsersErrorCode.VALIDATION_ERROR, invalidField, failure);
    }

    private InvalidUserDataException(String message, UsersErrorCode businessCode, String invalidField,
                                     UsersErrorCode failure) {
        super(message);
        this.errorCode = businessCode;
        this.field = invalidField;
        this.fieldCode = failure;
    }

    /** @return the code the error body carries */
    public UsersErrorCode getErrorCode() {
        return errorCode;
    }

    /** @return the wire name of the invalid field, or {@code null} */
    public String getField() {
        return field;
    }

    /** @return the code of the field failure, or {@code null} */
    public UsersErrorCode getFieldCode() {
        return fieldCode;
    }
}
