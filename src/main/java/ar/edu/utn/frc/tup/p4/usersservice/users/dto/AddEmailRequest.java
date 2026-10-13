package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;

/**
 * Adds an email to the whitelist, with an optional role.
 *
 * @param email the email to authorize
 * @param role the role to grant, as a raw string; PROFESSOR when absent
 */
public record AddEmailRequest(@NotBlank @Email String email, String role) {

    // `role` is a raw, OPTIONAL string — not the enum — for two reasons: an
    // invalid enum value would otherwise fail Jackson deserialization before
    // Bean Validation runs (a generic "body is not valid JSON" 400 instead of
    // an explicit message), and clients that predate GESTOR (e.g.
    // scripts/regresion.sh) still send email-only payloads. The controller
    // forwards it untouched; WhitelistService.add() parses it (defaulting to
    // PROFESSOR when absent) and validates it is ADMIN/GESTOR/PROFESSOR; the
    // actor-to-target matrix decides who may grant each one.
}
