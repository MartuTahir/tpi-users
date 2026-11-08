package ar.edu.utn.frc.tup.p4.usersservice.privacy.retention;

import ar.edu.utn.frc.tup.p4.usersservice.privacy.retention.RetentionFloorPolicy.Floor;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class RetentionFloorPolicyTest {

    private static final Floor B = new Floor(30, 183);
    private static final Floor C = new Floor(730, 1826);
    private static final Floor D = new Floor(1, 1826);

    @Test
    void categoryAAdmitsOnlyZero() {
        assertThat(RetentionFloorPolicy.check('A', 0, new Floor(0, 0), null, null).allowed()).isTrue();
        assertThat(RetentionFloorPolicy.check('A', 5, new Floor(0, 0), null, null).reason())
                .isEqualTo("CATEGORY_A_NOT_EXTENDABLE");
    }

    @Test
    void categoryBIsNeverZeroNorBelowTheFloor() {
        assertThat(RetentionFloorPolicy.check('B', 0, B, null, null).reason())
                .isEqualTo("TERM_CANNOT_BE_ZERO");
        assertThat(RetentionFloorPolicy.check('B', 29, B, null, null).reason())
                .isEqualTo("BELOW_PLATFORM_FLOOR");
        assertThat(RetentionFloorPolicy.check('B', 30, B, null, null).allowed()).isTrue();
    }

    @Test
    void categoryCBelowRecommendedNeedsJustificationAndASecondAdmin() {
        var below = RetentionFloorPolicy.check('C', 1000, C, null, null);

        assertThat(below.allowed()).isTrue();
        assertThat(below.needsJustification()).isTrue();
        assertThat(below.needsSecondApproval()).isTrue();
        assertThat(RetentionFloorPolicy.check('C', 729, C, null, null).allowed()).isFalse();
        assertThat(RetentionFloorPolicy.check('C', 1826, C, null, null).needsSecondApproval()).isFalse();
    }

    @Test
    void categoryDIsNeverZero() {
        assertThat(RetentionFloorPolicy.check('D', 0, D, null, null).allowed()).isFalse();
        assertThat(RetentionFloorPolicy.check('D', 1, D, null, null).allowed()).isTrue();
    }

    @Test
    void aFixedTermCanOnlyBeShortenedAndIgnoresTheFloors() {
        assertThat(RetentionFloorPolicy.check('B', 10, B, 30, null).allowed()).isTrue();
        assertThat(RetentionFloorPolicy.check('B', 31, B, 30, null).reason())
                .isEqualTo("FIXED_TERM_ONLY_SHORTER");
        assertThat(RetentionFloorPolicy.check('B', 0, B, 30, null).allowed()).isFalse();
    }

    @Test
    void longerThanThePublishedTemplateNeedsAJustification() {
        var longer = RetentionFloorPolicy.check('B', 365, B, null, 183);

        assertThat(longer.allowed()).isTrue();
        assertThat(longer.needsJustification()).isTrue();
        assertThat(longer.needsSecondApproval()).isFalse();
        assertThat(RetentionFloorPolicy.check('B', 100, B, null, 183).needsJustification()).isFalse();
    }
}
