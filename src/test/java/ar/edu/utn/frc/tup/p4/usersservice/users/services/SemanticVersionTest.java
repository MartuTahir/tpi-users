package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/** Parsing and comparison of `vX.Y.Z`/legacy `vN` terms-version codes. */
class SemanticVersionTest {

    @Test
    void parse_acceptsTheFullFormRegardlessOfCase() {
        assertThat(SemanticVersion.parse("v1.2.3")).contains(new SemanticVersion(1, 2, 3));
        assertThat(SemanticVersion.parse("V1.2.3")).contains(new SemanticVersion(1, 2, 3));
    }

    @Test
    void parse_acceptsTheLegacyBareFormRegardlessOfCase() {
        assertThat(SemanticVersion.parse("v5")).contains(new SemanticVersion(5, 0, 0));
        assertThat(SemanticVersion.parse("V5")).contains(new SemanticVersion(5, 0, 0));
    }

    @Test
    void parse_neverThrowsOnDigitsThatOverflowInt() {
        Optional<SemanticVersion> result = SemanticVersion.parse("v99999999999.0.0");

        assertThat(result).isEmpty();
    }

    @Test
    void parse_rejectsSomethingThatIsNeitherForm() {
        assertThat(SemanticVersion.parse("not-a-version")).isEmpty();
        assertThat(SemanticVersion.parse(null)).isEmpty();
    }

    @Test
    void isHigher_trueWhenTheCandidateIsAHigherVersion() {
        assertThat(SemanticVersion.isHigher("v2.0.0", "v1.9.9")).isTrue();
    }

    @Test
    void isHigher_falseWhenTheCandidateIsNotHigher() {
        assertThat(SemanticVersion.isHigher("v1.0.0", "v1.0.0")).isFalse();
        assertThat(SemanticVersion.isHigher("v1.0.0", "v2.0.0")).isFalse();
    }

    @Test
    void isHigher_failsOpenWhenEitherSideDoesNotParse() {
        assertThat(SemanticVersion.isHigher("not-a-version", "v1.0.0")).isTrue();
        assertThat(SemanticVersion.isHigher("v1.0.0", "not-a-version")).isTrue();
    }
}
