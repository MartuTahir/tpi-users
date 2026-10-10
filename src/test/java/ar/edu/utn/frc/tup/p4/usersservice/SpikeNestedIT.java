package ar.edu.utn.frc.tup.p4.usersservice;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.LoginHistory;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.LoginHistoryRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.NestedTransactionNotSupportedException;

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

@SpringBootTest
@ActiveProfiles("test")
public class SpikeNestedIT {
    @Autowired private PlatformTransactionManager txManager;
    @Autowired private LoginHistoryRepository repo;
    
    @Test
    @Transactional
    public void testNested() {
        TransactionTemplate template = new TransactionTemplate(txManager);
        template.setPropagationBehavior(TransactionDefinition.PROPAGATION_NESTED);
        
        repo.save(LoginHistory.create(UUID.randomUUID(), Instant.now(), "127", "agent", "AR", "Cordoba"));
        
        try {
            template.executeWithoutResult(status -> {
                throw new RuntimeException("Forced failure");
            });
        } catch (NestedTransactionNotSupportedException e) {
            System.out.println("NESTED_NOT_SUPPORTED");
            throw e;
        } catch (RuntimeException e) {
            System.out.println("NESTED_SUPPORTED_AND_ROLLED_BACK");
        }
    }
}
