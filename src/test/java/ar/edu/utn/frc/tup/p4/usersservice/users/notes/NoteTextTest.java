package ar.edu.utn.frc.tup.p4.usersservice.users.notes;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class NoteTextTest {
    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "\t\n", "\u00a0\u2003", "\u200b", "\u0301", "\u0903", "\u20dd",
            "<img src=x onerror=alert(1)>", "<b>visible</b>", "<!-- comment -->", "<!DOCTYPE html>",
            "<script>alert(1)</script>", "<?xml version='1.0'?>"})
    void rejectsBlankInvisibleAndMarkup(String text) {
        assertThatThrownBy(() -> NoteText.validate(text)).isInstanceOf(ApiException.class);
    }

    @Test
    void countsExtendedGraphemesRatherThanUtf16Units() {
        for (String grapheme : new String[]{"a", "e\u0301", "👩🏽‍💻", "🇦🇷", "👨‍👩‍👧‍👦"}) {
            assertThat(NoteText.validate(grapheme.repeat(80))).isEqualTo(grapheme.repeat(80));
            assertThatThrownBy(() -> NoteText.validate(grapheme.repeat(81))).isInstanceOf(ApiException.class);
        }
    }

    @Test
    void preservesPlainTextWithoutInterpretingUrls() {
        assertThat(NoteText.validate("  https://example.test a < b  ")).isEqualTo("https://example.test a < b");
    }

    @ParameterizedTest
    @ValueSource(strings = {"a < b > c", "2 < 3 > 1; a < b; x > y; a < b > c", "a < B > c"})
    void preservesLiteralComparisonsAcceptedByTheComposer(String text) {
        assertThat(NoteText.validate(text)).isEqualTo(text);
    }
}
