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
import jakarta.persistence.criteria.Subquery;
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
        CriteriaBuilder cb = entityManager.getCriteriaBuilder();

        CriteriaQuery<Long> count = cb.createQuery(Long.class);
        Root<TermsAuditEvent> countRoot = count.from(TermsAuditEvent.class);
        count.select(cb.count(countRoot)).where(predicates(cb, count, countRoot, query));
        long total = entityManager.createQuery(count).getSingleResult();

        CriteriaQuery<TermsAuditEvent> rows = cb.createQuery(TermsAuditEvent.class);
        Root<TermsAuditEvent> root = rows.from(TermsAuditEvent.class);
        rows.select(root).where(predicates(cb, rows, root, query))
                .orderBy(cb.desc(root.get(OCCURRED_AT)), cb.desc(root.get("id")));
        long offset = (long) query.page() * query.size();
        if (offset >= total) {
            return new TermsAuditPageResponse(List.of(), query.page(), query.size(), total,
                    (int) ((total + query.size() - 1) / query.size()));
        }
        List<TermsAuditEvent> page = entityManager.createQuery(rows)
                .setFirstResult((int) offset)
                .setMaxResults(query.size())
                .getResultList();

        Map<UUID, TermsAuditPersonResponse> named = namePeople(page);
        List<TermsAuditEntryResponse> content = page.stream().map(e -> toResponse(e, named)).toList();
        int pages = (int) ((total + query.size() - 1) / query.size());
        return new TermsAuditPageResponse(content, query.page(), query.size(), total, pages);
    }

    private static Predicate[] predicates(CriteriaBuilder cb, CriteriaQuery<?> cq, Root<TermsAuditEvent> root,
                                          TermsAuditQuery query) {
        List<Predicate> all = new ArrayList<>();
        all.add(cb.isNull(root.get("deletedAt")));
        if (!query.actions().isEmpty()) {
            all.add(root.get("action").in(query.actions()));
        }
        if (query.versionCode() != null) {
            all.add(cb.like(cb.lower(root.get("versionCode")), like(query.versionCode()), ESCAPE));
        }
        if (query.user() != null) {
            Subquery<UUID> matching = cq.subquery(UUID.class);
            Root<User> person = matching.from(User.class);
            String pattern = like(query.user());
            matching.select(person.get("id")).where(cb.or(
                    cb.like(cb.lower(person.get("email")), pattern, ESCAPE),
                    cb.like(cb.lower(person.get("firstNames")), pattern, ESCAPE),
                    cb.like(cb.lower(person.get("lastNames")), pattern, ESCAPE),
                    cb.like(cb.lower(cb.concat(cb.concat(person.get("firstNames"), " "), person.get("lastNames"))),
                            pattern, ESCAPE)));
            all.add(cb.or(root.get("actorUserId").in(matching), root.get("targetUserId").in(matching)));
        }
        if (!query.roles().isEmpty()) {
            Subquery<UUID> matching = cq.subquery(UUID.class);
            Root<User> person = matching.from(User.class);
            matching.select(person.get("id")).where(person.get("role").in(query.roles()));
            all.add(cb.or(root.get("actorUserId").in(matching), root.get("targetUserId").in(matching)));
        }
        if (query.from() != null) {
            all.add(cb.greaterThanOrEqualTo(root.get(OCCURRED_AT), query.from()));
        }
        if (query.to() != null) {
            all.add(cb.lessThan(root.get(OCCURRED_AT), query.to()));
        }
        return all.toArray(new Predicate[0]);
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
