package vacademy.io.admin_core_service.features.slide.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vacademy.io.admin_core_service.features.course_catalogue.entity.CatalogueInstituteMapping;
import vacademy.io.admin_core_service.features.course_catalogue.enums.CatalogueStatusEnum;
import vacademy.io.admin_core_service.features.course_catalogue.repository.CatalogueInstituteMappingRepository;
import vacademy.io.admin_core_service.features.slide.dto.ScormLearnerAnswersDTO;
import vacademy.io.admin_core_service.features.slide.dto.ScormPageResponseDTO;
import vacademy.io.admin_core_service.features.slide.entity.ScormPageResponse;
import vacademy.io.admin_core_service.features.slide.repository.ScormPageResponseRepository;
import vacademy.io.common.exceptions.VacademyException;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * Answers that website visitors give to a SCORM package (a quiz or a survey) on a site page.
 *
 * <p>A page's scormViewer section saves them only when the admin turned saveResponses on for it:
 * every save is checked against the site JSON, so the endpoint cannot be used to store anything
 * for a package or a page the institute did not open. Visitors are not signed in; a row is one
 * visit, keyed by the random id the page makes, and keeps the package's cmi.* values minus its
 * resume state and learner identity, which a visitor does not have.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ScormPageResponseService {

    static final int MAX_KEYS = 2000;
    static final int MAX_JSON_CHARS = 200_000;
    static final int MAX_URL_CHARS = 2048;
    static final int MAX_PAGE_SIZE = 200;

    private static final Pattern VISIT_ID =
            Pattern.compile("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$");
    /** Player state and learner identity: not answers, and a visitor has no identity. */
    private static final Set<String> DROPPED_KEYS = Set.of("cmi.suspend_data", "cmi.entry",
            "cmi.core.student_id", "cmi.core.student_name", "cmi.learner_id", "cmi.learner_name");
    /** The statuses a site page is served in (see CourseCatalogueService#getCatalogueByInstituteAndTag). */
    private static final List<String> PAGE_STATUSES =
            List.of(CatalogueStatusEnum.ACTIVE.name(), CatalogueStatusEnum.DRAFT.name());
    /** An iSpring choice answer: option number, then the option text with every non-word character as "_". */
    private static final Pattern CHOICE_IDENTIFIER = Pattern.compile("^(\\d+)_+(\\S*)$");

    private final ScormPageResponseRepository repository;
    private final CatalogueInstituteMappingRepository catalogueMappingRepository;
    private final ObjectMapper objectMapper;

    /** A checked save request. */
    public record Visit(String visitId, String instituteId, String catalogueTag, String launchUrl,
                        Map<String, String> cmi) {
    }

    /** Checks the request's shape; 400 when something is missing or too large. */
    public Visit validate(ScormPageResponseDTO.SaveRequest body) {
        if (body == null) {
            throw badRequest("Missing body");
        }
        String visitId = trim(body.visitId());
        String instituteId = trim(body.instituteId());
        String tag = trim(body.catalogueTag());
        String launchUrl = trim(body.launchUrl());
        if (visitId == null || !VISIT_ID.matcher(visitId).matches()) {
            throw badRequest("visit_id must be a UUID");
        }
        if (instituteId == null || tag == null || launchUrl == null) {
            throw badRequest("institute_id, catalogue_tag and launch_url are required");
        }
        if (launchUrl.length() > MAX_URL_CHARS || tag.length() > 255 || instituteId.length() > 255) {
            throw badRequest("Value too long");
        }
        Map<String, String> cmi = keptCmi(body.cmi());
        if (cmi.size() > MAX_KEYS) {
            throw new VacademyException(HttpStatus.PAYLOAD_TOO_LARGE, "Too many values");
        }
        return new Visit(visitId.toLowerCase(), instituteId, tag, launchUrl, cmi);
    }

    /**
     * The site (course_catalogue id) whose page shows this package with saveResponses on.
     * 404 when there is none, so a closed page says nothing about why.
     */
    @Transactional(readOnly = true)
    public String requireSavingPage(String instituteId, String catalogueTag, String launchUrl) {
        CatalogueInstituteMapping mapping = catalogueMappingRepository
                .findByInstituteIdAndTagName(instituteId, catalogueTag, PAGE_STATUSES)
                .orElseThrow(ScormPageResponseService::notSaving);
        if (mapping.getCourseCatalogue() == null
                || !savesResponses(mapping.getCourseCatalogue().getCatalogueJson(), launchUrl)) {
            throw notSaving();
        }
        return mapping.getCourseCatalogue().getId();
    }

    @Transactional(readOnly = true)
    public boolean isNewVisit(String visitId) {
        return !repository.existsById(visitId);
    }

    @Transactional
    public void save(Visit visit, String catalogueId) {
        String json;
        try {
            json = objectMapper.writeValueAsString(visit.cmi());
        } catch (JsonProcessingException e) {
            throw badRequest("Unreadable values");
        }
        if (json.length() > MAX_JSON_CHARS) {
            throw new VacademyException(HttpStatus.PAYLOAD_TOO_LARGE, "Too much data");
        }
        Map<String, String> cmi = visit.cmi();
        int written = repository.upsert(visit.visitId(), visit.instituteId(), catalogueId, visit.launchUrl(),
                truncate(firstNonBlank(cmi.get("cmi.completion_status"), cmi.get("cmi.core.lesson_status")), 50),
                truncate(cmi.get("cmi.success_status"), 50),
                toDouble(firstNonBlank(cmi.get("cmi.score.raw"), cmi.get("cmi.core.score.raw"))),
                json);
        if (written == 0) {
            throw new VacademyException(HttpStatus.CONFLICT, "This visit belongs to another page");
        }
    }

    /** Staff: the visits of one package, newest first, with their answers. */
    @Transactional(readOnly = true)
    public ScormPageResponseDTO.ResponsePage list(String instituteId, String launchUrl, int pageNo, int pageSize) {
        String url = trim(launchUrl);
        if (url == null) {
            throw badRequest("launchUrl is required");
        }
        int size = Math.min(Math.max(pageSize, 1), MAX_PAGE_SIZE);
        Page<ScormPageResponse> page = repository.findByInstituteIdAndLaunchUrlOrderByCreatedAtDescIdAsc(
                instituteId, url, PageRequest.of(Math.max(pageNo, 0), size));
        List<ScormPageResponseDTO.Row> rows = page.getContent().stream().map(this::toRow).toList();
        return new ScormPageResponseDTO.ResponsePage(rows, page.getNumber(), page.getSize(),
                page.getTotalElements(), page.getTotalPages(), page.isLast(), questionsOf(rows));
    }

    // ---------------------------------------------------------------- helpers

    /** True when a scormViewer section anywhere in the site JSON shows this package with saveResponses on. */
    boolean savesResponses(String catalogueJson, String launchUrl) {
        if (catalogueJson == null || catalogueJson.isBlank() || launchUrl == null) {
            return false;
        }
        try {
            return containsSavingViewer(objectMapper.readTree(catalogueJson), launchUrl.trim());
        } catch (JsonProcessingException e) {
            log.warn("[SCORM page] Unreadable site JSON: {}", e.getMessage());
            return false;
        }
    }

    /** Walks every object and array, so sections inside columns, tabs and steps count too. */
    static boolean containsSavingViewer(JsonNode node, String launchUrl) {
        if (node == null) {
            return false;
        }
        if (node.isObject() && "scormViewer".equals(node.path("type").asText())) {
            JsonNode props = node.path("props");
            if (props.path("saveResponses").asBoolean(false)
                    && launchUrl.equals(props.path("launchUrl").asText("").trim())) {
                return true;
            }
        }
        if (node.isContainerNode()) {
            for (JsonNode child : node) {
                if (containsSavingViewer(child, launchUrl)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** The cmi.* values worth keeping, as text; resume state and identity are dropped. */
    static Map<String, String> keptCmi(Map<String, Object> cmi) {
        Map<String, String> out = new TreeMap<>();
        if (cmi == null) {
            return out;
        }
        for (Map.Entry<String, Object> e : cmi.entrySet()) {
            String key = e.getKey();
            Object value = e.getValue();
            if (key == null || value == null || !key.startsWith("cmi.") || DROPPED_KEYS.contains(key)
                    || value instanceof Map || value instanceof Collection) {
                continue;
            }
            out.put(key, String.valueOf(value));
        }
        return out;
    }

    private ScormPageResponseDTO.Row toRow(ScormPageResponse r) {
        Map<String, Object> cmi = readCmi(r);
        List<ScormPageResponseDTO.Answer> answers = new ArrayList<>();
        for (ScormLearnerAnswersDTO.Interaction i : ScormLearnerAnswersService.parseInteractions(cmi)) {
            String key = i.getId() != null ? i.getId() : "#" + i.getIndex();
            String question = i.getDescription() != null ? i.getDescription() : key;
            answers.add(new ScormPageResponseDTO.Answer(key, question, plainResponse(i.getType(), i.getLearnerResponse()),
                    i.getResult()));
        }
        return new ScormPageResponseDTO.Row(r.getId(),
                r.getCreatedAt() != null ? r.getCreatedAt().getTime() : null,
                r.getUpdatedAt() != null ? r.getUpdatedAt().getTime() : null,
                r.getCompletionStatus(), r.getSuccessStatus(), r.getScoreRaw(), answers);
    }

    private Map<String, Object> readCmi(ScormPageResponse r) {
        if (r.getCmiJson() == null || r.getCmiJson().isBlank()) {
            return Collections.emptyMap();
        }
        try {
            return objectMapper.readValue(r.getCmiJson(), new TypeReference<Map<String, Object>>() {
            });
        } catch (JsonProcessingException e) {
            log.warn("[SCORM page] Unreadable cmi_json on {}: {}", r.getId(), e.getMessage());
            return Collections.emptyMap();
        }
    }

    static List<ScormPageResponseDTO.Question> questionsOf(List<ScormPageResponseDTO.Row> rows) {
        Map<String, String> seen = new LinkedHashMap<>();
        for (ScormPageResponseDTO.Row row : rows) {
            for (ScormPageResponseDTO.Answer a : row.answers()) {
                seen.putIfAbsent(a.key(), a.question());
            }
        }
        List<ScormPageResponseDTO.Question> out = new ArrayList<>(seen.size());
        seen.forEach((k, q) -> out.add(new ScormPageResponseDTO.Question(k, q)));
        return out;
    }

    /**
     * A choice answer as words. iSpring reports the picked option as its number followed by the
     * option text with every non-word character turned into "_" (so Hindi text is lost on its
     * side): "2____Twice_a_week" becomes "Twice a week". Answers of any
     * other type, or in any other shape, are returned as they came.
     */
    static String plainResponse(String type, String response) {
        if (response == null || !"choice".equalsIgnoreCase(type)) {
            return response;
        }
        String[] parts = response.split(", ");
        List<String> words = new ArrayList<>(parts.length);
        for (String part : parts) {
            var m = CHOICE_IDENTIFIER.matcher(part);
            if (!m.matches()) {
                return response;
            }
            String text = m.group(2).replaceAll("_+", " ").trim();
            words.add(text.isEmpty() ? part : text);
        }
        return String.join(", ", words);
    }

    private static Double toDouble(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            double d = Double.parseDouble(raw.trim());
            return Double.isFinite(d) ? d : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String firstNonBlank(String a, String b) {
        return a != null && !a.isBlank() ? a : (b != null && !b.isBlank() ? b : null);
    }

    private static String truncate(String s, int max) {
        return s == null ? null : (s.length() > max ? s.substring(0, max) : s);
    }

    private static String trim(String s) {
        if (s == null) {
            return null;
        }
        String t = s.trim();
        return t.isEmpty() ? null : t;
    }

    private static VacademyException badRequest(String message) {
        return new VacademyException(HttpStatus.BAD_REQUEST, message);
    }

    private static VacademyException notSaving() {
        return new VacademyException(HttpStatus.NOT_FOUND, "This page does not save answers");
    }
}
