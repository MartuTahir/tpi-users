package ar.edu.utn.frc.tup.p4.usersservice.users.notes;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import java.util.regex.Pattern;

/** Bounded plain text, counted using Java 21 extended Unicode graphemes. */
public final class NoteText {
    /** Product limit, shared with the API documentation. */
    public static final int MAX_GRAPHEMES = 80;
    /** Defensive byte-processing bound for pathological combining sequences. */
    public static final int MAX_CODE_UNITS = 4096;
    /** Unicode extended grapheme cluster. */
    private static final Pattern GRAPHEME = Pattern.compile("\\X");
    /** HTML openers exclude whitespace after '<', preserving literal comparisons. */
    private static final Pattern MARKUP = Pattern.compile("<[/!?a-zA-Z][^>]*>");
    /** Stable field name for typed validation problems. */
    private static final String FIELD = "text";
    /** Utility class. */
    private NoteText() { }

    /** Validates and trims a publication.
     * @param raw untrusted text
     * @return validated plain text
     */
    public static String validate(String raw) {
        if (raw == null || raw.codePoints().noneMatch(NoteText::visible)) {
            throw ApiException.required("A note must contain visible text.", FIELD);
        }
        String text = raw.strip();
        if (text.length() > MAX_CODE_UNITS || GRAPHEME.matcher(text).results().limit(MAX_GRAPHEMES + 1L).count()
                > MAX_GRAPHEMES) {
            throw ApiException.tooLong("A note can contain at most 80 graphemes.", FIELD, MAX_GRAPHEMES, "graphemes");
        }
        if (MARKUP.matcher(text).find()) {
            throw ApiException.containsHtml("Notes accept plain text only.", FIELD);
        }
        if (text.codePoints().anyMatch(cp -> Character.isISOControl(cp)
                || cp <= Character.MAX_VALUE && Character.isSurrogate((char) cp))) {
            throw ApiException.invalidFormat("Notes cannot contain control characters or invalid Unicode.", FIELD);
        }
        return text;
    }

    private static boolean visible(int codePoint) {
        int type = Character.getType(codePoint);
        return !Character.isWhitespace(codePoint) && !Character.isSpaceChar(codePoint)
                && type != Character.FORMAT && type != Character.CONTROL
                && type != Character.NON_SPACING_MARK && type != Character.COMBINING_SPACING_MARK
                && type != Character.ENCLOSING_MARK;
    }
}
