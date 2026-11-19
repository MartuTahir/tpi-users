package ar.edu.utn.frc.tup.p4.usersservice.users.controllers;

import ar.edu.utn.frc.tup.p4.authz.RequirePermission;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.courses.CourseCohortAccessClient;
import ar.edu.utn.frc.tup.p4.usersservice.users.courses.CourseCohortAccessClient.Access;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.ProfileResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.OrganizationResourceGuard;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.UserService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CohortStudentProfileControllerTest {

    private final UserService users = mock(UserService.class);
    private final OrganizationResourceGuard guard = mock(OrganizationResourceGuard.class);
    private final CourseCohortAccessClient courses = mock(CourseCohortAccessClient.class);
    private final GatewayPrincipal principal = mock(GatewayPrincipal.class);
    private final CohortStudentProfileController controller =
            new CohortStudentProfileController(users, guard, courses);
    private final UUID organization = UUID.randomUUID();
    private final UUID cohort = UUID.randomUUID();
    private final UUID teacher = UUID.randomUUID();
    private final UUID student = UUID.randomUUID();
    private final ProfileResponse profile = mock(ProfileResponse.class);

    @BeforeEach
    void wire() {
        when(principal.id()).thenReturn(teacher);
        when(users.resolveId("s")).thenReturn(student);
        when(guard.requireReadableTarget(principal, student)).thenReturn(organization);
        when(users.cohortStudentProfile(organization, student)).thenReturn(profile);
    }

    @Test
    void theEndpointAsksForThePermissionAndNotForARole() throws Exception {
        RequirePermission guardAnnotation = CohortStudentProfileController.class
                .getMethod("profile", GatewayPrincipal.class, String.class, UUID.class)
                .getAnnotation(RequirePermission.class);

        assertThat(guardAnnotation.value()).isEqualTo("users.cohort-student-profile.read");
        assertThat(guardAnnotation.legacyRoles()).isEmpty();
        assertThat(guardAnnotation.serviceScopes()).isEmpty();
    }

    @Test
    void aTeacherOfTheCohortReadsAStudentOfTheCohort() {
        when(courses.teaches(organization, cohort, teacher)).thenReturn(Access.ALLOWED);
        when(courses.studies(organization, cohort, student)).thenReturn(Access.ALLOWED);

        assertThat(controller.profile(principal, "s", cohort)).isSameAs(profile);
    }

    @Test
    void aProfessorWhoDoesNotTeachTheCohortIsDeniedBeforeAnythingIsRead() {
        when(courses.teaches(organization, cohort, teacher)).thenReturn(Access.DENIED);

        assertThatThrownBy(() -> controller.profile(principal, "s", cohort)).isInstanceOf(ApiException.class);
        verify(courses, never()).studies(any(), any(), any());
        verify(users, never()).cohortStudentProfile(any(), any());
    }

    @Test
    void aStudentOfAnotherCohortIsDenied() {
        when(courses.teaches(organization, cohort, teacher)).thenReturn(Access.ALLOWED);
        when(courses.studies(organization, cohort, student)).thenReturn(Access.DENIED);

        assertThatThrownBy(() -> controller.profile(principal, "s", cohort)).isInstanceOf(ApiException.class);
        verify(users, never()).cohortStudentProfile(any(), any());
    }

    @Test
    void whenCoursesCannotAnswerNothingIsDisclosed() {
        when(courses.teaches(organization, cohort, teacher)).thenReturn(Access.UNAVAILABLE);

        assertThatThrownBy(() -> controller.profile(principal, "s", cohort))
                .isInstanceOf(ApiException.class).hasMessageContaining("course service did not answer");
        verify(users, never()).cohortStudentProfile(any(), any());
    }
}
