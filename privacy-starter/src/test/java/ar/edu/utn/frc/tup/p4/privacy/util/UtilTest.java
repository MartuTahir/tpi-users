package ar.edu.utn.frc.tup.p4.privacy.util;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

class UtilTest {

    @Test
    void anonymizedLabelAndEmailDoNotCarryTheOriginal() {
        String id = "3f2a9c1e-0000-4000-8000-000000000001";

        assertThat(Anonymizer.label(id)).isEqualTo("Usuario anonimizado #3f2a9c");
        assertThat(Anonymizer.erasedEmail(id)).isEqualTo("erased+" + id + "@invalid");
    }

    @Test
    void dissociationYieldsFreshUnrelatedIds() {
        assertThat(Dissociator.newPseudonym()).isNotEqualTo(Dissociator.newPseudonym());
    }

    @Test
    void theLegajoHashIsStableCaseInsensitiveAndKeyDependent() {
        byte[] key = "k1".getBytes(StandardCharsets.UTF_8);
        byte[] other = "k2".getBytes(StandardCharsets.UTF_8);

        assertThat(LegajoHasher.hash(key, " 12345a ")).isEqualTo(LegajoHasher.hash(key, "12345A"));
        assertThat(LegajoHasher.hash(key, "12345A")).isNotEqualTo(LegajoHasher.hash(other, "12345A"));
        assertThat(LegajoHasher.hash(key, "12345A")).hasSize(64).doesNotContain("12345");
    }
}
