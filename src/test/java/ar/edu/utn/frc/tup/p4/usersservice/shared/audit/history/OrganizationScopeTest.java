package ar.edu.utn.frc.tup.p4.usersservice.shared.audit.history;

import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** How the audit log is cut by organization, decided without a database. */
class OrganizationScopeTest {

    private final UUID organization = UUID.randomUUID();
    private final CriteriaBuilder builder = mock(CriteriaBuilder.class);
    @SuppressWarnings("unchecked")
    private final Root<Object> root = mock(Root.class);
    @SuppressWarnings("unchecked")
    private final Path<Object> organizationPath = mock(Path.class);
    private final Predicate equal = mock(Predicate.class);
    private final Predicate isNull = mock(Predicate.class);

    @Test
    void only_a_platform_only_kind_asked_by_an_organization_is_hidden() {
        assertThat(OrganizationScope.hidden(false, organization)).isTrue();
        assertThat(OrganizationScope.hidden(false, null)).isFalse();
        assertThat(OrganizationScope.hidden(true, organization)).isFalse();
        assertThat(OrganizationScope.hidden(true, null)).isFalse();
    }

    @Test
    void an_organization_caller_gets_only_the_rows_of_its_own_organization() {
        when(root.get(OrganizationScope.ATTRIBUTE)).thenReturn(organizationPath);
        when(builder.equal(organizationPath, organization)).thenReturn(equal);
        List<Predicate> predicates = new ArrayList<>();

        OrganizationScope.restrict(predicates, builder, root, true, organization);

        assertThat(predicates).containsExactly(equal);
    }

    @Test
    void the_platform_caller_gets_only_the_platform_rows_of_an_organization_scoped_kind() {
        when(root.get(OrganizationScope.ATTRIBUTE)).thenReturn(organizationPath);
        when(builder.isNull(organizationPath)).thenReturn(isNull);
        List<Predicate> predicates = new ArrayList<>();

        OrganizationScope.restrict(predicates, builder, root, true, null);

        assertThat(predicates).containsExactly(isNull);
    }

    @Test
    void a_platform_only_kind_has_no_organization_column_to_cut_by() {
        List<Predicate> predicates = new ArrayList<>();

        OrganizationScope.restrict(predicates, builder, root, false, null);

        assertThat(predicates).isEmpty();
        verifyNoInteractions(builder, root);
        verify(root, org.mockito.Mockito.never()).get(OrganizationScope.ATTRIBUTE);
    }
}
