package vacademy.io.admin_core_service.features.applications.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import vacademy.io.admin_core_service.features.applications.dto.MeritRowDTO;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/** Ranks applicants by the average of their exam and interview marks. Equal marks share a rank; no mark, no rank. */
final class MeritOrder {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private MeritOrder() {
    }

    static List<MeritRowDTO> rank(List<MeritRowDTO> rows, Map<String, List<MeritRowDTO.Mark>> marksByRun) {
        List<MeritRowDTO> scored = new ArrayList<>(rows.stream().map(r -> {
            List<MeritRowDTO.Mark> marks = marksByRun.getOrDefault(r.onboardingInstanceId(), List.of());
            Double score = marks.isEmpty() ? null
                    : Math.round(marks.stream().mapToDouble(MeritRowDTO.Mark::percent).average().orElse(0) * 10) / 10.0;
            return with(r, null, score, marks);
        }).sorted(Comparator.comparing(MeritRowDTO::score, Comparator.nullsLast(Comparator.reverseOrder()))
                .thenComparing(MeritRowDTO::number)).toList());
        for (int i = 0; i < scored.size(); i++) {
            MeritRowDTO row = scored.get(i);
            if (row.score() == null) break;
            boolean tied = i > 0 && row.score().equals(scored.get(i - 1).score());
            scored.set(i, with(row, tied ? scored.get(i - 1).rank() : Integer.valueOf(i + 1), row.score(), row.marks()));
        }
        return scored;
    }

    /** Out of 100, or null when there is no mark yet. */
    static Double percent(String stepType, String config, String data) {
        JsonNode recorded = json(data);
        if ("EXAM".equals(stepType)) {
            return recorded.path("percent").isNumber() ? recorded.path("percent").doubleValue() : null;
        }
        double max = json(config).path("max_score").asDouble(0);
        return max > 0 && recorded.path("score").isNumber()
                ? Math.round(recorded.path("score").doubleValue() * 1000 / max) / 10.0 : null;
    }

    private static JsonNode json(String raw) {
        try {
            return raw == null ? MAPPER.createObjectNode() : MAPPER.readTree(raw);
        } catch (Exception e) {
            return MAPPER.createObjectNode();
        }
    }

    private static MeritRowDTO with(MeritRowDTO r, Integer rank, Double score, List<MeritRowDTO.Mark> marks) {
        return new MeritRowDTO(rank, score, r.applicationId(), r.number(), r.onboardingInstanceId(), r.userId(), r.name(),
                r.preference(), r.decision(), r.offerExpiresOn(), r.expired(), r.currentStepName(), r.ready(), marks);
    }
}
