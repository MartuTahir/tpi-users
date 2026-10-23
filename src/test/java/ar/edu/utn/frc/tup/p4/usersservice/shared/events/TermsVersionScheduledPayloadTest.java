package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** DEC-T22 - the payload cannot carry a {@code requiresApproval} that contradicts its enforcement date. */
class TermsVersionScheduledPayloadTest {

    private static final Instant EFFECTIVE_FROM = Instant.parse("2026-03-01T00:00:00Z");
    private static final Instant ENFORCEMENT = Instant.parse("2026-03-15T00:00:00Z");

    @Test
    void of_derivesRequiresApprovalFromTheEnforcementDate() {
        assertThat(TermsVersionScheduledPayload.of("v2", EFFECTIVE_FROM, ENFORCEMENT).requiresApproval()).isTrue();
        assertThat(TermsVersionScheduledPayload.of("v2", EFFECTIVE_FROM, null).requiresApproval()).isFalse();
    }

    @Test
    void constructor_rejectsRequiresApprovalWithoutAnEnforcementDate() {
        assertThatThrownBy(() -> new TermsVersionScheduledPayload("v2", EFFECTIVE_FROM, null, true))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void constructor_rejectsAnEnforcementDateWithoutRequiresApproval() {
        assertThatThrownBy(() -> new TermsVersionScheduledPayload("v2", EFFECTIVE_FROM, ENFORCEMENT, false))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void constructor_rejectsAMissingRequiresApproval() {
        assertThatThrownBy(() -> new TermsVersionScheduledPayload("v2", EFFECTIVE_FROM, null, null))
                .isInstanceOf(NullPointerException.class);
    }
}
