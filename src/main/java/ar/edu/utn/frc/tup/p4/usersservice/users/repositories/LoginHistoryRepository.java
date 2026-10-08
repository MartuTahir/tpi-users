package ar.edu.utn.frc.tup.p4.usersservice.users.repositories;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.LoginHistory;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import java.util.List;
import java.util.UUID;

/** Persistence for {@link LoginHistory}. */
public interface LoginHistoryRepository extends JpaRepository<LoginHistory, UUID> {

    /**
     * A user's active logins.
     *
     * @param userId the user whose history is read
     * @return their active rows, in no particular order
     */
    List<LoginHistory> findByUserIdAndDeletedAtIsNull(UUID userId);

    /**
     * One page of a user's active logins.
     *
     * @param userId the user whose history is read
     * @param pageable page bounds and deterministic ordering
     * @return the page and totals, excluding soft-deleted rows
     */
    Page<LoginHistory> findByUserIdAndDeletedAtIsNull(UUID userId, Pageable pageable);

    boolean existsByUserIdAndDeletedAtIsNull(UUID userId);

    boolean existsByUserIdAndBrowserFamilyAndOsFamilyAndDeletedAtIsNull(UUID userId, String browserFamily, String osFamily);

    boolean existsByUserIdAndCountryAndCityAndDeletedAtIsNull(UUID userId, String country, String city);
}
