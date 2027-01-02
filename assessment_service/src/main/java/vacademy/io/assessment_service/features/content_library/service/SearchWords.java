package vacademy.io.assessment_service.features.content_library.service;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Words of the Content Library search. Library text and what a teacher types go through the same
 * steps, so "Newton's Laws" and "newton law" are the same two words.
 */
public final class SearchWords {

    private static final Pattern GAP = Pattern.compile("[^\\p{L}\\p{M}\\p{N}]+");
    /** Apostrophes, and the invisible joiners Indian-script text carries. */
    private static final Pattern DROP = Pattern.compile("['’‘`\\u200B-\\u200D\\uFEFF]");
    private static final Pattern TAG = Pattern.compile("<[^>]{0,2000}>|&[a-zA-Z#0-9]{1,8};");
    private static final int LONGEST = 40;

    private static final Set<String> SMALL = Set.of("of", "and", "the", "for", "in", "an", "to", "on", "with", "is", "are",
            "was", "by", "from", "at", "or", "it", "its", "be", "as", "about", "का", "के", "की", "में", "और", "से", "है");

    private static final Map<String, String> SAME = Map.of("math", "mathematic", "maths", "mathematic", "bio", "biology",
            "chem", "chemistry", "sst", "social", "sim", "simulation", "colour", "color", "cbse", "ncert");

    /** Words every item of a kind answers to. */
    public static final Map<String, String> KIND_WORDS = Map.of("VIDEO", "video", "PDF", "pdf worksheet notes",
            "INTERACTIVE", "interactive simulation activity game", "QUESTION", "question mcq quiz test");

    private SearchWords() {
    }

    public static List<String> of(String text) {
        if (text == null || text.isBlank()) return List.of();
        String plain = DROP.matcher(Normalizer.normalize(text, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT)).replaceAll("");
        List<String> out = new ArrayList<>();
        for (String raw : GAP.split(plain)) {
            if (raw.isEmpty() || raw.length() > LONGEST || SMALL.contains(raw)) continue;
            if (raw.length() == 1 && !Character.isDigit(raw.charAt(0))) continue;
            String word = SAME.getOrDefault(raw, singular(raw));
            out.add(SAME.getOrDefault(word, word));
        }
        return out;
    }

    /** Text of a question, without its HTML. */
    public static List<String> ofHtml(String html) {
        return html == null ? List.of() : of(TAG.matcher(html).replaceAll(" "));
    }

    private static String singular(String w) {
        int n = w.length();
        if (n <= 3 || w.charAt(n - 1) != 's') return w;
        if (w.endsWith("ies") && n > 4) return w.substring(0, n - 3) + "y";
        if (w.endsWith("sses") || w.endsWith("xes") || w.endsWith("ches") || w.endsWith("shes")) return w.substring(0, n - 2);
        if (w.endsWith("ss") || w.endsWith("us") || w.endsWith("is")) return w;
        return w.substring(0, n - 1);
    }

    // ------------------------------------------------------------ the index

    /** "Class 10" as one word, so it never matches exercise 10 or part 10. */
    public static String classWord(String number) {
        return "class" + number + "x";
    }

    /** Builds the weighted words of one row in Postgres' tsvector notation. Words are letters and digits only. */
    public static final class Vector {
        private static final int MAX_PER_WORD = 8;
        private final Map<String, StringBuilder> at = new LinkedHashMap<>();
        private final Map<String, Integer> used = new LinkedHashMap<>();
        private int position;

        public Vector add(List<String> words, char weight, int max) {
            int n = 0;
            for (String word : words) {
                if (n++ >= max) break;
                position++;
                if (used.merge(word, 1, Integer::sum) > MAX_PER_WORD) continue;
                StringBuilder places = at.computeIfAbsent(word, k -> new StringBuilder());
                if (!places.isEmpty()) places.append(',');
                places.append(position).append(weight == 'D' ? "" : weight);
            }
            position += 20;
            return this;
        }

        @Override
        public String toString() {
            StringBuilder out = new StringBuilder();
            at.forEach((word, places) -> out.append('\'').append(word).append("':").append(places).append(' '));
            return out.toString().trim();
        }
    }

    // ------------------------------------------------------------ the question asked

    /** A tag understood from the typed words. phrase is the part of the text it came from. */
    public record Found(String group, String value, String phrase) {
    }

    /** words: what is left to look for, class and type taken out. */
    public record Query(List<String> words, List<Found> found) {
        public String value(String group) {
            return found.stream().filter(f -> f.group().equals(group)).map(Found::value).findFirst().orElse(null);
        }
    }

    private static final String CLASS_NAME = "(?:class|grade|std|standard|cls)";
    private static final List<Pattern> CLASS = List.of(
            Pattern.compile("\\b" + CLASS_NAME + "\\.?\\s*-?\\s*(\\d{1,2}|[ivx]{1,4})(?:st|nd|rd|th)?\\b", Pattern.CASE_INSENSITIVE),
            Pattern.compile("\\b(\\d{1,2}|[ivx]{1,4})(?:st|nd|rd|th)?\\s*-?\\s*" + CLASS_NAME + "\\b", Pattern.CASE_INSENSITIVE),
            // "10th" alone is a class; "3rd law" is not.
            Pattern.compile("\\b([4-9]|1[0-2])th\\b", Pattern.CASE_INSENSITIVE));
    private static final List<String> ROMAN = List.of("i", "ii", "iii", "iv", "v", "vi", "vii", "viii", "ix", "x", "xi", "xii");
    private static final Map<String, Pattern> KIND = Map.of(
            "VIDEO", Pattern.compile("\\bvideos?\\b", Pattern.CASE_INSENSITIVE),
            "PDF", Pattern.compile("\\bpdfs?\\b", Pattern.CASE_INSENSITIVE),
            "INTERACTIVE", Pattern.compile("\\binteractives?\\b", Pattern.CASE_INSENSITIVE),
            "QUESTION", Pattern.compile("\\b(?:questions|mcqs?)\\b", Pattern.CASE_INSENSITIVE));

    public static Query parse(String text) {
        String rest = text == null ? "" : text.trim();
        List<Found> found = new ArrayList<>();
        for (Pattern pattern : CLASS) {
            Matcher m = pattern.matcher(rest);
            if (!m.find()) continue;
            String number = number(m.group(1));
            if (number == null) continue;
            found.add(new Found("CLASS", number, m.group()));
            rest = rest.substring(0, m.start()) + " " + rest.substring(m.end());
            break;
        }
        for (Map.Entry<String, Pattern> kind : KIND.entrySet()) {
            Matcher m = kind.getValue().matcher(rest);
            if (!m.find()) continue;
            String without = rest.substring(0, m.start()) + " " + rest.substring(m.end());
            // "videos" alone is looked up like any other word.
            if (of(without).isEmpty() && found.isEmpty()) continue;
            found.add(new Found("KIND", kind.getKey(), m.group()));
            rest = without;
            break;
        }
        return new Query(of(rest).stream().distinct().limit(10).toList(), found);
    }

    private static String number(String value) {
        int n = value.chars().allMatch(Character::isDigit) ? Integer.parseInt(value)
                : ROMAN.indexOf(value.toLowerCase(Locale.ROOT)) + 1;
        return n >= 1 && n <= 12 ? String.valueOf(n) : null;
    }

    // ------------------------------------------------------------ spelling

    private static final int KNOWN = 5;
    private static final int COMMON = 60;

    /**
     * What to look for in place of one typed word. replaced: nobody uses the typed spelling, so only
     * the likely one is searched. Otherwise the typed word stays and alsoTry, if any, is added to it.
     */
    public record Spelling(String word, String alsoTry, boolean prefix, boolean replaced) {
    }

    public static Spelling check(String word, boolean last, Map<String, Integer> uses) {
        int own = uses.getOrDefault(word, 0);
        boolean letters = word.chars().noneMatch(Character::isDigit);
        if (!letters || own >= COMMON) return new Spelling(word, null, false, false);
        // Still typing: "photosyn" is the start of a word, not a mistake.
        if (last && own < KNOWN && word.length() >= 3
                && uses.entrySet().stream().anyMatch(e -> e.getValue() >= KNOWN && e.getKey().startsWith(word))) {
            return new Spelling(word, null, true, false);
        }
        if (word.length() < 4) return new Spelling(word, null, false, false);
        int reach = own >= KNOWN || word.length() < 7 ? 1 : 2;
        String best = uses.entrySet().stream()
                .filter(e -> e.getValue() >= Math.max(20, own * 10) && Math.abs(e.getKey().length() - word.length()) <= reach)
                .filter(e -> own < KNOWN || e.getKey().charAt(0) == word.charAt(0))
                .map(e -> Map.entry(e, distance(word, e.getKey(), reach)))
                .filter(e -> e.getValue() <= reach && e.getValue() > 0)
                .min(Comparator.<Map.Entry<Map.Entry<String, Integer>, Integer>>comparingInt(Map.Entry::getValue)
                        .thenComparing(e -> -e.getKey().getValue()).thenComparing(e -> e.getKey().getKey()))
                .map(e -> e.getKey().getKey()).orElse(null);
        if (best == null) return new Spelling(word, null, false, false);
        return own < KNOWN ? new Spelling(best, null, false, true) : new Spelling(word, best, false, false);
    }

    /** Letters added, dropped, changed or swapped. Stops counting above max. */
    static int distance(String a, String b, int max) {
        int[] before = null;
        int[] previous = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) previous[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            int[] row = new int[b.length() + 1];
            row[0] = i;
            int least = i;
            for (int j = 1; j <= b.length(); j++) {
                int change = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                row[j] = Math.min(Math.min(row[j - 1], previous[j]) + 1, previous[j - 1] + change);
                if (i > 1 && j > 1 && a.charAt(i - 1) == b.charAt(j - 2) && a.charAt(i - 2) == b.charAt(j - 1)) {
                    row[j] = Math.min(row[j], before[j - 2] + 1);
                }
                least = Math.min(least, row[j]);
            }
            if (least > max) return max + 1;
            before = previous;
            previous = row;
        }
        return previous[b.length()];
    }

    /** The search in Postgres' tsquery notation. any: one matching word is enough. */
    public static String tsQuery(List<Spelling> words, List<String> exact, boolean any) {
        List<String> parts = new ArrayList<>();
        for (Spelling s : words) {
            String one = quote(s.word()) + (s.prefix() ? ":*" : "");
            parts.add(s.alsoTry() == null ? one : "(" + one + " | " + quote(s.alsoTry()) + ")");
        }
        String text = String.join(any ? " | " : " & ", parts);
        List<String> all = new ArrayList<>();
        if (!text.isEmpty()) all.add("(" + text + ")");
        exact.forEach(word -> all.add(quote(word)));
        return String.join(" & ", all);
    }

    private static String quote(String word) {
        return "'" + word + "'";
    }

    // ------------------------------------------------------------ language of a question

    /** Language by script, for questions, which carry none. Null when it cannot be told. */
    public static String languageOf(String text, String path) {
        int[] latin = {0};
        Map<String, Integer> seen = new LinkedHashMap<>();
        String plain = TAG.matcher(text == null ? "" : text).replaceAll(" ");
        plain.codePoints().limit(600).filter(Character::isLetter).forEach(c -> {
            Character.UnicodeScript script = Character.UnicodeScript.of(c);
            if (script == Character.UnicodeScript.LATIN) latin[0]++;
            else seen.merge(script.name(), 1, Integer::sum);
        });
        var top = seen.entrySet().stream().max(Map.Entry.comparingByValue());
        // A formula or an English term does not make a Hindi question English.
        if (top.isEmpty() || top.get().getValue() * 3 < latin[0]) return latin[0] >= 4 ? "English" : null;
        String lower = path == null ? "" : path.toLowerCase(Locale.ROOT);
        return switch (top.get().getKey()) {
            case "DEVANAGARI" -> lower.contains("marathi") ? "Marathi" : lower.contains("sanskrit") ? "Sanskrit"
                    : lower.contains("konkani") ? "Konkani" : lower.contains("bodo") ? "Bodo" : "Hindi";
            case "BENGALI" -> lower.contains("assam") ? "Assamese" : "Bengali";
            case "TAMIL" -> "Tamil";
            case "TELUGU" -> "Telugu";
            case "KANNADA" -> "Kannada";
            case "MALAYALAM" -> "Malayalam";
            case "GUJARATI" -> "Gujarati";
            case "GURMUKHI" -> "Punjabi";
            case "ORIYA" -> "Odia";
            case "ARABIC" -> "Urdu";
            default -> null;
        };
    }
}
