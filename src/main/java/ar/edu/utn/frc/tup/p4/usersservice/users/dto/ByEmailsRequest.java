package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * Request body for the batch user roster lookup by email.
 *
 * @param emails list of email addresses to classify, at most 500 elements
 */
public record ByEmailsRequest(
        @NotNull @Size(max = ByEmailsRequest.MAX_EMAILS) List<@NotNull String> emails) {

    /** Maximum number of email elements allowed in a single batch request. */
    public static final int MAX_EMAILS = 500;
}
