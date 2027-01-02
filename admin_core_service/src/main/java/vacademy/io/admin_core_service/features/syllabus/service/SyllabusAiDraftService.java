package vacademy.io.admin_core_service.features.syllabus.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import vacademy.io.admin_core_service.features.ai_models.service.LlmGatewayRouter;
import vacademy.io.admin_core_service.features.credits.client.CreditClient;
import vacademy.io.admin_core_service.features.credits.client.MeteringFields;
import vacademy.io.admin_core_service.features.syllabus.service.SyllabusDtos.ImportRow;
import vacademy.io.admin_core_service.features.telephony.core.AiAgentKnowledgeExtractor;
import vacademy.io.common.exceptions.VacademyException;

import java.time.Duration;
import java.util.*;

/**
 * AI draft of a syllabus from a PDF (or DOCX/TXT): the document's text goes to the "outline" model
 * chain, which returns units (up to three levels) with portions and lengths. Nothing is saved here:
 * the draft comes back as sheet-import rows, so the admin previews it with the same dry run as a
 * sheet and edits it before importing. Charged as an outline request on the institute's AI credits.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SyllabusAiDraftService {

    static final int MAX_TEXT = 60_000;
    static final int MAX_UNITS = 400;
    private static final Duration TIMEOUT = Duration.ofSeconds(150);
    private static final List<String> DEFAULT_LABELS = List.of("Unit", "Topic", "Lesson");

    private final AiAgentKnowledgeExtractor extractor;
    private final LlmGatewayRouter gatewayRouter;
    private final CreditClient creditClient;
    private final ObjectMapper objectMapper;

    public record Draft(List<String> labels, String pacing, List<ImportRow> rows, int units, int portions,
                        boolean trimmed) {}

    public Draft draft(MultipartFile file, String levelName, String pacing, String instituteId, String userId) {
        String pace = "CLASSES".equals(pacing) ? "CLASSES" : "WEEKS";
        String text = extractor.extract(file).getText();
        if (text == null || text.isBlank()) {
            throw new VacademyException("No text could be read from this file. A scanned PDF has no text layer; "
                    + "use a PDF with selectable text, or a Word file.");
        }
        boolean trimmed = text.length() > MAX_TEXT;
        if (trimmed) text = text.substring(0, MAX_TEXT);

        MeteringFields metering = MeteringFields.user("syllabus_draft", MeteringFields.SURFACE_ADMIN_APP).build();
        Optional<Double> balance = creditClient.readBalance(instituteId);
        if (balance.isPresent() && balance.get() <= 0
                && !creditClient.planCovers(instituteId, "outline", null, text.length() / 3 + 8_000, userId, metering)) {
            throw new VacademyException("Your institute has no AI credits left. Top up to draft a syllabus with AI.");
        }

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("messages", List.of(
                Map.of("role", "system", "content", SYSTEM),
                Map.of("role", "user", "content", prompt(pace) + "\n\nDOCUMENT:\n" + text)));
        payload.put("response_format", Map.of("type", "json_object"));
        payload.put("temperature", 0.2);
        LlmGatewayRouter.LlmResult result;
        try {
            result = gatewayRouter.chat("outline", payload, TIMEOUT, null);
        } catch (Exception e) {
            log.warn("[syllabus] AI draft failed for {}: {}", instituteId, e.getMessage());
            throw new VacademyException("The AI could not draft a syllabus right now. Please try again.");
        }
        if (result.promptTokens() + result.completionTokens() > 0) {
            creditClient.deductAttributedTokenUsageAsync(instituteId, "outline", result.modelId(), result.promptTokens(),
                    result.completionTokens(), null, userId, "ADMIN", null, "Syllabus draft from a document", null);
        }
        return toDraft(result.content(), levelName, pace, trimmed);
    }

    /** Parse the model's JSON into import rows. Package-private for tests. */
    Draft toDraft(String content, String levelName, String pace, boolean trimmed) {
        JsonNode root;
        try {
            String json = content == null ? "" : content.trim();
            if (json.startsWith("```")) json = json.replaceFirst("^```(?:json)?", "").replaceFirst("```$", "").trim();
            root = objectMapper.readTree(json);
        } catch (Exception e) {
            throw new VacademyException("The AI's answer could not be read. Please try again.");
        }
        List<String> labels = new ArrayList<>();
        root.path("labels").forEach(n -> {
            String l = clean(n.asText(""));
            if (!l.isEmpty() && labels.size() < 3) labels.add(l);
        });
        for (int i = labels.size(); i < 3; i++) labels.add(DEFAULT_LABELS.get(i));

        List<ImportRow> rows = new ArrayList<>();
        int[] counts = new int[2];
        walk(root.path("units"), new ArrayList<>(), levelName, rows, counts);
        if (rows.isEmpty()) throw new VacademyException("The AI found no syllabus in this document.");
        return new Draft(labels, pace, rows, counts[0], counts[1], trimmed);
    }

    private void walk(JsonNode units, List<String> path, String level, List<ImportRow> rows, int[] counts) {
        if (!units.isArray()) return;
        for (JsonNode u : units) {
            if (counts[0] >= MAX_UNITS) return;
            String title = clean(u.path("title").asText(""));
            if (title.isEmpty()) continue;
            counts[0]++;
            List<String> here = new ArrayList<>(path);
            here.add(title);
            JsonNode children = u.path("children");
            boolean hasChildren = children.isArray() && children.size() > 0 && here.size() < SyllabusService.MAX_DEPTH;
            if (hasChildren) {
                walk(children, here, level, rows, counts);
                continue;
            }
            // Lowest unit (a deeper tree is folded into its portions).
            List<String> portions = new ArrayList<>();
            u.path("portions").forEach(p -> {
                String t = clean(p.isTextual() ? p.asText("") : p.path("title").asText(""));
                if (!t.isEmpty()) portions.add(t);
            });
            if (children.isArray()) children.forEach(c -> {
                String t = clean(c.path("title").asText(""));
                if (!t.isEmpty()) portions.add(t);
            });
            int length = Math.max(1, Math.min(SyllabusService.MAX_LENGTH, u.path("length").asInt(1)));
            String joined = String.join(" > ", here);
            if (portions.isEmpty()) {
                rows.add(new ImportRow(level, joined, String.valueOf(length), ""));
            } else {
                for (int i = 0; i < portions.size(); i++) {
                    rows.add(new ImportRow(level, joined, i == 0 ? String.valueOf(length) : "", portions.get(i)));
                    counts[1]++;
                }
            }
        }
    }

    /** One line, no '>' (the path separator), at most 300 characters. */
    static String clean(String s) {
        String t = s == null ? "" : s.replace('>', '›').replaceAll("\\s+", " ").strip();
        return t.length() > 300 ? t.substring(0, 300).strip() : t;
    }

    private static final String SYSTEM = "You turn course syllabus documents into a structured teaching plan. "
            + "You only use what the document says: never invent topics, never add commentary.";

    private static String prompt(String pace) {
        String unit = "WEEKS".equals(pace) ? "weeks" : "classes";
        return """
                Read the syllabus document below and return JSON only, in this shape:
                {"labels": ["<name for top-level units, e.g. Term or Unit>", "<second level, e.g. Month or Chapter>", "<third level, e.g. Week or Topic>"],
                 "units": [{"title": "...", "children": [{"title": "...", "children": [...]}]}]}
                Rules:
                - At most 3 levels of units. Only the lowest units (no children) have "portions" and "length".
                - "portions": the teachable points of that lowest unit, in teaching order, short (under 15 words each).
                - "length": how many %s that lowest unit takes, a whole number from 1 to 52. Use the document's own
                  timing when it gives one (periods, hours, weeks); otherwise estimate from the amount of content.
                - Keep the document's order and wording for titles. Leave out assessment rules, marks schemes,
                  reading lists and administrative text.
                - "labels": the names this document uses for each level; use 2 or 3 labels to match the depth.
                """.formatted(unit);
    }
}
