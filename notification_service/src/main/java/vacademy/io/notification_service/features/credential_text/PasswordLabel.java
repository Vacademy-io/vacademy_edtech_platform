package vacademy.io.notification_service.features.credential_text;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The word a mail puts before a password: "Password: ...", "password is ...", or the word alone in its
 * cell as in a table of login details, in the languages the dashboard has sample mails in, in Spanish,
 * and in the short forms "Passwd" and "Pwd". The label of a meeting's password ("Meeting password: ...",
 * "Zoom password: ...") is not one, and neither is "Passcode", which the invitation to a meeting has.
 * <p>
 * One flat pattern finds the words and what stands around them is read character by character, a value
 * only up to {@link #LONGEST_PASSWORD}, so the time goes with the length of the text, whatever it holds.
 */
final class PasswordLabel {

    /** Stands in place of a password that an incoming mail quotes. */
    static final String NOT_KEPT = "[not kept]";

    /**
     * As in the dashboard's public/locales/&lt;language&gt;/workflowSampleEmailTemplates.json; then the
     * word in Spanish, which the dashboard has screens in, and the two short forms.
     */
    private static final List<String> WORDS = List.of(
            "password", "mot de passe", "пароль", "құпиясөз", "पासवर्ड", "كلمة المرور",
            "contraseña", "passwd", "pwd");

    private static final Pattern WORD = Pattern.compile(
            String.join("|", WORDS).replace(" ", "[\\s\\u00a0\\u202f]{1,20}"),
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    /** In Hindi, as in English, the word for the meeting stands before the one for the password. */
    private static final Set<String> OF_A_MEETING_IN_HINDI =
            Set.of("मीटिंग", "क्लास", "कक्षा", "ज़ूम", "वेबिनार", "सत्र");

    /** One letter each, written on the word that follows. */
    private static final String AND_WITH_FOR_IN_ARABIC = "وبل";

    /** What people write about a password ("my password is not working"), which is not one. */
    private static final Set<String> ABOUT_A_PASSWORD = Set.of("a", "the", "not", "now", "still", "also", "wrong",
            "incorrect", "invalid", "correct", "right", "expired", "required", "missing", "empty", "blank",
            "lost", "forgotten", "changed", "reset", "set", "same", "different", "working");

    private static final String NBSP = "&nbsp;";
    private static final String NBSP_BY_NUMBER = "&#160;";
    private static final int MOST_TAGS_BETWEEN = 12;
    private static final int LONGEST_DASH = 3;
    /** Of a longer word without a space only so many characters are taken for the password. */
    private static final int LONGEST_PASSWORD = 200;
    private static final int SHORTEST_IN_A_LINK = 4;
    private static final int LONGEST_LINK = 250;
    private static final int LONGEST_WORD_FOR_A_MEETING = 12;
    private static final int LONGEST_WORD_ABOUT_A_PASSWORD = 12;

    /** What stands between two words: where it ends, its last tag (-1: none), whether it has a tab. */
    private record Gap(int end, int tag, boolean tab) {
    }

    private final String text;

    /** The first '>' at or after {@link #searchedFrom}; the length of the text when there is none. */
    private int close = -1;
    private int searchedFrom;

    /** How far {@link #insideATag} has read, and what it found there. */
    private int readTo;
    private boolean inTag;

    private PasswordLabel(String text) {
        this.text = text;
    }

    /** Whether {@code text}, a plain one or HTML, names a password. */
    static boolean in(String text) {
        if (text == null) return false;
        PasswordLabel labels = new PasswordLabel(text);
        Matcher word = WORD.matcher(text);
        while (word.find()) {
            if (labels.isALabel(word) && (labels.hasSeparator(word.end()) || labels.isAloneInItsCell(word)
                    || labels.valueInALineOfItsOwn(word) != null)) {
                return true;
            }
        }
        return false;
    }

    /** Whether a password stands after a label in {@code text}. */
    static boolean showsAValue(String text) {
        return text != null && !withoutValues(text).equals(text);
    }

    /**
     * {@code text} with {@link #NOT_KEPT} in place of each password that stands after a label, and
     * {@code text} itself when there is none. All else stays as it was written.
     */
    static String withoutValues(String text) {
        if (text == null) return null;
        PasswordLabel labels = new PasswordLabel(text);
        Matcher word = WORD.matcher(text);
        StringBuilder kept = new StringBuilder();
        int copied = 0;
        while (word.find()) {
            int[] value = word.start() < copied || !labels.isALabel(word) ? null : labels.valueAfter(word);
            if (value == null) continue;
            kept.append(text, copied, word.end()).append(labels.linkWithoutIt(word.end(), value)).append(NOT_KEPT);
            copied = labels.pastItsLink(value);
        }
        return copied == 0 ? text : kept.append(text, copied, text.length()).toString();
    }

    // ==================== The label ====================

    /** Whether the word stands for itself, in any script, and is not the one of a meeting's password. */
    private boolean isALabel(Matcher word) {
        int start = word.start();
        if (start > 0 && AND_WITH_FOR_IN_ARABIC.indexOf(text.charAt(start - 1)) >= 0) start--;
        return (start == 0 || !isPartOfAWord(text.codePointBefore(start)))
                && (word.end() == text.length() || !isPartOfAWord(text.codePointAt(word.end())))
                && !isOfAMeeting(word.start());
    }

    /** Whether the word before the label, on the same line, is one for a meeting. */
    private boolean isOfAMeeting(int label) {
        int end = label;
        while (end > 0) {
            if (isASpaceInALine(text.charAt(end - 1)) || text.charAt(end - 1) == '-') end--;
            else if (isASpaceInHtml(end - NBSP.length())) end -= NBSP.length();
            else break;
        }
        int start = end;
        while (start > 0 && end - start <= LONGEST_WORD_FOR_A_MEETING && isALetter(text.charAt(start - 1))) start--;
        String before = text.substring(start, end).toLowerCase(Locale.ROOT);
        return PasswordTags.OF_A_MEETING.contains(before) || OF_A_MEETING_IN_HINDI.contains(before);
    }

    private boolean hasSeparator(int end) {
        int at = gapAfter(end).end();
        return isASign(at) || isIs(at);
    }

    private boolean isASign(int at) {
        return at < text.length() && (text.charAt(at) == ':' || text.charAt(at) == '=');
    }

    private boolean isIs(int at) {
        return text.regionMatches(true, at, "is", 0, 2)
                && (at + 2 == text.length() || !isPartOfAWord(text.codePointAt(at + 2)));
    }

    private boolean isAloneInItsCell(Matcher word) {
        int before = word.start();
        while (before > 0 && isASpace(text.charAt(before - 1))) before--;
        int after = word.end();
        while (after < text.length() && isASpace(text.charAt(after))) after++;
        return before > 0 && text.charAt(before - 1) == '>' && after < text.length() && text.charAt(after) == '<';
    }

    // ==================== The value after it ====================

    /** Where the password after a label starts and ends; null when none stands there. */
    private int[] valueAfter(Matcher word) {
        int at = gapAfter(word.end()).end();
        boolean inASentence = isIs(at);
        if (inASentence) {
            int sign = gapAfter(at + 2).end();
            inASentence = !isASign(sign);
            at = inASentence ? at + 2 : sign + 1;
        } else if (isASign(at)) {
            at++;
        } else {
            return valueInALineOfItsOwn(word);
        }
        if (insideATag(word.start())) return valueOfAnAttribute(at);

        Gap gap = gapAfterADash(gapAfter(at));
        int[] value = passwordAt(gap.end());
        // "password is ..." goes on in many ways: only what looks like a password, or is set apart, is one.
        boolean setApart = opens(gap) || value != null && !Character.isLetterOrDigit(text.charAt(value[0]));
        return !inASentence || setApart || looksLikeAPassword(value) ? value : null;
    }

    /** In a link or another attribute the value ends where the attribute does. */
    private int[] valueOfAnAttribute(int at) {
        while (at < text.length() && isASpace(text.charAt(at))) at++;
        int end = at;
        while (end < text.length() && !isASpace(text.charAt(end)) && "\"'<>&".indexOf(text.charAt(end)) < 0) end++;
        return end == at || text.startsWith(NOT_KEPT, at) ? null : new int[]{at, end};
    }

    /**
     * A row of a table without a sign: the label starts its line or cell and one word follows alone, in
     * the next cell, after a tab, on the same line or on the next. Without a cell between them that can
     * also be a sentence ("password reset"), unless the line is quoted.
     */
    private int[] valueInALineOfItsOwn(Matcher word) {
        Gap gap = gapAfterADash(gapAfter(word.end()));
        if (gap.end() == word.end()) return null;
        int before = word.start();
        while (before > 0 && (isASpaceInALine(text.charAt(before - 1)) || text.charAt(before - 1) == '*')) before--;
        int line = before;
        while (line > 0 && (isASpaceInALine(text.charAt(line - 1)) || text.charAt(line - 1) == '>')) line--;
        boolean lineStarts = line == 0 || isALineEnd(text.charAt(line - 1));
        if (!lineStarts && text.charAt(before - 1) != '>') return null;

        int[] value = passwordAt(gap.end());
        if (value == null || !endsItsLine(value[1])) return null;
        boolean inACell = gap.tag() >= 0 || gap.tab();
        boolean quoted = lineStarts && line < before;
        return inACell || quoted || looksLikeAPassword(value) ? value : null;
    }

    private boolean endsItsLine(int at) {
        while (at < text.length() && text.charAt(at) != '\t' && isASpaceInALine(text.charAt(at))) at++;
        return at == text.length() || text.charAt(at) == '\t' || isALineEnd(text.charAt(at)) || isATag(at);
    }

    /**
     * The word that starts at {@code at}, if it can be a password: not a link, not a mark or a row of
     * asterisks, not {@link #NOT_KEPT} from an earlier mail, not what people write about a password.
     */
    private int[] passwordAt(int at) {
        int letters = at;
        while (letters < text.length() && !Character.isLetterOrDigit(text.charAt(letters))
                && !isASpace(text.charAt(letters))) letters++;
        if (text.startsWith("http://", letters) || text.startsWith("https://", letters)
                || text.startsWith(NOT_KEPT, at)) return null;
        int end = at;
        while (end < text.length() && end - at < LONGEST_PASSWORD
                && !isASpace(text.charAt(end)) && !isASpaceInHtml(end) && !isATag(end)) end++;
        if (end < text.length() && Character.isLowSurrogate(text.charAt(end))) end++;
        String word = bare(at, end);
        return word.isEmpty() || word.length() <= LONGEST_WORD_ABOUT_A_PASSWORD
                && ABOUT_A_PASSWORD.contains(word.toLowerCase(Locale.ROOT)) ? null : new int[]{at, end};
    }

    /**
     * What stands between a label and its value. Mail programs make a link of a value that reads like a
     * number to call or an address, and it then stands in the tag before it as well.
     */
    private String linkWithoutIt(int from, int[] value) {
        String between = text.substring(from, value[0]);
        String word = bare(value[0], value[1]);
        return word.length() < SHORTEST_IN_A_LINK ? between : between.replace(word, NOT_KEPT);
    }

    /** The same link as a plain mail shows it: "9800000000&lt;tel:9800000000&gt;". */
    private int pastItsLink(int[] value) {
        int end = value[1];
        String word = bare(value[0], end);
        return word.length() >= SHORTEST_IN_A_LINK && text.startsWith("<", end) && closeOf(end) < text.length()
                && closeOf(end) - end <= LONGEST_LINK && text.substring(end, closeOf(end)).contains(word)
                ? closeOf(end) + 1 : end;
    }

    private boolean looksLikeAPassword(int[] value) {
        if (value == null) return false;
        String word = bare(value[0], value[1]);
        for (int i = 0; i < word.length(); i++) {
            char c = word.charAt(i);
            if (Character.isDigit(c) || "@#$%^&*+=~|\\_!?".indexOf(c) >= 0) return true;
            if (i > 0 && Character.isUpperCase(c) && Character.isLowerCase(word.charAt(i - 1))) return true;
        }
        return false;
    }

    /** Without the quotes, brackets, bold marks and full stops around it. */
    private String bare(int start, int end) {
        while (start < end && !Character.isLetterOrDigit(text.charAt(start))) start++;
        while (end > start && !Character.isLetterOrDigit(text.charAt(end - 1))) end--;
        return text.substring(start, end);
    }

    // ==================== Between words ====================

    /**
     * Past spaces, tags, the marks of quoted lines, and the marks that close bold text in a plain mail
     * ("*Password:* ...").
     */
    private Gap gapAfter(int at) {
        int tags = 0;
        int tag = -1;
        boolean tab = false;
        boolean lineStarts = false;
        while (at < text.length()) {
            char c = text.charAt(at);
            if (isASpace(c) || Character.getType(c) == Character.FORMAT) {
                tab |= c == '\t';
                lineStarts |= isALineEnd(c);
                at++;
            } else if (isASpaceInHtml(at)) {
                at += NBSP.length();
            } else if (tags < MOST_TAGS_BETWEEN && isATag(at)) {
                tags++;
                tag = at;
                at = closeOf(at) + 1;
            } else if (c == '>' && lineStarts || c == '*' && closesBold(at)) {
                at++;
            } else {
                break;
            }
        }
        return new Gap(at, tag, tab);
    }

    /** Past the dash of "Password:- ..." and "Password - ...", when it stands alone. */
    private Gap gapAfterADash(Gap gap) {
        int end = gap.end();
        while (end < text.length() && end - gap.end() < LONGEST_DASH && "-\u2013\u2014>".indexOf(text.charAt(end)) >= 0) end++;
        return end == gap.end() || end == text.length() || !isASpace(text.charAt(end)) ? gap : gapAfter(end);
    }

    private boolean opens(Gap gap) {
        return gap.tag() >= 0 && text.charAt(gap.tag() + 1) != '/';
    }

    private boolean closesBold(int at) {
        int end = at;
        while (end < text.length() && text.charAt(end) == '*') end++;
        return end - at <= 2 && (end == text.length() || isASpace(text.charAt(end)) || isASign(end));
    }

    /** &lt;b&gt;, &lt;/td&gt;, a comment; not an address or a link in angle brackets. */
    private boolean isATag(int at) {
        if (at >= text.length() || text.charAt(at) != '<') return false;
        int name = text.startsWith("/", at + 1) ? at + 2 : at + 1;
        int end = name;
        while (end < text.length() && (Character.isLetterOrDigit(text.charAt(end)) || text.charAt(end) == ':')) end++;
        boolean named = end > name && Character.isLetter(text.charAt(name)) && end < text.length()
                && (isASpace(text.charAt(end)) || text.charAt(end) == '>' || text.startsWith("/>", end));
        return (named || text.startsWith("!", at + 1)) && closeOf(at) < text.length();
    }

    private int closeOf(int tag) {
        if (tag < searchedFrom || tag > close) {
            int found = text.indexOf('>', tag);
            close = found < 0 ? text.length() : found;
            searchedFrom = tag;
        }
        return close;
    }

    private boolean insideATag(int at) {
        for (; readTo < at; readTo++) {
            if (inTag) inTag = text.charAt(readTo) != '>';
            else inTag = isATag(readTo);
        }
        return inTag;
    }

    private boolean isASpaceInHtml(int at) {
        return text.startsWith(NBSP, at) || text.startsWith(NBSP_BY_NUMBER, at);
    }

    private static boolean isASpace(char c) {
        return Character.isWhitespace(c) || Character.isSpaceChar(c);
    }

    private static boolean isASpaceInALine(char c) {
        return isASpace(c) && !isALineEnd(c);
    }

    private static boolean isALineEnd(char c) {
        return c == '\n' || c == '\r';
    }

    private static boolean isPartOfAWord(int c) {
        return Character.isLetterOrDigit(c) || c == '_' || isAVowelSign(c);
    }

    private static boolean isALetter(int c) {
        return Character.isLetter(c) || isAVowelSign(c);
    }

    /** What a script such as Devanagari writes on a letter: part of its word, but not a letter by itself. */
    private static boolean isAVowelSign(int c) {
        int type = Character.getType(c);
        return type == Character.NON_SPACING_MARK || type == Character.COMBINING_SPACING_MARK
                || type == Character.ENCLOSING_MARK;
    }
}
