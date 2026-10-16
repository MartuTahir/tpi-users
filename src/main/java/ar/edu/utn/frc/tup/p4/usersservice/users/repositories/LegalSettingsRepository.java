package ar.edu.utn.frc.tup.p4.usersservice.users.repositories;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.LegalSettings;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import java.util.UUID;

/** Persistence for the single {@link LegalSettings} row. */
public interface LegalSettingsRepository extends JpaRepository<LegalSettings, UUID> {

    /**
     * Locks the single settings row so a concurrent change cannot race with a
     * version publish reading the cooldown or fallback locale.
     * @return the settings row under lock
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from LegalSettings s where s.id = '00000000-0000-0000-0000-000000000001'")
    LegalSettings getForUpdate();
}
