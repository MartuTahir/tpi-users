package ar.edu.utn.frc.tup.p4.usersservice.users.repositories;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.PlatformSettings;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

/**
 * Spring Data repository for the single {@link PlatformSettings} row.
 */
public interface PlatformSettingsRepository extends JpaRepository<PlatformSettings, UUID> {
}
