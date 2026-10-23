package ar.edu.utn.frc.tup.p4.usersservice.shared.notes;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.notes.Note;
import ar.edu.utn.frc.tup.p4.usersservice.users.notes.NoteStore;
import ar.edu.utn.frc.tup.p4.usersservice.users.notes.NotesService;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

/** Bounded Redis adapter isolated from the Users domain. */
@Component
public class RedisNoteStore implements NoteStore {
    /** Namespaced, one key per author. */
    private static final String PREFIX = "notes:v1:author:";
    /** Exactly 24 hours, atomically set with every replacement. */
    private static final Duration TTL = Duration.ofHours(24);
    /** Separate read/write fixed-window budgets. */
    private static final Duration RATE_WINDOW = Duration.ofMinutes(1);
    /** Read budget per minute per person. */
    private static final int READ_LIMIT = 30;
    /** Combined publish/delete budget per minute per person. */
    private static final int WRITE_LIMIT = 10;
    /** JSON follows a fixed UUID prefix so delete cannot race a replacement. */
    private static final int PAYLOAD_OFFSET = 37;
    /** Atomic id-conditional deletion, including expired/missing keys. */
    private static final DefaultRedisScript<Long> DELETE_IF_MATCHES = new DefaultRedisScript<>("""
            local value = redis.call('GET', KEYS[1])
            if value and string.sub(value, 1, 36) == ARGV[1] then
                return redis.call('DEL', KEYS[1])
            end
            return 0
            """, Long.class);
    /** Atomic fixed window; no immortal rate keys after concurrent first calls. */
    private static final DefaultRedisScript<Long> RATE = new DefaultRedisScript<>("""
            local count = redis.call('INCR', KEYS[1])
            if count == 1 then redis.call('PEXPIRE', KEYS[1], ARGV[1]) end
            return count
            """, Long.class);
    /** Existing Redis connection. */
    private final StringRedisTemplate redis;
    /** Existing configured JSON mapper. */
    private final ObjectMapper mapper;

    /** @param template existing Redis connection
     * @param objectMapper existing JSON mapper
     */
    public RedisNoteStore(StringRedisTemplate template, ObjectMapper objectMapper) {
        this.redis = template;
        this.mapper = objectMapper;
    }

    /** @param note a fresh replacement */
    @Override
    public void save(Note note) {
        available(() -> {
            redis.opsForValue().set(PREFIX + note.authorId(), note.id() + "|" + mapper.writeValueAsString(note), TTL);
            return true;
        });
    }

    /** @param authors at most the owner plus twenty authorized peers
     * @return existing notes, never null entries
     */
    @Override
    public List<Note> read(List<UUID> authors) {
        if (authors.isEmpty()) {
            return List.of();
        }
        if (authors.size() > NotesService.MAX_PEERS + 1) {
            throw new IllegalArgumentException("Notes reads must be bounded.");
        }
        return available(() -> decode(redis.opsForValue().multiGet(authors.stream().map(id -> PREFIX + id).toList())));
    }

    private List<Note> decode(List<String> values) {
        List<Note> notes = new ArrayList<>();
        if (values == null) {
            throw ApiException.notesUnavailable();
        }
        for (String value : values) {
            if (value != null) {
                if (value.length() <= PAYLOAD_OFFSET) {
                    throw ApiException.notesUnavailable();
                }
                notes.add(mapper.readValue(value.substring(PAYLOAD_OFFSET), Note.class));
            }
        }
        return notes;
    }

    /** @param author trusted person
     * @param noteId only the matching replacement is removed
     */
    @Override
    public void delete(UUID author, UUID noteId) {
        available(() -> redis.execute(DELETE_IF_MATCHES, List.of(PREFIX + author), noteId.toString()));
    }

    /** @param author trusted person
     * @param mutation selects the combined write budget
     */
    @Override
    public void throttle(UUID author, boolean mutation) {
        Long count = available(() -> redis.execute(RATE,
                List.of("notes:v1:rate:" + (mutation ? "write:" : "read:") + author),
                Long.toString(RATE_WINDOW.toMillis())));
        if (count == null) {
            throw ApiException.notesUnavailable();
        }
        if (count > (mutation ? WRITE_LIMIT : READ_LIMIT)) {
            throw ApiException.tooManyAttempts(RATE_WINDOW);
        }
    }

    private <T> T available(Supplier<T> operation) {
        try {
            return operation.get();
        } catch (DataAccessException | JacksonException exception) {
            ApiException failure = ApiException.notesUnavailable();
            failure.initCause(exception);
            throw failure;
        }
    }
}
