package vacademy.io.community_service.feature.session.manager;

import java.util.*;
import java.util.regex.Pattern;

/**
 * Builds the anonymous word cloud participants see on open-ended question slides.
 * Word rules (shared with the presenter's WordCloudModal and the panel's PanelWordCloud):
 * lower-case; letters of any script kept, punctuation and standalone numbers dropped;
 * words of 2-30 letters; English stop words removed; top 40. Callers pass one answer per
 * participant (their latest attempt).
 */
public final class WordCloudAggregator {

    /** Question types whose live word cloud is shown to participants (NUMERICAL would leak the answer). */
    private static final Set<String> PARTICIPANT_CLOUD_TYPES = Set.of("LONG_ANSWER", "ONE_WORD");

    private static final int MAX_WORDS = 40;
    private static final int MIN_WORD_LENGTH = 2;
    private static final int MAX_WORD_LENGTH = 30;
    /** Anything that is not a letter, combining mark, digit or space (letters of any script). */
    private static final Pattern PUNCTUATION = Pattern.compile("[^\\p{L}\\p{M}\\p{N}\\s\\p{Z}]");
    private static final Pattern WHITESPACE = Pattern.compile("[\\s\\p{Z}]+");
    /** Letters and marks only: drops standalone numbers and letter-digit mixes. */
    private static final Pattern LETTERS_ONLY = Pattern.compile("^[\\p{L}\\p{M}]+$");

    private static final Set<String> STOP_WORDS = Set.of(
            "the", "and", "or", "but", "in", "on", "at", "to", "for", "of", "with", "by", "is", "are", "was",
            "were", "be", "been", "being", "have", "has", "had", "do", "does", "did", "will", "would", "could",
            "should", "may", "might", "must", "can", "cannot", "cant", "wont", "dont", "doesnt", "didnt", "isnt",
            "arent", "wasnt", "werent", "hasnt", "havent", "hadnt", "wouldnt", "couldnt", "shouldnt", "mightnt",
            "mustnt", "i", "you", "he", "she", "it", "we", "they", "me", "him", "her", "us", "them", "my", "your",
            "his", "its", "our", "their", "mine", "yours", "hers", "ours", "theirs", "this", "that", "these",
            "those", "here", "there", "where", "when", "why", "how", "what", "which", "who", "whom", "whose",
            "a", "an", "some", "any", "all", "each", "every", "no", "none", "both", "either", "neither", "one",
            "two", "three", "first", "second", "last", "next", "previous", "very", "much", "many", "more", "most",
            "less", "least", "few", "little", "big", "small", "large", "good", "bad", "best", "worst", "better",
            "worse", "yes", "ok", "okay", "well", "just", "only", "also", "too", "so", "then", "now", "again",
            "once", "always", "never", "sometimes", "often", "usually", "maybe", "perhaps", "probably");

    private WordCloudAggregator() {
    }

    public static boolean isParticipantCloudType(String questionType) {
        return questionType != null && PARTICIPANT_CLOUD_TYPES.contains(questionType.toUpperCase(Locale.ROOT));
    }

    /**
     * @return payload {slide_id, total_responses, words: [{text, value}]} sorted by count, top 40.
     */
    public static Map<String, Object> build(String slideId, List<String> textAnswers) {
        Map<String, Integer> counts = new HashMap<>();
        int totalResponses = 0;
        for (String answer : textAnswers) {
            if (answer == null || answer.isBlank()) {
                continue;
            }
            totalResponses++;
            String cleaned = PUNCTUATION.matcher(answer.toLowerCase(Locale.ROOT)).replaceAll("");
            for (String word : WHITESPACE.split(cleaned.trim())) {
                int length = word.codePointCount(0, word.length());
                if (length >= MIN_WORD_LENGTH && length <= MAX_WORD_LENGTH && !STOP_WORDS.contains(word)
                        && LETTERS_ONLY.matcher(word).matches()) {
                    counts.merge(word, 1, Integer::sum);
                }
            }
        }

        List<Map<String, Object>> words = counts.entrySet().stream()
                .sorted(Map.Entry.<String, Integer>comparingByValue().reversed()
                        .thenComparing(Map.Entry.comparingByKey()))
                .limit(MAX_WORDS)
                .map(e -> {
                    Map<String, Object> w = new LinkedHashMap<>();
                    String text = e.getKey();
                    int first = text.codePointAt(0);
                    w.put("text", new String(Character.toChars(Character.toUpperCase(first)))
                            + text.substring(Character.charCount(first)));
                    w.put("value", e.getValue());
                    return w;
                })
                .toList();

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("slide_id", slideId);
        payload.put("total_responses", totalResponses);
        payload.put("words", words);
        return payload;
    }
}
