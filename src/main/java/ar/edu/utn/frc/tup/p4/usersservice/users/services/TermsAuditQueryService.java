package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.users.dto.TermsAuditEntryResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.TermsAuditPageResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.TermsAuditPersonResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.TermsAuditEvent;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.queries.TermsAuditQuery;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Reads the terms audit log for admins. Only reads: the log has no way to change or remove a row.
 * Built on the criteria API on purpose, so the repository of the log can stay write-only.
 */
@Service
@SuppressWarnings({"PMD.CommentSize", "PMD.AvoidInstantiatingObjectsInLoops"})
public class TermsAuditQueryService {

    /** Escape character of the {@code LIKE} patterns built from what the admin typed. */
    private static final char ESCAPE = '!';

    /** The most people one text filter can resolve to; more would be a vague search anyway. */
    private static final int MAX_PEOPLE = 200;

    /** Attribute of the log rows that holds when they happened. */
    private static final String OCCURRED_AT = "occurredAt";

    /** Reads the log. */
    private final EntityManager entityManager;

    /** Resolves the people the rows name. */
    private final UserRepository users;

    /**
     * @param manager reads the log
     * @param userRepository resolves the people the rows name
     */
    public TermsAuditQueryService(EntityManager manager, UserRepository userRepository) {
        this.entityManager = manager;
        this.users = userRepository;
    }

    /**
     * @param query what the admin asked for
     * @return the requested page of the log, newest first
     */
    @Transactional(readOnly = true)
    public TermsAuditPageResponse search(TermsAuditQuery query) {
        List<UUID> people = query.user() == null ? null : findPeople(query.user());
        if (people != null && people.isEmpty()) {
            return new TermsAuditPageResponse(List.of(), query.page(), query.size(), 0, 0);
        }
        CriteriaBuilder cb = entityManager.getCriteriaBuilder();

        CriteriaQuery<Long> count = cb.createQuery(Long.class);
        Root<TermsAuditEvent> countRoot = count.from(TermsAuditEvent.class);
        count.select(cb.count(countRoot)).where(predicates(cb, countRoot, query, people));
        long total = entityManager.createQuery(count).getSingleResult();

        CriteriaQuery<TermsAuditEvent> rows = cb.createQuery(TermsAuditEvent.class);
        Root<TermsAuditEvent> root = rows.from(TermsAuditEvent.class);
        rows.select(root).where(predicates(cb, root, query, people))
                .orderBy(cb.desc(root.get(OCCURRED_AT)), cb.desc(root.get("id")));
        List<TermsAuditEvent> page = entityManager.createQuery(rows)
                .setFirstResult(query.page() * query.size())
                .setMaxResults(query.size())
                .getResultList();

        Map<UUID, TermsAuditPersonResponse> named = namePeople(page);
        List<TermsAuditEntryResponse> content = page.stream().map(e -> toResponse(e, named)).toList();
        int pages = (int) ((total + query.size() - 1) / query.size());
        return new TermsAuditPageResponse(content, query.page(), query.size(), total, pages);
    }

    private static Predicate[] predicates(CriteriaBuilder cb, Root<TermsAuditEvent> root,
                                          TermsAuditQuery query, List<UUID> people) {
        List<Predicate> all = new ArrayList<>();
        all.add(cb.isNull(root.get("deletedAt")));
        if (!query.actions().isEmpty()) {
            all.add(root.get("action").in(query.actions()));
        }
        if (query.versionCode() != null) {
            all.add(cb.like(cb.lower(root.get("versionCode")), like(query.versionCode()), ESCAPE));
        }
        if (people != null) {
            all.add(cb.or(root.get("actorUserId").in(people), root.get("targetUserId").in(people)));
        }
        if (query.from() != null) {
            all.add(cb.greaterThanOrEqualTo(root.get(OCCURRED_AT), query.from()));
        }
        if (query.to() != null) {
            all.add(cb.lessThan(root.get(OCCURRED_AT), query.to()));
        }
        return all.toArray(new Predicate[0]);
    }

    private List<UUID> findPeople(String text) {
        String pattern = like(text);
        return entityManager.createQuery(
                        "select u.id from User u where lower(u.email) like :q escape '!'"
                                + " or lower(u.firstNames) like :q escape '!'"
                                + " or lower(u.lastNames) like :q escape '!'"
                                + " or lower(concat(u.firstNames, ' ', u.lastNames)) like :q escape '!'",
                        UUID.class)
                .setParameter("q", pattern)
                .setMaxResults(MAX_PEOPLE)
                .getResultList();
    }

    private static String like(String text) {
        String safe = text.toLowerCase(Locale.ROOT)
                .replace(String.valueOf(ESCAPE), String.valueOf(ESCAPE).repeat(2))
                .replace("%", ESCAPE + "%")
                .replace("_", ESCAPE + "_");
        return "%" + safe + "%";
    }

    private Map<UUID, TermsAuditPersonResponse> namePeople(List<TermsAuditEvent> rows) {
        Set<UUID> ids = new HashSet<>();
        for (TermsAuditEvent row : rows) {
            if (row.getActorUserId() != null) {
                ids.add(row.getActorUserId());
            }
            if (row.getTargetUserId() != null) {
                ids.add(row.getTargetUserId());
            }
        }
        Map<UUID, TermsAuditPersonResponse> named = new HashMap<>();
        for (User user : users.findAllById(ids)) {
            named.put(user.getId(), new TermsAuditPersonResponse(user.getId().toString(),
                    (user.getFirstNames() + " " + user.getLastNames()).strip(), user.getEmail()));
        }
        return named;
    }

    private static TermsAuditEntryResponse toResponse(TermsAuditEvent row, Map<UUID, TermsAuditPersonResponse> named) {
        return new TermsAuditEntryResponse(row.getId().toString(), row.getOccurredAt(), row.getAction(),
                row.getActorType(), person(row.getActorUserId(), named), person(row.getTargetUserId(), named),
                row.getVersionId() == null ? null : row.getVersionId().toString(), row.getVersionCode(),
                row.getDetails());
    }

    private static TermsAuditPersonResponse person(UUID id, Map<UUID, TermsAuditPersonResponse> named) {
        if (id == null) {
            return null;
        }
        return named.getOrDefault(id, new TermsAuditPersonResponse(id.toString(), null, null));
    }
}
