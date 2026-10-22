package ar.edu.utn.frc.tup.p4.usersservice.users.controllers;

import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.users.notes.Note;
import ar.edu.utn.frc.tup.p4.usersservice.users.notes.NoteText;
import ar.edu.utn.frc.tup.p4.usersservice.users.notes.NotesService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/** Private person-only ephemeral Notes API. */
@RestController
@RequestMapping("${app.api.private-path}/notes")
@PreAuthorize("principal.isPerson()")
@Tag(name = "Ephemeral notes")
@ApiResponse(responseCode = "429", description = "Notes request budget exhausted; type rate-limited.",
        headers = @Header(name = "Retry-After", description = "Seconds before retrying.",
                schema = @Schema(type = "integer", example = "60")),
        content = @Content(mediaType = "application/problem+json",
                schema = @Schema(ref = "#/components/schemas/ProblemDetail")))
@ApiResponse(responseCode = "503", description = "Notes storage unavailable; type notes-unavailable.",
        content = @Content(mediaType = "application/problem+json",
                schema = @Schema(ref = "#/components/schemas/ProblemDetail")))
public class NotesController {
    /** Notes use cases. */
    private final NotesService notes;

    /** @param service Notes use cases */
    public NotesController(NotesService service) {
        this.notes = service;
    }

    /** @param principal trusted gateway person
     * @param cohort one untrusted candidate cohort
     * @param peers bounded untrusted peer candidates
     * @param authorRole administrator-only role filter
     * @param after administrator-only account cursor
     * @return independently authorized live notes
     */
    @Operation(summary = "Live notes: verified academic peers or administrator discovery",
            description = "Optional cohort_id and at most 20 peer_ids are candidates, never authority. "
                     + "Administrators use author_role (ALL or an account role) and an optional after UUID. "
                     + "Each administrator window inspects at most 20 active accounts; next_cursor continues discovery. "
                      + "The current database role authorizes administrator access. Partial academic failures are flagged.")
    @ApiResponse(responseCode = "200", description = "Bounded live-note window, not a page-number envelope.",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = NotesService.Feed.class)))
    @GetMapping
    public NotesService.Feed feed(@AuthenticationPrincipal GatewayPrincipal principal,
                                 @RequestParam(name = "cohort_id", required = false) UUID cohort,
                                  @RequestParam(name = "peer_ids", defaultValue = "") List<UUID> peers,
                                  @RequestParam(name = "author_role", required = false) String authorRole,
                                  @RequestParam(name = "after", required = false) UUID after) {
        return notes.feed(principal.id(), cohort, peers, authorRole, after);
    }

    /** @param principal trusted gateway person
     * @param request plain text only
     * @return a fresh replacement with exactly 24 hours of life
     */
    @Operation(summary = "Replace my note (1–80 Unicode graphemes; 24-hour TTL)")
    @ApiResponse(responseCode = "200", description = "Server-confirmed replacement note.",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = Note.class)))
    @PutMapping("/me")
    public Note publish(@AuthenticationPrincipal GatewayPrincipal principal, @Valid @RequestBody Publication request) {
        return notes.publish(principal.id(), request.text());
    }

    /** @param principal trusted gateway person
     * @param noteId replacement-specific id, never an owner id
     * @return idempotent no-content result, including stale and expired ids
     */
    @Operation(summary = "Delete my note only if its replacement id still matches")
    @ApiResponse(responseCode = "204", description = "Deleted, already expired, absent or replaced; no response body.",
            content = @Content)
    @DeleteMapping("/me/{noteId}")
    public ResponseEntity<Void> delete(@AuthenticationPrincipal GatewayPrincipal principal, @PathVariable UUID noteId) {
        notes.delete(principal.id(), noteId);
        return ResponseEntity.noContent().build();
    }

    /** Text-only mutation body.
     * @param text content, independently validated as graphemes by the use case
     */
    public record Publication(@NotNull @Size(max = NoteText.MAX_CODE_UNITS) String text) { }
}
