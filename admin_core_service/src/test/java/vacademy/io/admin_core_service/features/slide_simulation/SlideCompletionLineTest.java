package vacademy.io.admin_core_service.features.slide_simulation;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.mockito.Mockito;
import vacademy.io.admin_core_service.features.institute.dto.settings.InstituteSettingDto;
import vacademy.io.admin_core_service.features.institute.dto.settings.SettingDto;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.admin_core_service.features.institute.service.setting.InstituteSettingService;
import vacademy.io.common.institute.entity.Institute;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** The institute's own "slide is complete" percentage, read the way the learner app reads it. */
class SlideCompletionLineTest {

    private static final String INSTITUTE = "inst-1";

    private InstituteRepository institutes;
    private InstituteSettingService settings;
    private Institute institute;
    private SlideCompletionLine line;

    @BeforeEach
    void setUp() {
        institutes = mock(InstituteRepository.class);
        settings = mock(InstituteSettingService.class);
        institute = mock(Institute.class);
        line = new SlideCompletionLine(institutes, settings);
        when(institutes.findById(INSTITUTE)).thenReturn(Optional.of(institute));
    }

    /** The setting as it is stored: what the staff app's Learner Activity screen saves. */
    private void saved(Object threshold) {
        Map<String, Object> completion = new HashMap<>();
        completion.put("slideCompletionThresholdPercent", threshold);
        Map<String, Object> data = new HashMap<>();
        data.put("completion", completion);
        data.put("documents", Map.of("pageDwellSeconds", 10));
        when(settings.getSettingData(institute, "LEARNER_TRACKING_SETTING")).thenReturn(data);
    }

    @Test
    void theLineIsTheOneTheInstituteSaved() {
        saved(60);
        assertEquals(60.0, line.of(INSTITUTE));
        saved(62.5);
        assertEquals(62.5, line.of(INSTITUTE));
        saved(100);
        assertEquals(100.0, line.of(INSTITUTE));
    }

    /**
     * From the institute's row as it is stored, through the settings service's own parsing:
     * the JSON is written here the way the settings service writes it on a save.
     */
    @Test
    void theLineIsReadFromTheInstitutesSettingsAsTheyAreStored() throws Exception {
        InstituteSettingService real = mock(InstituteSettingService.class, Mockito.CALLS_REAL_METHODS);
        line = new SlideCompletionLine(institutes, real);

        SettingDto tracking = new SettingDto();
        tracking.setKey("LEARNER_TRACKING_SETTING");
        tracking.setName("Learner Activity Settings");
        tracking.setData(Map.of(
                "completion", Map.of("slideCompletionThresholdPercent", 60),
                "documents", Map.of("pageDwellSeconds", 10),
                "focus", Map.of("idlePopupEnabled", false)));
        SettingDto other = new SettingDto();
        other.setKey("COURSE_SETTING");
        other.setName("Course Setting");
        other.setData(Map.of("completion", Map.of("slideCompletionThresholdPercent", 5)));
        InstituteSettingDto all = new InstituteSettingDto();
        all.setInstituteId(INSTITUTE);
        all.setSetting(new HashMap<>(Map.of("LEARNER_TRACKING_SETTING", tracking, "COURSE_SETTING", other)));
        when(institute.getSetting()).thenReturn(new ObjectMapper().writeValueAsString(all));
        assertEquals(60.0, line.of(INSTITUTE));

        // Other settings saved, this one never.
        all.setSetting(new HashMap<>(Map.of("COURSE_SETTING", other)));
        when(institute.getSetting()).thenReturn(new ObjectMapper().writeValueAsString(all));
        assertEquals(80.0, line.of(INSTITUTE));

        // No settings at all, and settings that cannot be read.
        when(institute.getSetting()).thenReturn(null);
        assertEquals(80.0, line.of(INSTITUTE));
        when(institute.getSetting()).thenReturn("{not json");
        assertEquals(80.0, line.of(INSTITUTE));
    }

    @Test
    void anInstituteThatNeverSetOneHasTheDefault() {
        // No setting at all.
        assertEquals(80.0, line.of(INSTITUTE));

        // A setting saved without this value.
        when(settings.getSettingData(institute, "LEARNER_TRACKING_SETTING"))
                .thenReturn(Map.of("documents", Map.of("pageDwellSeconds", 10)));
        assertEquals(80.0, line.of(INSTITUTE));
    }

    @Test
    void aValueThatIsNotANumberGivesTheDefaultAsInTheApp() {
        saved("60");
        assertEquals(80.0, line.of(INSTITUTE));
        saved(null);
        assertEquals(80.0, line.of(INSTITUTE));
        saved(Map.of("percent", 60));
        assertEquals(80.0, line.of(INSTITUTE));
        saved(true);
        assertEquals(80.0, line.of(INSTITUTE));
        saved(Double.NaN);
        assertEquals(80.0, line.of(INSTITUTE));
        saved(Double.POSITIVE_INFINITY);
        assertEquals(80.0, line.of(INSTITUTE));
        when(settings.getSettingData(institute, "LEARNER_TRACKING_SETTING")).thenReturn("not an object");
        assertEquals(80.0, line.of(INSTITUTE));
    }

    @Test
    void aNumberOutsideOneToAHundredIsBroughtInside() {
        saved(0);
        assertEquals(1.0, line.of(INSTITUTE));
        saved(-20);
        assertEquals(1.0, line.of(INSTITUTE));
        saved(250);
        assertEquals(100.0, line.of(INSTITUTE));
    }

    @Test
    void whateverCannotBeReadGivesTheDefault() {
        assertEquals(80.0, line.of(null));
        assertEquals(80.0, line.of(" "));
        verifyNoInteractions(institutes, settings);

        // An institute that does not exist has the default, whatever the settings service would answer.
        Map<String, Object> sixty = Map.of("completion", Map.of("slideCompletionThresholdPercent", 60));
        when(settings.getSettingData(any(), eq("LEARNER_TRACKING_SETTING"))).thenReturn(sixty);
        assertEquals(60.0, line.of(INSTITUTE));
        assertEquals(80.0, line.of("unknown-institute"));

        when(settings.getSettingData(institute, "LEARNER_TRACKING_SETTING"))
                .thenThrow(new IllegalStateException("settings are not valid JSON"));
        assertEquals(80.0, line.of(INSTITUTE));

        when(institutes.findById(INSTITUTE)).thenThrow(new IllegalStateException("database away"));
        assertEquals(80.0, line.of(INSTITUTE));
    }
}
