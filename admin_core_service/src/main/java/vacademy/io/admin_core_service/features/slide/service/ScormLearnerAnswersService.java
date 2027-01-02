package vacademy.io.admin_core_service.features.slide.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vacademy.io.admin_core_service.features.slide.dto.ScormLearnerAnswersDTO;
import vacademy.io.admin_core_service.features.slide.entity.ScormLearnerProgress;
import vacademy.io.admin_core_service.features.slide.repository.ScormLearnerProgressRepository;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Staff view of a learner's SCORM answers. The learner player already stores every
 * cmi.* value the package sets in scorm_learner_progress.cmi_json, including the
 * per-question cmi.interactions.N.* values; this reads them back. Read-only.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class ScormLearnerAnswersService {

    private static final Pattern INTERACTION_KEY = Pattern.compile("^cmi\\.interactions\\.(\\d+)\\.(.+)$");
    private static final Pattern CORRECT_PATTERN_KEY = Pattern.compile("^correct_responses\\.(\\d+)\\.pattern$");

    private final ScormLearnerProgressRepository scormLearnerProgressRepository;
    private final ObjectMapper objectMapper;

    @Transactional(readOnly = true)
    public List<ScormLearnerAnswersDTO> getLearnerAnswers(String userId, String slideId) {
        List<ScormLearnerProgress> attempts = scormLearnerProgressRepository
                .findByUserIdAndSlideIdOrderByAttemptNumberDesc(userId, slideId);
        List<ScormLearnerAnswersDTO> result = new ArrayList<>(attempts.size());
        for (ScormLearnerProgress p : attempts) {
            result.add(ScormLearnerAnswersDTO.builder()
                    .attemptNumber(p.getAttemptNumber())
                    .completionStatus(p.getCompletionStatus())
                    .successStatus(p.getSuccessStatus())
                    .scoreRaw(p.getScoreRaw())
                    .scoreMin(p.getScoreMin())
                    .scoreMax(p.getScoreMax())
                    .scoreScaled(p.getScoreScaled())
                    .totalTime(p.getTotalTime())
                    .updatedAt(p.getUpdatedAt() != null ? p.getUpdatedAt().getTime() : null)
                    .interactions(parseInteractions(readCmi(p)))
                    .build());
        }
        return result;
    }

    private Map<String, Object> readCmi(ScormLearnerProgress progress) {
        String json = progress.getCmiJson();
        if (json == null || json.isBlank()) {
            return Collections.emptyMap();
        }
        try {
            Map<String, Object> map = objectMapper.readValue(json, new TypeReference<Map<String, Object>>() {
            });
            return map != null ? map : Collections.emptyMap();
        } catch (Exception e) {
            log.warn("[SCORM] Unreadable cmi_json on progress {}: {}", progress.getId(), e.getMessage());
            return Collections.emptyMap();
        }
    }

    /**
     * Turns the flat cmi.interactions.N.* keys (SCORM 1.2 and 2004 spellings) into one row per
     * question. A package that journals interactions writes a new index each time a question is
     * answered again; rows with the same id are merged, keeping the latest answer (highest index)
     * in the position of the first one, with {@code tries} = number of records.
     */
    static List<ScormLearnerAnswersDTO.Interaction> parseInteractions(Map<String, Object> cmi) {
        if (cmi == null || cmi.isEmpty()) {
            return Collections.emptyList();
        }
        Map<Integer, Map<String, String>> byIndex = new TreeMap<>();
        for (Map.Entry<String, Object> e : cmi.entrySet()) {
            if (e.getKey() == null || e.getValue() == null) {
                continue;
            }
            Matcher m = INTERACTION_KEY.matcher(e.getKey());
            if (!m.matches()) {
                continue;
            }
            int index;
            try {
                index = Integer.parseInt(m.group(1));
            } catch (NumberFormatException ex) {
                continue;
            }
            byIndex.computeIfAbsent(index, k -> new LinkedHashMap<>())
                    .put(m.group(2), String.valueOf(e.getValue()));
        }

        // key -> [first index, latest row, tries]
        Map<String, Integer> firstIndex = new LinkedHashMap<>();
        Map<String, ScormLearnerAnswersDTO.Interaction> latest = new LinkedHashMap<>();
        Map<String, Integer> tries = new LinkedHashMap<>();
        for (Map.Entry<Integer, Map<String, String>> e : byIndex.entrySet()) {
            ScormLearnerAnswersDTO.Interaction row = toInteraction(e.getKey(), e.getValue());
            if (row == null) {
                continue;
            }
            String key = row.getId() != null ? "id:" + row.getId() : "index:" + e.getKey();
            firstIndex.putIfAbsent(key, e.getKey());
            ScormLearnerAnswersDTO.Interaction previous = latest.get(key);
            if (previous != null) {
                carryOver(previous, row);
            }
            latest.put(key, row);
            tries.merge(key, 1, Integer::sum);
        }

        List<String> keys = new ArrayList<>(latest.keySet());
        keys.sort(Comparator.comparing(firstIndex::get));
        List<ScormLearnerAnswersDTO.Interaction> out = new ArrayList<>(keys.size());
        for (String key : keys) {
            ScormLearnerAnswersDTO.Interaction row = latest.get(key);
            row.setTries(tries.get(key));
            out.add(row);
        }
        return out;
    }

    private static ScormLearnerAnswersDTO.Interaction toInteraction(int index, Map<String, String> f) {
        String id = blankToNull(f.get("id"));
        String response = blankToNull(firstNonBlank(f.get("learner_response"), f.get("student_response")));
        String result = normaliseResult(f.get("result"));
        Map<Integer, String> patterns = new TreeMap<>();
        for (Map.Entry<String, String> e : f.entrySet()) {
            Matcher m = CORRECT_PATTERN_KEY.matcher(e.getKey());
            if (m.matches() && blankToNull(e.getValue()) != null) {
                try {
                    patterns.put(Integer.parseInt(m.group(1)), readable(e.getValue()));
                } catch (NumberFormatException ignored) {
                    // not a pattern key
                }
            }
        }
        if (id == null && response == null && result == null && patterns.isEmpty()) {
            return null;
        }
        return ScormLearnerAnswersDTO.Interaction.builder()
                .index(index)
                .id(id)
                .type(blankToNull(f.get("type")))
                .description(blankToNull(f.get("description")))
                .learnerResponse(response != null ? readable(response) : null)
                .correctResponses(new ArrayList<>(patterns.values()))
                .result(result)
                .weighting(blankToNull(f.get("weighting")))
                .latency(blankToNull(f.get("latency")))
                .timestamp(blankToNull(firstNonBlank(f.get("timestamp"), f.get("time"))))
                .build();
    }

    /** A later record of the same question may set only the new answer; keep what the earlier one described. */
    private static void carryOver(ScormLearnerAnswersDTO.Interaction from, ScormLearnerAnswersDTO.Interaction to) {
        if (to.getType() == null) {
            to.setType(from.getType());
        }
        if (to.getDescription() == null) {
            to.setDescription(from.getDescription());
        }
        if (to.getCorrectResponses() == null || to.getCorrectResponses().isEmpty()) {
            to.setCorrectResponses(from.getCorrectResponses());
        }
        if (to.getWeighting() == null) {
            to.setWeighting(from.getWeighting());
        }
    }

    /** SCORM 1.2 says "wrong", 2004 says "incorrect"; numeric results are kept as sent. */
    static String normaliseResult(String raw) {
        String v = blankToNull(raw);
        if (v == null) {
            return null;
        }
        String lower = v.trim().toLowerCase(Locale.ROOT);
        return "wrong".equals(lower) ? "incorrect" : lower;
    }

    private static final Pattern DELIMITER_PREFIX = Pattern.compile("\\{(?:lang|case_matters|order_matters)=[^}]*}");

    /**
     * SCORM 2004 response delimiters: [,] between items, [.] inside a matching pair, [:] in a range.
     * The {lang=..}, {case_matters=..} and {order_matters=..} prefixes are dropped.
     */
    static String readable(String raw) {
        String cleaned = DELIMITER_PREFIX.matcher(raw).replaceAll("");
        return cleaned.replace("[,]", ", ").replace("[.]", " - ").replace("[:]", " to ").trim();
    }

    private static String firstNonBlank(String a, String b) {
        return blankToNull(a) != null ? a : b;
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }
}
