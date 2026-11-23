package ar.edu.utn.frc.tup.p4.usersservice.auth.repositories;

import ar.edu.utn.frc.tup.p4.usersservice.auth.entities.AgentPersonalAccessToken;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Storage of agent personal access tokens. */
public interface AgentPersonalAccessTokenRepository extends JpaRepository<AgentPersonalAccessToken, UUID> {

    /**
     * Finds a token by the hash of its secret.
     *
     * @param tokenHash SHA-256 of the secret, base64url
     * @return the token, if one has that hash
     */
    Optional<AgentPersonalAccessToken> findByTokenHash(String tokenHash);

    /**
     * Lists an owner's tokens inside an organization, newest first.
     *
     * @param organizationId organization
     * @param professorId owner
     * @return the tokens
     */
    List<AgentPersonalAccessToken> findByOrganizationIdAndProfessorIdOrderByCreatedAtDesc(
            UUID organizationId, UUID professorId);

    /**
     * Counts the tokens an owner can still exchange.
     *
     * @param professorId owner
     * @param now the instant to judge expiry at
     * @return not revoked and not expired tokens
     */
    @Query("select count(t) from AgentPersonalAccessToken t "
            + "where t.professorId = :professorId and t.revokedAt is null and t.expiresAt > :now")
    long countActive(@Param("professorId") UUID professorId, @Param("now") Instant now);

    /**
     * Reads the revocation flag straight from the table, never from a cached entity.
     *
     * @param id token id
     * @return true when the token is revoked
     */
    @Query("select (count(t) > 0) from AgentPersonalAccessToken t where t.id = :id and t.revokedAt is not null")
    boolean isRevoked(@Param("id") UUID id);

    /**
     * Ids of an owner's tokens that are not revoked yet.
     *
     * @param professorId owner
     * @return token ids
     */
    @Query("select t from AgentPersonalAccessToken t where t.professorId = :professorId and t.revokedAt is null")
    List<AgentPersonalAccessToken> findUnrevokedByProfessor(@Param("professorId") UUID professorId);

    /**
     * Tokens of an organization that are not revoked yet.
     *
     * @param organizationId organization
     * @return the tokens
     */
    @Query("select t from AgentPersonalAccessToken t "
            + "where t.organizationId = :organizationId and t.revokedAt is null")
    List<AgentPersonalAccessToken> findUnrevokedByOrganization(@Param("organizationId") UUID organizationId);

    /**
     * Records a use, at most once per cutoff, in one statement.
     *
     * @param id token id
     * @param now the use instant
     * @param cutoff only a token last used before this instant (or never) is updated
     * @return 1 when it was updated
     */
    @Transactional
    @Modifying
    @Query("update AgentPersonalAccessToken t set t.lastUsedAt = :now "
            + "where t.id = :id and (t.lastUsedAt is null or t.lastUsedAt < :cutoff)")
    int touchLastUsed(@Param("id") UUID id, @Param("now") Instant now, @Param("cutoff") Instant cutoff);
}
