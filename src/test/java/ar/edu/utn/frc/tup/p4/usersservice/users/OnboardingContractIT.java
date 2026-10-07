package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.users.dto.OnboardingRequest;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Etapa 4 criterion 1: onboarding body no longer carries githubUsername / avatarRef. */
class OnboardingContractIT {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void onboarding_request_only_has_tourOk() throws Exception {
        OnboardingRequest req = mapper.readValue("""
                {"tour_ok":true,"github_username":"should-be-ignored","avatar_ref":"x"}
                """, OnboardingRequest.class);
        assertThat(req.tourOk()).isTrue();
        assertThat(OnboardingRequest.class.getRecordComponents())
                .extracting(c -> {
                    JsonProperty wire = c.getAccessor().getAnnotation(JsonProperty.class);
                    return wire == null ? c.getName() : wire.value();
                })
                .containsExactly("tour_ok");
    }
}
