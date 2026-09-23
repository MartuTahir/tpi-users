package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import jakarta.validation.constraints.NotBlank;

/**
 * What the SPA forwards from the provider redirect: the grant and our state.
 *
 * @param code the authorization grant returned by the provider
 * @param state the single-use state issued before the redirect
 */
public record GitLinkCallbackRequest(@NotBlank String code, @NotBlank String state) { }
