package ar.edu.utn.frc.tup.p4.usersservice.users.notes;

import java.util.List;
import java.util.UUID;

/** Notes-specific ephemeral persistence port; Users has no Redis dependency. */
public interface NoteStore {
    /** @param note replacement with a native 24-hour lifetime */
    void save(Note note);
    /** @param authors bounded authorized authors
     * @return existing notes, without null placeholders
     */
    List<Note> read(List<UUID> authors);
    /** @param author trusted caller
     * @param noteId only this replacement may be removed
     */
    void delete(UUID author, UUID noteId);
    /** @param author trusted caller
     * @param mutation selects the separate write budget
     */
    void throttle(UUID author, boolean mutation);
}
