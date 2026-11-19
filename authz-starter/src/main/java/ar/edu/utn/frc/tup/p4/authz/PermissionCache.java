package ar.edu.utn.frc.tup.p4.authz;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** Bounded LRU cache with per-user/organization single flight and invalidation fencing. */
public final class PermissionCache {
    public record Lookup(PermissionSnapshot snapshot, String source, String reasonCode, long ageSeconds) {
        public boolean available() { return snapshot != null; }
    }

    private record CacheKey(UUID userId, UUID organizationId) { }
    private record Entry(PermissionSnapshot snapshot, Instant loadedAt) { }
    private static final class Cell {
        private Entry entry;
        private final java.util.concurrent.locks.ReentrantLock lock = new java.util.concurrent.locks.ReentrantLock();
    }
    private final Map<CacheKey, Cell> cells = new LinkedHashMap<>(16, 0.75f, true);
    private final PermissionSource source;
    private final Clock clock;
    private final AuthzProperties.Cache config;

    public PermissionCache(PermissionSource source, Clock clock, AuthzProperties.Cache config) {
        this.source = source;
        this.clock = clock;
        this.config = config;
    }

    public Lookup get(UUID userId, UUID organizationId) { return get(userId, organizationId, true); }

    /** Cache partition includes both principals; platform accounts use a null organization key. */
    public Lookup get(UUID userId, UUID organizationId, boolean allowStale) {
        if (userId == null) { return denied("missing_context"); }
        CacheKey key = new CacheKey(userId, organizationId);
        final Cell cell;
        synchronized (cells) {
            cell = cells.computeIfAbsent(key, ignored -> new Cell());
            while (cells.size() > config.getMaxEntries()) {
                cells.remove(cells.keySet().iterator().next());
            }
        }
        cell.lock.lock();
        try {
            if (!current(key, cell)) { return denied("cache_invalidated"); }
            Entry saved = cell.entry;
            if (saved != null && age(saved).compareTo(config.getTtl()) < 0) {
                return found(saved, "cache");
            }
            try {
                PermissionSnapshot snapshot = source.load(userId);
                if (snapshot == null || !userId.equals(snapshot.userId())) {
                    throw new UsersUnavailableException();
                }
                // The event removes the Cell, including while load() is blocked.
                synchronized (cells) {
                    if (cells.get(key) != cell) { return denied("cache_invalidated"); }
                    cell.entry = new Entry(snapshot, clock.instant());
                    return found(cell.entry, "users");
                }
            } catch (PermissionSourceRejectedException exception) {
                cell.entry = null;
                return denied("permission_source_rejected");
            } catch (RuntimeException exception) {
                synchronized (cells) {
                    if (cells.get(key) != cell) { return denied("cache_invalidated"); }
                    if (!allowStale) {
                        return new Lookup(null, "deny_no_source", "sensitive_users_unavailable", 0);
                    }
                    if (saved != null && age(saved).compareTo(config.getTtl().plus(config.getStaleGrace())) < 0) {
                        return new Lookup(saved.snapshot(), "stale_cache", "users_unavailable", age(saved).toSeconds());
                    }
                    return new Lookup(null, "deny_no_source", saved == null ? "users_unavailable" : "cache_expired",
                            saved == null ? 0 : age(saved).toSeconds());
                }
            }
        } finally { cell.lock.unlock(); }
    }

    private boolean current(CacheKey key, Cell cell) {
        synchronized (cells) { return cells.get(key) == cell; }
    }
    private Duration age(Entry entry) {
        Duration elapsed = Duration.between(entry.loadedAt(), clock.instant());
        return elapsed.isNegative() ? Duration.ZERO : elapsed;
    }
    private Lookup found(Entry entry, String origin) {
        return new Lookup(entry.snapshot(), origin, "permission_granted", age(entry).toSeconds());
    }
    private Lookup denied(String reason) { return new Lookup(null, "deny_no_source", reason, 0); }
    public void invalidate(UUID userId) {
        synchronized (cells) { cells.keySet().removeIf(key -> key.userId().equals(userId)); }
    }
    public void invalidateAll() { synchronized (cells) { cells.clear(); } }
    public int size() { synchronized (cells) { return cells.size(); } }
}
