package vacademy.io.admin_core_service.features.engagement.service;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Q7: the language and script a person writes in, read from their own message, so the engine answers
 * "details bhejo" in Hinglish and a Tamil message in Tamil, not in the engine's language. A guess from
 * the letters and a few common words, no model: it runs on every reply and every decision.
 *
 * <p>Codes: {@code en}, {@code hi} (Devanagari), {@code hinglish} (Hindi in Latin letters), and the
 * other Indian scripts by their ISO code. Null when the text is too short or mixed to tell ("ok",
 * "hi", a number): the last language seen, or the engine's, then applies.
 */
public final class LeadLanguage {

    private LeadLanguage() {}

    /** Hindi words that are common in a short Latin-script message and are not English words. */
    private static final Set<String> HINGLISH_WORDS = Set.of(
            "hai", "hain", "haan", "han", "nahi", "nahin", "nai", "kya", "kyu", "kyun", "kaise", "kaisa", "kitna",
            "kitne", "kitni", "kab", "kaha", "kahan", "bhejo", "bhej", "bhejiye", "bhejdo", "batao", "bataiye",
            "bataye", "chahiye", "chahie", "karo", "kariye", "karna", "karni", "karte", "karta", "karti", "aap",
            "aapka", "aapke", "aapki", "mera", "meri", "mere", "mujhe", "hum", "hamara", "hamare", "abhi",
            "baad", "mein", "nhi", "acha", "accha", "achha", "theek", "thik", "bhai", "ji", "kal",
            "parso", "paisa", "paise", "wala", "wali", "wale", "lekin", "aur", "bhi", "toh", "tha", "thi",
            "rha", "raha", "rahi", "sakta", "sakte", "sakti", "dijiye", "dena", "lena", "milega", "milegi", "hoga",
            "hogi", "kuch", "sab", "bas", "jaldi", "samajh", "pata", "zaroor", "jarur", "jaroor", "shukriya",
            "dhanyavad", "namaste", "namaskar", "main", "hoon", "hun", "hu", "ka", "ki", "ke", "se", "ko", "ho",
            "na", "ye", "yeh", "wo", "woh", "mujhko", "apna", "apni", "apne", "agar", "kaun", "kon", "ab");

    /** English words that are common in a short message and are not Hindi. */
    private static final Set<String> ENGLISH_WORDS = Set.of(
            "the", "is", "are", "was", "please", "send", "details", "what", "when", "where", "how", "why", "which",
            "price", "cost", "course", "interested", "not", "call", "me", "my", "you", "your", "we", "our",
            "can", "will", "would", "could", "should", "thanks", "thank", "yes", "no", "want", "need", "about",
            "for", "and", "with", "this", "that", "have", "has", "do", "does", "fee", "share", "more", "info",
            "information", "brochure", "time", "today", "tomorrow", "later", "busy", "already", "know");

    private static final Pattern WORD = Pattern.compile("[\\p{L}']+");

    /** The language code of this text, or null when it can't be told. */
    public static String detect(String text) {
        if (text == null) return null;
        String t = stripQuoted(text);
        int latin = 0, devanagari = 0, other = 0;
        String otherScript = null;
        for (int i = 0; i < t.length(); ) {
            int cp = t.codePointAt(i);
            i += Character.charCount(cp);
            if (!Character.isLetter(cp)) continue;
            Character.UnicodeScript script = Character.UnicodeScript.of(cp);
            switch (script) {
                case LATIN -> latin++;
                case DEVANAGARI -> devanagari++;
                default -> {
                    String code = code(script);
                    // A script that names no single language we answer in (Arabic: Urdu or Arabic) is no signal.
                    if (code != null) {
                        other++;
                        if (otherScript == null) otherScript = code;
                    }
                }
            }
        }
        int letters = latin + devanagari + other;
        if (letters < 2) return null;
        // A script of its own wins when it carries most of the letters: "Course ki fees?" is not this case,
        // a Devanagari message with an English course name is.
        if (devanagari * 2 >= letters) return "hi";
        if (other * 2 >= letters) return otherScript;
        if (latin * 2 < letters) return null;
        int hindi = 0, english = 0, words = 0;
        var m = WORD.matcher(t.toLowerCase(Locale.ROOT));
        while (m.find()) {
            String w = m.group();
            words++;
            if (HINGLISH_WORDS.contains(w)) hindi++;
            else if (ENGLISH_WORDS.contains(w)) english++;
        }
        // A short reply ("yes", "ok thanks", a button's "Interested") says nothing about language, so it must
        // not switch a Hinglish lead to English: English needs two known words in a reply of three or more.
        if (hindi > 0 && hindi >= english && (hindi >= 2 || words >= 2)) return "hinglish";
        if (english >= 2 && words >= 3 && hindi == 0) return "en";
        // Latin letters only, no clear signal: a name, a place, "ok".
        return null;
    }

    /** What the prompt calls a language code; English for an unknown one. */
    public static String name(String code) {
        return switch (code == null ? "en" : code) {
            case "hi" -> "Hindi (Devanagari script)";
            case "hinglish" -> "Hinglish (Hindi in Latin script, casual)";
            case "mr" -> "Marathi (Devanagari script)";
            case "bn" -> "Bengali (Bengali script)";
            case "gu" -> "Gujarati (Gujarati script)";
            case "pa" -> "Punjabi (Gurmukhi script)";
            case "or" -> "Odia (Odia script)";
            case "ta" -> "Tamil (Tamil script)";
            case "te" -> "Telugu (Telugu script)";
            case "kn" -> "Kannada (Kannada script)";
            case "ml" -> "Malayalam (Malayalam script)";
            case "ur" -> "Urdu (Arabic script)";
            default -> "English";
        };
    }

    /**
     * The template language that fits a person's language: Meta templates exist in en and hi (Hinglish
     * ones are written in Latin letters). Null when no template language fits (Tamil, Bengali...).
     */
    public static String templateLanguage(String code) {
        if (code == null) return null;
        return switch (code) {
            case "en" -> "en";
            case "hi", "mr" -> "hi";
            case "hinglish" -> "hinglish";
            default -> null;
        };
    }

    private static String code(Character.UnicodeScript script) {
        return switch (script) {
            case BENGALI -> "bn";
            case GUJARATI -> "gu";
            case GURMUKHI -> "pa";
            case ORIYA -> "or";
            case TAMIL -> "ta";
            case TELUGU -> "te";
            case KANNADA -> "kn";
            case MALAYALAM -> "ml";
            default -> null;
        };
    }

    /** Drop quoted lines of an email answer ("> ...", "On ... wrote:") so our own words are not read as theirs. */
    static String stripQuoted(String text) {
        StringBuilder sb = new StringBuilder();
        for (String line : text.split("\\r?\\n")) {
            String l = line.trim();
            if (l.startsWith(">")) continue;
            if (l.matches("(?i)^on .{3,200} wrote:$")) break;
            if (l.matches("(?i)^-{2,}\\s*original message\\s*-{2,}$")) break;
            sb.append(line).append('\n');
        }
        return sb.toString();
    }
}
