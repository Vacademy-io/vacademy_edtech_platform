package vacademy.io.notification_service.features.announcements.security;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.notification_service.features.announcements.controller.AnnouncementController;
import vacademy.io.notification_service.features.announcements.dto.InstituteAnnouncementSettingsResponse;
import vacademy.io.notification_service.features.announcements.entity.Announcement;
import vacademy.io.notification_service.features.announcements.enums.AnnouncementStatus;
import vacademy.io.notification_service.features.announcements.exception.NotificationGlobalExceptionHandler;
import vacademy.io.notification_service.features.announcements.repository.AnnouncementRepository;
import vacademy.io.notification_service.features.announcements.repository.RecipientMessageRepository;
import vacademy.io.notification_service.features.announcements.service.AnnouncementDeliveryService;
import vacademy.io.notification_service.features.announcements.service.AnnouncementService;
import vacademy.io.notification_service.features.announcements.service.EmailConfigurationService;
import vacademy.io.notification_service.features.announcements.service.InstituteAnnouncementSettingsService;

import java.io.InputStream;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/**
 * The three routes that lead to a status of an announcement (status, deliver, edit), through the
 * controller, for each value of {@code announcement.status.mode}: the answer, whether the request
 * reaches the service that stores it, and the line.
 */
class AnnouncementStatusRuleTest {

    private static final String INSTITUTE = "inst-1";
    private static final String ID = "ann-1";
    private static final String ROUTE = "/notification-service/v1/announcements/" + ID;
    private static final CustomUserDetails STAFF = person("staff-1", "TEACHER");
    private static final CustomUserDetails ADMIN = person("admin-1", "ADMIN");
    private static final String IMMEDIATE = "{\"scheduleType\":\"IMMEDIATE\"}";
    private static final String LATER = "{\"scheduleType\":\"ONE_TIME\",\"startDate\":\"2999-01-01T10:00:00\"}";

    /** Switching off, for an announcement that does not await approval and was not rejected. */
    private static final Set<String> SWITCHING_OFF = Set.of(
            "ACTIVE>INACTIVE", "ACTIVE>EXPIRED", "SCHEDULED>INACTIVE", "SCHEDULED>EXPIRED",
            "DRAFT>INACTIVE", "DRAFT>EXPIRED", "INACTIVE>EXPIRED", "EXPIRED>INACTIVE");

    private AnnouncementRepository announcements;
    private RecipientMessageRepository recipientMessages;
    private InstituteAnnouncementSettingsService settings;
    private AnnouncementService service;
    private Logger logger;
    private ListAppender<ILoggingEvent> written;

    @BeforeEach
    void listen() {
        logger = (Logger) LoggerFactory.getLogger(AnnouncementStatusRule.class);
        logger.setLevel(Level.INFO);
        written = new ListAppender<>();
        written.start();
        logger.addAppender(written);
        announcement(AnnouncementStatus.SCHEDULED, false, false);
    }

    @AfterEach
    void stopListening() {
        logger.detachAppender(written);
        logger.setLevel(null);
        SecurityContextHolder.clearContext();
    }

    private static CustomUserDetails person(String userId, String... roles) {
        UserServiceDTO dto = new UserServiceDTO();
        dto.setUserId(userId);
        dto.setUsername(userId + "@example.com");
        dto.setAuthorities(List.of(roles));
        return new CustomUserDetails(dto);
    }

    /** The stored announcement and whether its institute asks for approval; no request was made for it yet. */
    private void announcement(AnnouncementStatus status, boolean delivered, boolean approvalAskedFor) {
        announcements = mock(AnnouncementRepository.class);
        recipientMessages = mock(RecipientMessageRepository.class);
        settings = mock(InstituteAnnouncementSettingsService.class);
        service = mock(AnnouncementService.class);

        Announcement stored = new Announcement();
        stored.setId(ID);
        stored.setInstituteId(INSTITUTE);
        stored.setTitle("Sports day");
        stored.setStatus(status);
        when(announcements.findById(ID)).thenReturn(Optional.of(stored));
        when(recipientMessages.existsByAnnouncementId(ID)).thenReturn(delivered);

        var general = new InstituteAnnouncementSettingsResponse.GeneralSettings();
        general.setAnnouncementApprovalRequired(approvalAskedFor);
        var ofTheInstitute = new InstituteAnnouncementSettingsResponse.AnnouncementSettings();
        ofTheInstitute.setGeneral(general);
        var answer = new InstituteAnnouncementSettingsResponse();
        answer.setSettings(ofTheInstitute);
        when(settings.getSettingsByInstituteId(INSTITUTE)).thenReturn(answer);
        written.list.clear();
    }

    private MockHttpServletResponse send(String mode, CustomUserDetails caller, MockHttpServletRequestBuilder request)
            throws Exception {
        AnnouncementAccessGuard guard = new AnnouncementAccessGuard(announcements);
        AnnouncementStatusRule rule = new AnnouncementStatusRule(mode, guard, announcements, recipientMessages, settings);
        MockMvc routes = MockMvcBuilders.standaloneSetup(new AnnouncementController(service,
                        mock(EmailConfigurationService.class), mock(AnnouncementDeliveryService.class), guard, rule))
                .setControllerAdvice(new NotificationGlobalExceptionHandler())
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                .build();
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(caller, null, caller.getAuthorities()));
        return routes.perform(request).andReturn().getResponse();
    }

    private static MockHttpServletRequestBuilder statusRequest(String body) {
        return put(ROUTE + "/status").header("clientId", INSTITUTE).contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private static MockHttpServletRequestBuilder statusTo(String status) {
        return statusRequest("{\"status\":\"" + status + "\"}");
    }

    private static MockHttpServletRequestBuilder deliver() {
        return post(ROUTE + "/deliver").header("clientId", INSTITUTE);
    }

    private static MockHttpServletRequestBuilder edit(String scheduling) {
        return put(ROUTE).header("clientId", INSTITUTE).contentType(MediaType.APPLICATION_JSON).content("""
                {"title":"Sports day","content":{"type":"text","content":"Come along"},"instituteId":"inst-1",
                 "createdBy":"staff-1","createdByRole":"ADMIN","timezone":"UTC",
                 "recipients":[{"recipientType":"ROLE","recipientId":"STUDENT"}],
                 "modes":[{"modeType":"SYSTEM_ALERT","settings":{}}],"scheduling":%s}
                """.formatted(scheduling));
    }

    private List<String> lines(Level level) {
        return written.list.stream().filter(event -> event.getLevel() == level)
                .map(ILoggingEvent::getFormattedMessage).toList();
    }

    private static String line(String from, String to, String mode) {
        return "ANNOUNCEMENT_STATUS_WOULD_REFUSE user=staff-1 institute=inst-1 announcement=ann-1 from=" + from
                + " to=" + to + " mode=" + mode;
    }

    /** One request in every mode: refused in enforce only, and always with the line, off excepted. */
    private void expectForAnAdmin(String what, AnnouncementStatus from, boolean delivered, boolean approval,
                                  MockHttpServletRequestBuilder request, String to, Reached reached) throws Exception {
        announcement(from, delivered, approval);
        MockHttpServletResponse refused = send("enforce", STAFF, request);
        assertThat(refused.getStatus()).as(what).isEqualTo(403);
        assertThat(refused.getContentAsString()).as(what).contains("\"code\":\"ADMIN_REQUIRED\"");
        verifyNoInteractions(service);
        assertThat(lines(Level.WARN)).as(what).containsExactly(line(from.name(), to, "enforce"));

        announcement(from, delivered, approval);
        assertThat(send("log", STAFF, request).getStatus()).as(what).isEqualTo(200);
        reached.check();
        assertThat(lines(Level.WARN)).as(what).containsExactly(line(from.name(), to, "log"));

        announcement(from, delivered, approval);
        assertThat(send("off", STAFF, request).getStatus()).as(what).isEqualTo(200);
        reached.check();
        assertThat(lines(Level.WARN)).as(what).isEmpty();
        verifyNoInteractions(recipientMessages, settings);

        announcement(from, delivered, approval);
        assertThat(send("enforce", ADMIN, request).getStatus()).as(what + ", by an ADMIN").isEqualTo(200);
        reached.check();
        assertThat(lines(Level.WARN)).as(what + ", by an ADMIN").isEmpty();
    }

    private void expectForStaff(String what, AnnouncementStatus from, boolean delivered, boolean approval,
                                MockHttpServletRequestBuilder request, Reached reached) throws Exception {
        announcement(from, delivered, approval);
        assertThat(send("enforce", STAFF, request).getStatus()).as(what).isEqualTo(200);
        reached.check();
        assertThat(lines(Level.WARN)).as(what).isEmpty();
    }

    private interface Reached {
        void check();
    }

    // --- PUT /{id}/status ---

    @Test
    void staffSwitchOffAndOnAgainAndEveryOtherChangeIsForAnAdmin() throws Exception {
        for (AnnouncementStatus from : AnnouncementStatus.values()) {
            for (AnnouncementStatus to : AnnouncementStatus.values()) {
                for (boolean delivered : new boolean[]{true, false}) {
                    String change = from + ">" + to;
                    String what = change + (delivered ? ", delivered before" : ", never delivered");
                    boolean onAgain = change.equals("INACTIVE>ACTIVE") && delivered;
                    Reached stored = () -> verify(service).updateAnnouncementStatus(ID, to);
                    if (from == to || SWITCHING_OFF.contains(change) || onAgain) {
                        expectForStaff(what, from, delivered, true, statusTo(to.name()), stored);
                    } else {
                        // Whether the institute asks for approval makes no difference on this route.
                        expectForAnAdmin(what, from, delivered, false, statusTo(to.name()), to.name(), stored);
                    }
                }
            }
        }
    }

    @Test
    void aStatusThatCannotBeReadIsABadRequestInEveryMode() throws Exception {
        for (String mode : List.of("off", "log", "enforce")) {
            announcement(AnnouncementStatus.PENDING_APPROVAL, false, true);
            assertThat(send(mode, STAFF, statusTo("PUBLISHED")).getStatus()).as(mode).isEqualTo(400);
            assertThat(send(mode, STAFF, statusRequest("{}")).getStatus()).as(mode).isEqualTo(400);
            verifyNoInteractions(service);
            assertThat(lines(Level.WARN)).as(mode).isEmpty();
        }
    }

    // --- POST /{id}/deliver ---

    @Test
    void whereApprovalIsAskedForStaffSendOnlyWhatIsScheduledOrWasDelivered() throws Exception {
        Reached sent = () -> verify(service).processAnnouncementDelivery(ID);
        for (AnnouncementStatus from : AnnouncementStatus.values()) {
            for (boolean delivered : new boolean[]{true, false}) {
                String what = "deliver " + from + (delivered ? ", delivered before" : ", never delivered");
                boolean wouldSend = Set.of("DRAFT", "INACTIVE", "EXPIRED").contains(from.name());
                if (wouldSend && !delivered) {
                    expectForAnAdmin(what, from, false, true, deliver(), "ACTIVE", sent);
                } else {
                    expectForStaff(what, from, delivered, true, deliver(), sent);
                }
                expectForStaff(what + ", no approval asked for", from, delivered, false, deliver(), sent);
            }
        }
    }

    @Test
    void settingsThatSayNothingAskForNoApproval() throws Exception {
        var nothing = new InstituteAnnouncementSettingsResponse();
        var noGeneralPart = new InstituteAnnouncementSettingsResponse();
        noGeneralPart.setSettings(new InstituteAnnouncementSettingsResponse.AnnouncementSettings());
        var noAnswer = new InstituteAnnouncementSettingsResponse();
        noAnswer.setSettings(new InstituteAnnouncementSettingsResponse.AnnouncementSettings());
        noAnswer.getSettings().setGeneral(new InstituteAnnouncementSettingsResponse.GeneralSettings());

        for (var answer : Arrays.asList(null, nothing, noGeneralPart, noAnswer)) {
            announcement(AnnouncementStatus.DRAFT, false, true);
            when(settings.getSettingsByInstituteId(INSTITUTE)).thenReturn(answer);
            assertThat(send("enforce", STAFF, deliver()).getStatus()).isEqualTo(200);
            verify(service).processAnnouncementDelivery(ID);
            assertThat(lines(Level.WARN)).isEmpty();
        }
    }

    // --- PUT /{id} ---

    @Test
    void whereApprovalIsAskedForStaffEditOnlyWhatStillAwaitsIt() throws Exception {
        Reached stored = () -> verify(service).updateAnnouncement(any(), any(), anyBoolean());
        for (AnnouncementStatus from : AnnouncementStatus.values()) {
            String what = "edit " + from;
            if (from == AnnouncementStatus.SCHEDULED || from == AnnouncementStatus.DRAFT) {
                expectForAnAdmin(what + ", to send now", from, false, true, edit(IMMEDIATE), "ACTIVE", stored);
                expectForAnAdmin(what + ", to send later", from, false, true, edit(LATER), "SCHEDULED", stored);
                expectForAnAdmin(what + ", schedule untouched", from, false, true, edit("null"), from.name(), stored);
            } else {
                expectForStaff(what, from, false, true, edit(LATER), stored);
            }
            expectForStaff(what + ", no approval asked for", from, false, false, edit(IMMEDIATE), stored);
        }
    }

    // --- the check itself ---

    @Test
    void aCheckThatFailsStopsTheRequestInEnforceOnly() throws Exception {
        RuntimeException unavailable = new IllegalStateException("could not read staff-1@example.com");

        announcement(AnnouncementStatus.INACTIVE, true, true);
        when(recipientMessages.existsByAnnouncementId(anyString())).thenThrow(unavailable);
        assertThat(send("log", STAFF, statusTo("ACTIVE")).getStatus()).isEqualTo(200);
        verify(service).updateAnnouncementStatus(ID, AnnouncementStatus.ACTIVE);
        assertThat(lines(Level.WARN)).containsExactly(
                "ANNOUNCEMENT_STATUS_NOT_CHECKED announcement=ann-1 error=IllegalStateException mode=log");

        announcement(AnnouncementStatus.INACTIVE, true, true);
        when(recipientMessages.existsByAnnouncementId(anyString())).thenThrow(unavailable);
        assertThat(send("enforce", STAFF, statusTo("ACTIVE")).getStatus()).isEqualTo(400);
        verify(service, never()).updateAnnouncementStatus(any(), any());

        for (MockHttpServletRequestBuilder request : List.of(edit(LATER), deliver())) {
            announcement(AnnouncementStatus.DRAFT, false, true);
            when(settings.getSettingsByInstituteId(anyString())).thenThrow(unavailable);
            assertThat(send("log", STAFF, request).getStatus()).isEqualTo(200);
            assertThat(lines(Level.WARN)).containsExactly(
                    "ANNOUNCEMENT_STATUS_NOT_CHECKED announcement=ann-1 error=IllegalStateException mode=log");

            announcement(AnnouncementStatus.DRAFT, false, true);
            when(settings.getSettingsByInstituteId(anyString())).thenThrow(unavailable);
            assertThat(send("enforce", STAFF, request).getStatus()).isEqualTo(500);
            verifyNoInteractions(service);
        }
    }

    @Test
    void theLinesWriteAnIdOnlyIfItLooksLikeOne() throws Exception {
        CustomUserDetails caller = person("staff 1", "TEACHER");
        MockHttpServletRequestBuilder request = put("/notification-service/v1/announcements/{id}/status", "ann 1")
                .header("clientId", "inst 1").contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"active\"}");

        announcementWithOddIds(AnnouncementStatus.REJECTED);
        assertThat(send("log", caller, request).getStatus()).isEqualTo(200);
        assertThat(lines(Level.WARN)).containsExactly("ANNOUNCEMENT_STATUS_WOULD_REFUSE user=invalid"
                + " institute=invalid announcement=invalid from=REJECTED to=ACTIVE mode=log");

        announcementWithOddIds(AnnouncementStatus.INACTIVE);
        when(recipientMessages.existsByAnnouncementId(anyString())).thenThrow(new IllegalStateException("ann 1"));
        assertThat(send("log", caller, request).getStatus()).isEqualTo(200);
        assertThat(lines(Level.WARN)).containsExactly(
                "ANNOUNCEMENT_STATUS_NOT_CHECKED announcement=invalid error=IllegalStateException mode=log");
    }

    private void announcementWithOddIds(AnnouncementStatus status) {
        announcement(status, false, false);
        Announcement stored = announcements.findById(ID).orElseThrow();
        stored.setId("ann 1");
        stored.setInstituteId("inst 1");
        when(announcements.findById("ann 1")).thenReturn(Optional.of(stored));
    }

    // --- the switch ---

    @Test
    void theModeIsNamedOnceAtStartupAndIsLogUnlessTheDeploymentSaysSo() throws Exception {
        for (String mode : new String[]{"off", "enforce", "log", "", null, "on"}) {
            announcement(AnnouncementStatus.PENDING_APPROVAL, false, true);
            send(mode, STAFF, statusTo("ACTIVE"));
            String inForce = "off".equals(mode) || "enforce".equals(mode) ? mode : "log";
            assertThat(lines(Level.INFO)).containsExactly(
                    "Status of an announcement, staff who are not an ADMIN: announcement.status.mode=" + inForce + ".");
            assertThat(lines(Level.WARN)).isEqualTo("off".equals(mode) ? List.of()
                    : List.of(line("PENDING_APPROVAL", "ACTIVE", inForce)));
        }

        Properties properties = new Properties();
        try (InputStream in = getClass().getResourceAsStream("/application.properties")) {
            properties.load(in);
        }
        assertThat(properties.getProperty(AnnouncementStatusRule.PROPERTY)).isEqualTo("${ANNOUNCEMENT_STATUS_MODE:log}");
        assertThat(AnnouncementStatusRule.class.getConstructors()[0].getParameters()[0].getAnnotation(Value.class).value())
                .isEqualTo("${announcement.status.mode:log}");
    }

    @Test
    void aValueThatCannotBeReadIsLog() {
        for (String off : List.of("off", "OFF", " Off ")) {
            assertThat(AnnouncementRuleMode.parse(off)).as(off).isEqualTo(AnnouncementRuleMode.OFF);
        }
        for (String enforce : List.of("enforce", "ENFORCE", "\tEnforce\n")) {
            assertThat(AnnouncementRuleMode.parse(enforce)).as(enforce).isEqualTo(AnnouncementRuleMode.ENFORCE);
        }
        for (String log : new String[]{"log", "LOG", null, "", " ", "true", "false", "enforced", "0",
                "${ANNOUNCEMENT_STATUS_MODE}"}) {
            assertThat(AnnouncementRuleMode.parse(log)).as(String.valueOf(log)).isEqualTo(AnnouncementRuleMode.LOG);
        }
    }
}
