package ar.edu.utn.frc.tup.p4.usersservice.auth;

import ar.edu.utn.frc.tup.p4.usersservice.auth.services.AuthService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.InvitationRedeemService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.SessionCookieService;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ClientContext;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ErrorTypes;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.InvitationRedemptionService;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.InvitationRedemptionService.CourseCheck;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Mapping of the {@link CourseCheck} outcomes to the public errors. Nothing is
 * consumed before the transaction for any of them.
 */
class InvitationRedeemServiceTest {

    private InvitationRedemptionService redemption;
    private AuthService auth;
    private SessionCookieService cookies;
    private InvitationRedeemService service;

    @BeforeEach
    void setUp() {
        redemption = mock(InvitationRedemptionService.class);
        auth = mock(AuthService.class);
        cookies = mock(SessionCookieService.class);
        service = new InvitationRedeemService(redemption, auth, cookies,
                mock(PlatformTransactionManager.class));
    }

    private void expect(CourseCheck check, Object type) {
        when(redemption.verifyCourseCode("token", "code")).thenReturn(check);

        assertThatThrownBy(() -> service.redeem("token", "code", ClientContext.NONE,
                mock(HttpServletResponse.class)))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getType())
                .isEqualTo(type);
        verifyNoInteractions(auth, cookies);
    }

    @Test
    void UNAVAILABLE_maps_to_course_unavailable() {
        expect(CourseCheck.UNAVAILABLE, ErrorTypes.COURSE_UNAVAILABLE);
    }

    @Test
    void LOCKED_maps_to_invitation_locked() {
        expect(CourseCheck.LOCKED, ErrorTypes.INVITATION_LOCKED);
    }

    @Test
    void INVALID_TOKEN_maps_to_invalid_invitation() {
        expect(CourseCheck.INVALID_TOKEN, ErrorTypes.INVALID_INVITATION);
    }

    @Test
    void NOT_MEMBER_maps_to_invalid_code() {
        expect(CourseCheck.NOT_MEMBER, ErrorTypes.INVALID_CODE);
    }

    @Test
    void the_status_of_the_mapping_is_the_contract_one() {
        when(redemption.verifyCourseCode("token", "code")).thenReturn(CourseCheck.INVALID_TOKEN);

        assertThatThrownBy(() -> service.redeem("token", "code", ClientContext.NONE,
                mock(HttpServletResponse.class)))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getStatus().value())
                .isEqualTo(404);
    }
}
