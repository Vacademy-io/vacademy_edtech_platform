package vacademy.io.notification_service.features.announcements;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import vacademy.io.notification_service.config.OpenStaffAddresses;
import vacademy.io.notification_service.features.announcements.service.InstituteAnnouncementSettingsService;

import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The institute settings answer and its save as the service starts without
 * OPEN_STAFF_ADDRESSES_ANSWER, through the service's own filter chain: every caller receives the
 * answer of the service and a save stores the copy block as it was sent.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class InstituteSettingsCopyAddressesApiTest {

    private static final String INSTITUTE = "INST_COPIES";
    private static final String OTHER = "INST_COPIES_2";
    private static final String SETTINGS = "/notification-service/v1/institute-settings";

    private static final String COPIES = """
            {"enabled":true,"mode":"CC","global_cc":["office@example.com"],
             "triggers":{"LEARNER_ENROLL":{"enabled":true,"cc":["admissions@example.com"]},
                         "INVOICE":{"enabled":false,"cc":["accounts@example.com","owner@example.com"]}},
             "senders":{"INVOICE":"accounts"}}
            """;

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private OpenStaffAddresses staffAddresses;
    @Autowired private InstituteAnnouncementSettingsService settingsService;

    private static MockHttpServletRequestBuilder settingsOf(String instituteId) {
        return get(SETTINGS + "/institute/" + instituteId);
    }

    private String body(MockHttpServletRequestBuilder request) throws Exception {
        return mockMvc.perform(request).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    }

    /** Saves {@code settings} as an admin of the institute and returns the answer of the save. */
    private String save(String settings) throws Exception {
        return body(post(SETTINGS).with(AnnouncementTestAuth.admin(INSTITUTE))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"instituteId\":\"" + INSTITUTE + "\",\"settings\":" + settings + "}"));
    }

    /** The stored settings as the service answers them, in the JSON of this service. */
    private String answerOfTheService() throws Exception {
        return objectMapper.writeValueAsString(settingsService.getSettingsByInstituteId(INSTITUTE));
    }

    private JsonNode copiesOf(String answer) throws Exception {
        return objectMapper.readTree(answer).get("settings").get("emailCc");
    }

    @Test
    @DisplayName("the value is full when the deployment sets nothing")
    void valueInForce() {
        assertThat(staffAddresses.minimal()).isFalse();
    }

    @Test
    @DisplayName("every caller receives the answer of the service, with the copy addresses")
    void everyCallerReceivesTheAnswerOfTheService() throws Exception {
        save("{\"chat\":{\"enabled\":true},\"emailCc\":" + COPIES + "}");
        String whole = answerOfTheService();
        assertThat(copiesOf(whole)).isEqualTo(objectMapper.readTree(COPIES));

        // No token; a header that is not a token; a learner; staff; staff signed in for another institute.
        assertThat(body(settingsOf(INSTITUTE))).isEqualTo(whole);
        assertThat(body(settingsOf(INSTITUTE).header("Authorization", "Bearer undefined").header("clientId", INSTITUTE)))
                .isEqualTo(whole);
        assertThat(body(settingsOf(INSTITUTE).with(AnnouncementTestAuth.as(INSTITUTE, "learner-1", "STUDENT"))))
                .isEqualTo(whole);
        assertThat(body(settingsOf(INSTITUTE).with(AnnouncementTestAuth.admin(INSTITUTE)))).isEqualTo(whole);
        assertThat(body(settingsOf(INSTITUTE).with(AnnouncementTestAuth.admin(OTHER)))).isEqualTo(whole);
    }

    @Test
    @DisplayName("a save stores the copy block as it was sent, also when it carries no addresses")
    void saveStoresTheBlockAsSent() throws Exception {
        save("{\"emailCc\":" + COPIES + "}");

        String saved = save("{\"emailCc\":{\"enabled\":true,\"mode\":\"CC\","
                + "\"triggers\":{\"LEARNER_ENROLL\":{\"enabled\":true}}}}");

        JsonNode expected = objectMapper.readTree("""
                {"enabled":true,"mode":"CC","global_cc":null,
                 "triggers":{"LEARNER_ENROLL":{"enabled":true,"cc":null}},"senders":null}
                """);
        assertThat(copiesOf(saved)).isEqualTo(expected);
        assertThat(copiesOf(answerOfTheService())).isEqualTo(expected);
        assertThat(copiesOf(body(settingsOf(INSTITUTE)))).isEqualTo(expected);
    }

    @Test
    @DisplayName("a caller with a token who is not staff writes the line with applied=false and receives the whole answer")
    void lines() throws Exception {
        save("{\"emailCc\":" + COPIES + "}");
        String whole = answerOfTheService();
        Logger logger = (Logger) LoggerFactory.getLogger(OpenStaffAddresses.class);
        Level before = logger.getLevel();
        ListAppender<ILoggingEvent> logs = new ListAppender<>();
        logs.start();
        logger.setLevel(Level.INFO);
        logger.addAppender(logs);
        // Every line of this test falls into a minute of its own.
        Object clock = ReflectionTestUtils.getField(staffAddresses, "clock");
        AtomicLong now = new AtomicLong(System.currentTimeMillis() + 3_600_000L);
        ReflectionTestUtils.setField(staffAddresses, "clock", (LongSupplier) () -> now.addAndGet(60_000L));
        try {
            assertThat(body(settingsOf(INSTITUTE))).isEqualTo(whole);
            assertThat(body(settingsOf(INSTITUTE).with(AnnouncementTestAuth.admin(INSTITUTE))
                    .header("Authorization", "Bearer undefined"))).isEqualTo(whole);
            assertThat(logs.list).isEmpty();

            assertThat(body(settingsOf(INSTITUTE).with(AnnouncementTestAuth.as(INSTITUTE, "learner-1", "STUDENT"))
                    .header("Authorization", "Bearer undefined"))).isEqualTo(whole);
            assertThat(body(settingsOf(INSTITUTE).with(AnnouncementTestAuth.admin(OTHER))
                    .header("Authorization", "Bearer undefined"))).isEqualTo(whole);
            assertThat(body(settingsOf(INSTITUTE).header("Authorization", "Bearer undefined")
                    .header("clientId", INSTITUTE))).isEqualTo(whole);

            assertThat(logs.list).extracting(ILoggingEvent::getFormattedMessage).containsExactly(
                    "OPEN_STAFF_ADDRESSES_REDUCED route=settings reason=not_staff institute=" + INSTITUTE + " applied=false",
                    "OPEN_STAFF_ADDRESSES_REDUCED route=settings reason=other_institute institute=" + INSTITUTE + " applied=false",
                    "OPEN_STAFF_ADDRESSES_REDUCED route=settings reason=token_not_accepted institute=" + INSTITUTE + " applied=false");
            assertThat(logs.list).allMatch(event -> event.getLevel() == Level.WARN);
        } finally {
            ReflectionTestUtils.setField(staffAddresses, "clock", clock);
            logger.detachAppender(logs);
            logger.setLevel(before);
        }
    }
}
