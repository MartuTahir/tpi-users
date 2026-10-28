package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class StaffInvitationWireContractTest {
    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules()
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    @Test
    void serializesFrozenInvitationWireShapes() throws Exception {
        assertThat(mapper.writeValueAsString(new WhitelistEntryResponse("id", "a@b", Role.PROFESSOR,
                Instant.parse("2026-10-09T00:00:00Z"), null)))
                .isEqualTo("{\"id\":\"id\",\"email\":\"a@b\",\"role\":\"PROFESSOR\",\"created_at\":\"2026-10-09T00:00:00Z\",\"invitation\":null}");
        assertThat(mapper.writeValueAsString(new WhitelistEntryResponse("id", "a@b", Role.PROFESSOR,
                Instant.parse("2026-10-09T00:00:00Z"), new WhitelistEntryResponse.InvitationMetadata(
                "invite", "ISSUED", Instant.parse("2026-10-16T00:00:00Z")))))
                .contains("\"invitation\":{\"id\":\"invite\",\"state\":\"ISSUED\",\"expires_at\":\"2026-10-16T00:00:00Z\"}");
        assertThat(mapper.writeValueAsString(new StaffInvitationPeekResponse(Role.GESTOR, "register",
                Instant.parse("2026-10-16T00:00:00Z"), "ana@frc.utn.edu.ar")))
                .isEqualTo("{\"role\":\"GESTOR\",\"next_step\":\"register\",\"expires_at\":\"2026-10-16T00:00:00Z\","
                        + "\"email\":\"ana@frc.utn.edu.ar\"}");
        assertThat(mapper.writeValueAsString(new StaffInvitationStepResponse("verify_email")))
                .isEqualTo("{\"next_step\":\"verify_email\"}");
        assertThat(mapper.writeValueAsString(new StaffInvitationRegisterRequest(
                "token", "First", "Last", "secret", "secret", "v1", "pending/invitation/h/x.png")))
                .isEqualTo("{\"token\":\"token\",\"first_names\":\"First\",\"last_names\":\"Last\","
                        + "\"password\":\"secret\",\"password_confirmation\":\"secret\",\"terms_version\":\"v1\","
                        + "\"organization_slug\":null,\"avatar_key\":\"pending/invitation/h/x.png\"}")
                .doesNotContain("email", "invitation_code");
        assertThat(mapper.writeValueAsString(new StaffInvitationVerifyOtpRequest("token", "123456")))
                .isEqualTo("{\"token\":\"token\",\"code\":\"123456\",\"organization_slug\":null}");
        assertThat(mapper.writeValueAsString(new StaffInvitationResendOtpRequest("token")))
                .isEqualTo("{\"token\":\"token\",\"organization_slug\":null}");
    }
}
