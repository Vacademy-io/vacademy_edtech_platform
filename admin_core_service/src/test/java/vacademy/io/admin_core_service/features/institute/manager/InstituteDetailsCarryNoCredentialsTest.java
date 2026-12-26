package vacademy.io.admin_core_service.features.institute.manager;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import vacademy.io.admin_core_service.features.domain_routing.service.LearnerPortalUrlResolver;
import vacademy.io.admin_core_service.features.elective.service.Electives;
import vacademy.io.admin_core_service.features.group.repository.PackageGroupMappingRepository;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.admin_core_service.features.institute_learner.repository.StudentSubOrgRepository;
import vacademy.io.admin_core_service.features.learner.manager.LearnerInstituteManager;
import vacademy.io.admin_core_service.features.packages.repository.PackageRepository;
import vacademy.io.admin_core_service.features.subject.repository.SubjectRepository;
import vacademy.io.common.institute.entity.Institute;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/** The institute details go to browsers and phones: the settings text in them holds no login or key. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class InstituteDetailsCarryNoCredentialsTest {

    private static final String INSTITUTE = "inst-1";
    private static final String MAIL_PASSWORD = "mail-pass-1";
    private static final String CHAT_KEY = "chat-key-1";
    private static final String LMS_KEY = "lms-key-1";
    private static final String VIDEO_KEY = "vac_live_" + "0".repeat(32);
    private static final List<String> VALUES = List.of(MAIL_PASSWORD, CHAT_KEY, LMS_KEY, VIDEO_KEY);

    private static final String SETTINGS = """
            {"institute_id":"inst-1","setting":{
              "EMAIL_SETTING":{"key":"EMAIL_SETTING","data":{"UTILITY_EMAIL":{"host":"mail.example.com","password":"%s"}}},
              "WHATSAPP_SETTING":{"key":"WHATSAPP_SETTING","data":{"UTILITY_WHATSAPP":{"meta":{"access_token":"%s"}}}},
              "LMS_SETTING":{"key":"LMS_SETTING","data":{"apiKey":"%s"}},
              "VIDEO_API_KEYS":{"key":"VIDEO_API_KEYS","data":{"keys":[{"id":"1","name":"default","key":"%s","status":"active"}]}},
              "FEE_CONTROL_SETTING":{"key":"FEE_CONTROL_SETTING","data":{"dayClose":true}},
              "STUDENT_DISPLAY_SETTINGS":{"key":"STUDENT_DISPLAY_SETTINGS","data":{"allowViewPassword":true}},
              "NAMING_SETTING":{"key":"NAMING_SETTING","data":{"data":[{"key":"Course","customValue":"Program"}]}}
            }}""".formatted(MAIL_PASSWORD, CHAT_KEY, LMS_KEY, VIDEO_KEY);

    @Mock InstituteRepository instituteRepository;
    @Mock StudentSubOrgRepository studentSubOrgRepository;
    @Mock PackageRepository packageRepository;
    @Mock PackageGroupMappingRepository packageGroupMappingRepository;
    @Mock SubjectRepository subjectRepository;
    @Mock LearnerPortalUrlResolver learnerPortalUrlResolver;
    @Mock Electives electives;

    @InjectMocks LearnerInstituteManager learnerManager;
    @InjectMocks InstituteInitManager staffManager;

    @BeforeEach
    void institute() {
        Institute institute = new Institute();
        institute.setId(INSTITUTE);
        institute.setSetting(SETTINGS);
        when(instituteRepository.findById(INSTITUTE)).thenReturn(Optional.of(institute));
        when(learnerPortalUrlResolver.resolveBaseUrl(any(), any())).thenReturn("https://learn.example.com");
    }

    @Test
    void theLearnerAppGetsItsSettingsAndNoCredential() throws Exception {
        String sent = learnerManager.getInstituteDetails(INSTITUTE, "learner-1", false).getInstituteSettingsJson();

        assertHoldsNoCredential(sent);
        JsonNode settings = new ObjectMapper().readTree(sent).path("setting");
        assertTrue(settings.at("/STUDENT_DISPLAY_SETTINGS/data/allowViewPassword").asBoolean());
        assertEquals("Program", settings.at("/NAMING_SETTING/data/data/0/customValue").asText());
        assertFalse(settings.has("FEE_CONTROL_SETTING"));
    }

    @Test
    void theOpenPagesGetTheSame() throws Exception {
        String sent = staffManager.getPublicInstituteDetails(INSTITUTE, false).getSetting();

        assertHoldsNoCredential(sent);
        JsonNode settings = new ObjectMapper().readTree(sent).path("setting");
        assertTrue(settings.has("STUDENT_DISPLAY_SETTINGS"));
        assertFalse(settings.has("FEE_CONTROL_SETTING"));
    }

    @Test
    void theStaffPortalKeepsTheSettingsItReadsAndGetsNoCredential() throws Exception {
        String sent = staffManager.getInstituteDetails(INSTITUTE, false, null).getSetting();

        assertHoldsNoCredential(sent);
        JsonNode settings = new ObjectMapper().readTree(sent).path("setting");
        assertTrue(settings.at("/FEE_CONTROL_SETTING/data/dayClose").asBoolean());
        assertTrue(settings.has("NAMING_SETTING"));
    }

    private static void assertHoldsNoCredential(String sent) {
        for (String value : VALUES) {
            assertFalse(sent.contains(value), value.substring(0, 8));
        }
        for (String key : List.of("EMAIL_SETTING", "WHATSAPP_SETTING", "LMS_SETTING", "VIDEO_API_KEYS")) {
            assertFalse(sent.contains(key), key);
        }
    }
}
