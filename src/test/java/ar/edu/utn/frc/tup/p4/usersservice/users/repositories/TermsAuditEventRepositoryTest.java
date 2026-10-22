package ar.edu.utn.frc.tup.p4.usersservice.users.repositories;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** The audit log can be written and nothing else: there is no way to change or remove a row from code. */
class TermsAuditEventRepositoryTest {

    @Test
    void the_repository_only_offers_to_save() {
        List<String> offered = Arrays.stream(TermsAuditEventRepository.class.getMethods())
                .map(Method::getName)
                .distinct()
                .toList();

        assertThat(offered).containsExactly("save");
    }
}
