package vacademy.io.admin_core_service.features.institute.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.common.institute.entity.Institute;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class InstituteReportLanguageServiceTest {

    private InstituteRepository instituteRepository;
    private InstituteReportLanguageService service;

    @BeforeEach
    void setUp() {
        instituteRepository = mock(InstituteRepository.class);
        service = new InstituteReportLanguageService(instituteRepository, new ObjectMapper());
    }

    private void settingJson(String json) {
        Institute institute = new Institute();
        institute.setId("inst-1");
        institute.setSetting(json);
        when(instituteRepository.findById("inst-1")).thenReturn(Optional.of(institute));
    }

    @Test
    void readsTheReportLanguageFromTheLanguageSetting() {
        settingJson("{\"setting\":{\"LANGUAGE_SETTING\":{\"key\":\"LANGUAGE_SETTING\",\"data\":"
                + "{\"default_locale\":\"en\",\"timezone\":\"Europe/Istanbul\",\"report_language\":\"tr\"}}}}");
        assertEquals("tr", service.getCode("inst-1"));
    }

    @Test
    void englishWhenNotSetOrUnreadable() {
        settingJson("{\"setting\":{\"LANGUAGE_SETTING\":{\"data\":{\"default_locale\":\"fr\"}}}}");
        assertEquals("en", service.getCode("inst-1"), "the UI language is not the report language");

        settingJson("{\"setting\":{}}");
        assertEquals("en", service.getCode("inst-1"));

        settingJson("not json");
        assertEquals("en", service.getCode("inst-1"));

        when(instituteRepository.findById("missing")).thenReturn(Optional.empty());
        assertEquals("en", service.getCode("missing"));
        assertEquals("en", service.getCode(null));
    }

    @Test
    void normalizesCodesAndRejectsUnlistedOnes() {
        assertEquals("fr", InstituteReportLanguageService.normalize("FR"));
        assertEquals("tr", InstituteReportLanguageService.normalize("tr-TR"));
        assertEquals("hi", InstituteReportLanguageService.normalize(" hi_IN "));
        assertEquals("en", InstituteReportLanguageService.normalize("klingon"));
        assertEquals("en", InstituteReportLanguageService.normalize(""));
        assertEquals("en", InstituteReportLanguageService.normalize(null));
        assertTrue(InstituteReportLanguageService.isEnglish(null));
        assertFalse(InstituteReportLanguageService.isEnglish("sa"));
    }

    @Test
    void theRuleNamesTheLanguageAndKeepsKeysAndFixedValuesInEnglish() {
        String rule = InstituteReportLanguageService.promptRule("fr");
        assertTrue(rule.contains("OUTPUT LANGUAGE"), rule);
        assertTrue(rule.contains("in French"), rule);
        assertTrue(rule.contains("Keep every JSON key"), rule);
        assertTrue(rule.contains("Expert, Proficient, Developing, Beginner"), rule);
        assertTrue(InstituteReportLanguageService.promptRule("sa").contains("Sanskrit"));
        assertTrue(InstituteReportLanguageService.promptRule("tr").contains("Turkish"));
    }

    @Test
    void englishAddsNothingToThePrompt() {
        assertEquals("", InstituteReportLanguageService.promptRule("en"));
        assertEquals("", InstituteReportLanguageService.promptRule(null));
        assertEquals("", InstituteReportLanguageService.promptRule("unknown"));
    }
}
