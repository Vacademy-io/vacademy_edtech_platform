package vacademy.io.admin_core_service.features.slide.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.slide.dto.ScormPageResponseDTO;
import vacademy.io.common.exceptions.VacademyException;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Website visitors' SCORM answers (ScormPageResponseService): the checks that need no database. */
class ScormPageResponseServiceTest {

    private static final String URL = "https://cdn.example/scorm/abc/vacademy_player_v4.html";
    private static final String VISIT = "3f2b8c1e-9a4d-4c2b-8e7f-1a2b3c4d5e6f";

    private final ScormPageResponseService service = new ScormPageResponseService(null, null, new ObjectMapper());

    private static String site(String sectionProps) {
        return "{\"pages\":[{\"id\":\"home\",\"components\":[{\"type\":\"columns\",\"props\":{\"columns\":[{\"components\":["
                + "{\"type\":\"scormViewer\",\"id\":\"s1\",\"props\":" + sectionProps + "}]}]}}]}]}";
    }

    @Test
    void savesOnlyForASectionWithSaveResponsesOnAndTheSamePackage() {
        String on = site("{\"launchUrl\":\"" + URL + "\",\"saveResponses\":true}");
        assertTrue(service.savesResponses(on, URL), "nested inside columns still counts");
        assertTrue(service.savesResponses(on, "  " + URL + " "));
        assertFalse(service.savesResponses(on, URL.replace("abc", "other")), "another package");
        assertFalse(service.savesResponses(site("{\"launchUrl\":\"" + URL + "\"}"), URL), "default is off");
        assertFalse(service.savesResponses(site("{\"launchUrl\":\"" + URL + "\",\"saveResponses\":false}"), URL));
        assertFalse(service.savesResponses(
                "{\"pages\":[{\"components\":[{\"type\":\"htmlBlock\",\"props\":{\"launchUrl\":\"" + URL
                        + "\",\"saveResponses\":true}}]}]}", URL), "only a scormViewer section");
        assertFalse(service.savesResponses("not json", URL));
        assertFalse(service.savesResponses(null, URL));
    }

    @Test
    void keepsAnswersAndDropsResumeStateAndIdentity() {
        Map<String, Object> cmi = new HashMap<>();
        cmi.put("cmi.interactions.0.id", "Q1");
        cmi.put("cmi.interactions.0.learner_response", "2___Yes");
        cmi.put("cmi.completion_status", "completed");
        cmi.put("cmi.score.raw", 7);
        cmi.put("cmi.suspend_data", "N4Ig...");
        cmi.put("cmi.learner_id", "someone");
        cmi.put("cmi.core.student_id", "someone");
        cmi.put("adl.nav.request", "continue");
        cmi.put("cmi.nested", Map.of("a", "b"));
        cmi.put("cmi.null", null);
        Map<String, String> kept = ScormPageResponseService.keptCmi(cmi);
        assertEquals(Map.of("cmi.interactions.0.id", "Q1", "cmi.interactions.0.learner_response", "2___Yes",
                "cmi.completion_status", "completed", "cmi.score.raw", "7"), kept);
        assertTrue(ScormPageResponseService.keptCmi(null).isEmpty());
    }

    @Test
    void iSpringChoiceAnswersReadAsWords() {
        assertEquals("Twice a week",
                ScormPageResponseService.plainResponse("choice", "2__________________Twice_a_week"));
        assertEquals("10 - 15 minutes daily",
                ScormPageResponseService.plainResponse("choice", "0_______10_-_15__minutes__daily"));
        assertEquals("Back pain, Cramps",
                ScormPageResponseService.plainResponse("choice", "1___Back_pain, 4__Cramps"));
        assertEquals("3____", ScormPageResponseService.plainResponse("choice", "3____"), "nothing left: keep as sent");
        assertEquals("answer 27", ScormPageResponseService.plainResponse("fill-in", "answer 27"));
        assertEquals("12_34", ScormPageResponseService.plainResponse("fill-in", "12_34"), "only choice answers");
        assertEquals("B, my own words", ScormPageResponseService.plainResponse("choice", "B, my own words"));
        assertNull(ScormPageResponseService.plainResponse("choice", null));
    }

    @Test
    void validateChecksShapeAndNormalises() {
        ScormPageResponseService.Visit v = service.validate(new ScormPageResponseDTO.SaveRequest(
                VISIT.toUpperCase(), " inst-1 ", "store", " " + URL, Map.of("cmi.interactions.0.id", "Q1")));
        assertEquals(VISIT, v.visitId());
        assertEquals("inst-1", v.instituteId());
        assertEquals(URL, v.launchUrl());
        assertEquals(1, v.cmi().size());

        assertThrows(VacademyException.class, () -> service.validate(null));
        assertThrows(VacademyException.class, () -> service.validate(
                new ScormPageResponseDTO.SaveRequest("not-a-uuid", "i", "t", URL, Map.of())));
        assertThrows(VacademyException.class, () -> service.validate(
                new ScormPageResponseDTO.SaveRequest(VISIT, "i", " ", URL, Map.of())));
        assertThrows(VacademyException.class, () -> service.validate(
                new ScormPageResponseDTO.SaveRequest(VISIT, "i", "t", "https://x/" + "a".repeat(3000), Map.of())));
        Map<String, Object> many = new HashMap<>();
        for (int i = 0; i <= ScormPageResponseService.MAX_KEYS; i++) {
            many.put("cmi.interactions." + i + ".id", "Q" + i);
        }
        assertThrows(VacademyException.class, () -> service.validate(
                new ScormPageResponseDTO.SaveRequest(VISIT, "i", "t", URL, many)));
    }

    @Test
    void questionsKeepFirstSeenOrder() {
        var a = new ScormPageResponseDTO.Answer("q1", "First?", "Yes", null);
        var b = new ScormPageResponseDTO.Answer("q2", "Second?", "No", null);
        var rows = List.of(
                new ScormPageResponseDTO.Row("r2", 2L, 2L, "completed", null, null, List.of(a)),
                new ScormPageResponseDTO.Row("r1", 1L, 1L, "completed", null, null, List.of(a, b)));
        assertEquals(List.of(new ScormPageResponseDTO.Question("q1", "First?"),
                new ScormPageResponseDTO.Question("q2", "Second?")), ScormPageResponseService.questionsOf(rows));
    }
}
