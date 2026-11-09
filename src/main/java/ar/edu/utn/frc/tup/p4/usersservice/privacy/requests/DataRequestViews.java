package ar.edu.utn.frc.tup.p4.usersservice.privacy.requests;

import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos.DataRequestResponse;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos.IdentityBlock;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos.TimelineEntry;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Builds the bodies the API returns for requests, with their timeline. */
@Component
public class DataRequestViews {

    /** JDBC access to the timeline. */
    private final JdbcTemplate jdbc;

    /** Accounts, for the identity block. */
    private final UserRepository users;

    /**
     * @param jdbcTemplate JDBC access
     * @param userRepository accounts
     */
    public DataRequestViews(JdbcTemplate jdbcTemplate, UserRepository userRepository) {
        this.jdbc = jdbcTemplate;
        this.users = userRepository;
    }

    /**
     * @param request      the request
     * @param withTimeline whether to include what happened
     * @return the body, with no identity
     */
    public DataRequestResponse of(DataRequest request, boolean withTimeline) {
        return new DataRequestResponse(request.id().toString(), request.number(),
                request.type().name(), request.status().name(), request.requesterType().name(),
                request.channel(), request.responseChannel(), request.tier().name(),
                request.locale(), request.declaredReceivedAt(), request.dueAt(),
                request.warningAt(), request.overdue(),
                request.decision() == null ? null : request.decision().name(),
                request.decisionNorm(), request.scopeDataKeys(), request.createdAt(),
                withTimeline ? timeline(request.id()) : List.of(), false);
    }

    /**
     * @param userId the person
     * @return their identity, if the account exists
     */
    public Optional<IdentityBlock> identity(UUID userId) {
        return users.findById(userId).map(user -> new IdentityBlock(user.getId().toString(),
                user.getFirstNames(), user.getLastNames(), user.getEmail(), user.getLegajo()));
    }

    private List<TimelineEntry> timeline(UUID requestId) {
        return jdbc.query("SELECT event, from_status, to_status, actor_role, created_at "
                + "FROM data_request_log WHERE data_request_id = ? ORDER BY created_at, seq",
                (rs, row) -> new TimelineEntry(rs.getString("event"), rs.getString("from_status"),
                        rs.getString("to_status"), rs.getString("actor_role"),
                        rs.getObject("created_at", LocalDateTime.class).toInstant(ZoneOffset.UTC)),
                requestId.toString());
    }
}
