package vacademy.io.notification_service.features.announcements;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import vacademy.io.notification_service.features.announcements.entity.Announcement;
import vacademy.io.notification_service.features.announcements.enums.AnnouncementStatus;
import vacademy.io.notification_service.features.announcements.repository.AnnouncementRepository;
import vacademy.io.notification_service.features.announcements.repository.RecipientMessageRepository;
import vacademy.io.notification_service.features.announcements.repository.RichTextDataRepository;
import vacademy.io.notification_service.features.announcements.service.RecipientResolutionService;
import vacademy.io.notification_service.features.notification_log.repository.NotificationLogRepository;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The announcements of an institute that asks for approval, with
 * {@code announcement.status.mode=enforce}, through the service's own filter chain and stored: what
 * a teacher can and cannot do to one that awaits approval, was delivered or is scheduled.
 */
@SpringBootTest(properties = "announcement.status.mode=enforce")
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AnnouncementStatusRuleApiTest {

    private static final String ASKS = "INST_ASKS_APPROVAL";
    private static final String ASKS_NOT = "INST_ASKS_NO_APPROVAL";
    private static final String BASE = "/notification-service/v1/announcements";
    private static final String LATER = "{\"scheduleType\":\"ONE_TIME\",\"startDate\":\"2999-01-01T10:00:00\",\"timezone\":\"UTC\"}";

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private AnnouncementRepository announcements;
    @Autowired private RichTextDataRepository texts;
    @Autowired private RecipientMessageRepository recipientMessages;
    // The delivery counts of an answer need PostgreSQL, the recipients another service.
    @MockBean private NotificationLogRepository history;
    @MockBean private RecipientResolutionService recipients;

    @BeforeEach
    void setUp() throws Exception {
        when(recipients.resolveRecipientsToUsers(any())).thenReturn(List.of("learner-1"));
        for (String institute : List.of(ASKS, ASKS_NOT)) {
            mockMvc.perform(post("/notification-service/v1/institute-settings").with(AnnouncementTestAuth.admin(institute))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""
                            {"instituteId":"%s","settings":{"general":{"announcement_approval_required":%s},
                             "systemAlerts":{"teachers_can_send":true,"admins_can_send":true}}}
                            """.formatted(institute, institute.equals(ASKS)))).andExpect(status().isOk());
        }
    }

    private static RequestPostProcessor teacher(String institute) {
        return AnnouncementTestAuth.as(institute, "teacher-1", "TEACHER");
    }

    private static String body(String institute, String text, String scheduling) {
        return """
                {"title":"Sports day","content":{"type":"text","content":"%s"},"instituteId":"%s",
                 "createdBy":"x","createdByRole":"","timezone":"UTC",
                 "recipients":[{"recipientType":"ROLE","recipientId":"STUDENT"}],
                 "modes":[{"modeType":"SYSTEM_ALERT","settings":{"priority":"MEDIUM"}}],"scheduling":%s}
                """.formatted(text, institute, scheduling);
    }

    private String made(String institute, RequestPostProcessor by, String scheduling) throws Exception {
        String answer = mockMvc.perform(post(BASE).with(by).contentType(MediaType.APPLICATION_JSON)
                        .content(body(institute, "Come along", scheduling)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(answer).get("id").asText();
    }

    private int answer(MockHttpServletRequestBuilder request, RequestPostProcessor by) throws Exception {
        return mockMvc.perform(request.with(by)).andReturn().getResponse().getStatus();
    }

    private int setStatus(String id, String to, RequestPostProcessor by) throws Exception {
        return answer(put(BASE + "/" + id + "/status").contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\":\"" + to + "\"}"), by);
    }

    private int deliver(String id, RequestPostProcessor by) throws Exception {
        return answer(post(BASE + "/" + id + "/deliver"), by);
    }

    private int edit(String id, String institute, String text, String scheduling, RequestPostProcessor by) throws Exception {
        return answer(put(BASE + "/" + id).contentType(MediaType.APPLICATION_JSON)
                .content(body(institute, text, scheduling)), by);
    }

    private AnnouncementStatus storedStatus(String id) {
        return announcements.findById(id).orElseThrow().getStatus();
    }

    private String storedText(String id) {
        Announcement stored = announcements.findById(id).orElseThrow();
        return texts.findById(stored.getRichTextId()).orElseThrow().getContent();
    }

    @Test
    @DisplayName("one that awaits approval is neither switched on nor sent by a teacher, also after it was switched off")
    void awaitsApproval() throws Exception {
        String id = made(ASKS, teacher(ASKS), "null");
        assertThat(storedStatus(id)).isEqualTo(AnnouncementStatus.PENDING_APPROVAL);

        for (String to : List.of("ACTIVE", "SCHEDULED", "DRAFT", "INACTIVE", "EXPIRED", "REJECTED")) {
            assertThat(setStatus(id, to, teacher(ASKS))).as(to).isEqualTo(403);
            assertThat(storedStatus(id)).as(to).isEqualTo(AnnouncementStatus.PENDING_APPROVAL);
        }

        assertThat(setStatus(id, "INACTIVE", AnnouncementTestAuth.admin(ASKS))).isEqualTo(200);
        assertThat(setStatus(id, "ACTIVE", teacher(ASKS))).isEqualTo(403);
        assertThat(deliver(id, teacher(ASKS))).isEqualTo(403);
        assertThat(storedStatus(id)).isEqualTo(AnnouncementStatus.INACTIVE);
        assertThat(recipientMessages.countByAnnouncementId(id)).isZero();

        // The same request of an ADMIN sends it.
        assertThat(deliver(id, AnnouncementTestAuth.admin(ASKS))).isEqualTo(200);
        assertThat(storedStatus(id)).isEqualTo(AnnouncementStatus.ACTIVE);
        assertThat(recipientMessages.countByAnnouncementId(id)).isEqualTo(1);
    }

    @Test
    @DisplayName("one that was delivered is switched off and on again by a teacher")
    void delivered() throws Exception {
        String id = made(ASKS, AnnouncementTestAuth.admin(ASKS), "null");
        assertThat(recipientMessages.countByAnnouncementId(id)).isEqualTo(1);

        assertThat(setStatus(id, "INACTIVE", teacher(ASKS))).isEqualTo(200);
        assertThat(storedStatus(id)).isEqualTo(AnnouncementStatus.INACTIVE);
        assertThat(setStatus(id, "ACTIVE", teacher(ASKS))).isEqualTo(200);
        assertThat(storedStatus(id)).isEqualTo(AnnouncementStatus.ACTIVE);

        assertThat(setStatus(id, "REJECTED", teacher(ASKS))).isEqualTo(403);
        assertThat(setStatus(id, "REJECTED", AnnouncementTestAuth.admin(ASKS))).isEqualTo(200);
        assertThat(setStatus(id, "ACTIVE", teacher(ASKS))).isEqualTo(403);
        assertThat(setStatus(id, "INACTIVE", teacher(ASKS))).isEqualTo(403);
        assertThat(storedStatus(id)).isEqualTo(AnnouncementStatus.REJECTED);
    }

    @Test
    @DisplayName("one that is scheduled is edited by an ADMIN where approval is asked for, and sent by a teacher as it is")
    void scheduled() throws Exception {
        String id = made(ASKS, AnnouncementTestAuth.admin(ASKS), LATER);
        assertThat(storedStatus(id)).isEqualTo(AnnouncementStatus.SCHEDULED);

        for (String when : List.of(LATER, "{\"scheduleType\":\"IMMEDIATE\"}", "null")) {
            assertThat(edit(id, ASKS, "Something else", when, teacher(ASKS))).as(when).isEqualTo(403);
        }
        assertThat(storedText(id)).isEqualTo("Come along");
        assertThat(storedStatus(id)).isEqualTo(AnnouncementStatus.SCHEDULED);

        assertThat(edit(id, ASKS, "Come along at ten", LATER, AnnouncementTestAuth.admin(ASKS))).isEqualTo(200);
        assertThat(storedText(id)).isEqualTo("Come along at ten");
        assertThat(deliver(id, teacher(ASKS))).isEqualTo(200);
        assertThat(storedStatus(id)).isEqualTo(AnnouncementStatus.ACTIVE);

        String elsewhere = made(ASKS_NOT, teacher(ASKS_NOT), LATER);
        assertThat(edit(elsewhere, ASKS_NOT, "Something else", LATER, teacher(ASKS_NOT))).isEqualTo(200);
        assertThat(storedText(elsewhere)).isEqualTo("Something else");
    }
}
