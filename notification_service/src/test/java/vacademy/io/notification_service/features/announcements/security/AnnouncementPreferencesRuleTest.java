package vacademy.io.notification_service.features.announcements.security;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;
import vacademy.io.notification_service.features.announcements.client.AuthServiceClient;
import vacademy.io.notification_service.features.announcements.controller.UserAnnouncementPreferenceController;
import vacademy.io.notification_service.features.announcements.exception.NotificationGlobalExceptionHandler;
import vacademy.io.notification_service.features.announcements.service.UserAnnouncementPreferenceService;

import java.io.InputStream;
import java.util.List;
import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/**
 * Reading and changing the message preferences of a person, through the controller, for each value
 * of {@code announcement.preferences.mode}: the answer, whether the request reaches the service
 * that reads and stores them, and the line. {@code jane.doe} is the account {@code jane-1} in
 * {@code inst-1} and nobody in {@code inst-2}.
 */
class AnnouncementPreferencesRuleTest {

    private static final String INSTITUTE = "inst-1";
    private static final String OTHER = "inst-2";
    private static final String USERNAME = "jane.doe";
    private static final String ROUTE = "/notification-service/public/v1/user-announcement-preferences/" + USERNAME;

    /** Someone who asks: {@code person} is null without a sign-in, {@code clientId} the header they send. */
    private record Caller(String who, CustomUserDetails person, String clientId) {
    }

    private static final Caller SIGNED_OUT = new Caller("signed out", null, INSTITUTE);
    private static final Caller THEMSELF = new Caller("the person", person("jane-1", "STUDENT"), INSTITUTE);
    private static final Caller STAFF = new Caller("a teacher", person("teacher-1", "TEACHER"), INSTITUTE);

    /** The person, whichever institute their sign-in names. */
    private static final List<Caller> THE_PERSON = List.of(THEMSELF,
            new Caller("the person, signed in for another institute", person("jane-1", "STUDENT"), OTHER),
            new Caller("the person, naming no institute", person("jane-1"), null));

    private static final List<Caller> STAFF_OF_THE_INSTITUTE = List.of(STAFF,
            new Caller("an ADMIN", person("admin-1", "ADMIN"), INSTITUTE),
            new Caller("a role of the institute's own", person("ops-1", "Operations"), INSTITUTE),
            new Caller("a teacher who also learns", person("teacher-2", "STUDENT", "TEACHER"), INSTITUTE));

    private static final List<Caller> OTHER_PEOPLE = List.of(
            new Caller("another learner", person("john-1", "STUDENT"), INSTITUTE),
            new Caller("a parent", person("parent-1", "PARENT"), INSTITUTE),
            new Caller("a person with no role there", person("visitor-1"), INSTITUTE),
            new Caller("an ADMIN signed in for another institute", person("admin-2", "ADMIN"), OTHER),
            new Caller("an ADMIN who names no institute", person("admin-2", "ADMIN"), null));

    private AuthServiceClient accounts;
    private UserAnnouncementPreferenceService service;
    private Logger logger;
    private ListAppender<ILoggingEvent> written;

    @BeforeEach
    void listen() {
        logger = (Logger) LoggerFactory.getLogger(AnnouncementPreferencesRule.class);
        logger.setLevel(Level.INFO);
        written = new ListAppender<>();
        written.start();
        logger.addAppender(written);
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

    private static User account(String userId) {
        User user = new User();
        user.setId(userId);
        return user;
    }

    private static MockHttpServletRequestBuilder read(String instituteId) {
        return get(ROUTE).queryParam("instituteId", instituteId);
    }

    private static MockHttpServletRequestBuilder change(String instituteId) {
        return put(ROUTE).queryParam("instituteId", instituteId).contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"jane.doe\",\"preferences\":{\"whatsappUnsubscribed\":true}}");
    }

    private void fresh() {
        accounts = mock(AuthServiceClient.class);
        service = mock(UserAnnouncementPreferenceService.class);
        when(accounts.getUserByUsername(USERNAME, INSTITUTE)).thenReturn(account("jane-1"));
        written.list.clear();
    }

    /** {@code request} of {@code caller}, to a controller and a rule in {@code mode}. */
    private MockHttpServletResponse send(String mode, Caller caller, MockHttpServletRequestBuilder request) throws Exception {
        MockMvc routes = MockMvcBuilders.standaloneSetup(new UserAnnouncementPreferenceController(service,
                        new AnnouncementPreferencesRule(mode, accounts)))
                .setControllerAdvice(new NotificationGlobalExceptionHandler())
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                .build();
        // Without a sign-in Spring Security puts an anonymous caller there, whose principal is a text.
        SecurityContextHolder.getContext().setAuthentication(caller.person() == null
                ? new AnonymousAuthenticationToken("key", "anonymousUser", AuthorityUtils.createAuthorityList("ROLE_ANONYMOUS"))
                : new UsernamePasswordAuthenticationToken(caller.person(), null, caller.person().getAuthorities()));
        return routes.perform(caller.clientId() == null ? request : request.header("clientId", caller.clientId()))
                .andReturn().getResponse();
    }

    private void reachedTheService(String action, String instituteId) {
        if ("read".equals(action)) {
            verify(service).getPreferences(USERNAME, instituteId);
        } else {
            verify(service).updatePreferences(eq(USERNAME), eq(instituteId), any());
        }
    }

    private List<String> lines(Level level) {
        return written.list.stream().filter(event -> event.getLevel() == level)
                .map(ILoggingEvent::getFormattedMessage).toList();
    }

    private static MockHttpServletRequestBuilder request(String action, String instituteId) {
        return "read".equals(action) ? read(instituteId) : change(instituteId);
    }

    private void expectAnswered(Caller caller) throws Exception {
        for (String action : List.of("read", "change")) {
            for (String mode : List.of("enforce", "log", "off")) {
                String what = caller.who() + ", " + action + ", " + mode;
                fresh();
                assertThat(send(mode, caller, request(action, INSTITUTE)).getStatus()).as(what).isEqualTo(200);
                reachedTheService(action, INSTITUTE);
                assertThat(lines(Level.WARN)).as(what).isEmpty();
            }
        }
    }

    private void expectRefused(Caller caller, String instituteId) throws Exception {
        String signedIn = caller.person() == null ? "no" : "yes";
        for (String action : List.of("read", "change")) {
            String what = caller.who() + ", " + action;
            String line = "ANNOUNCEMENT_PREFERENCES_WOULD_REFUSE action=" + action + " institute=" + instituteId
                    + " signed_in=" + signedIn + " mode=";

            fresh();
            MockHttpServletResponse refused = send("enforce", caller, request(action, instituteId));
            assertThat(refused.getStatus()).as(what).isEqualTo(403);
            assertThat(refused.getContentAsString()).as(what).contains("\"code\":\"SELF_OR_STAFF_REQUIRED\"")
                    .doesNotContain(USERNAME);
            verifyNoInteractions(service);
            assertThat(lines(Level.WARN)).as(what).containsExactly(line + "enforce");

            fresh();
            assertThat(send("log", caller, request(action, instituteId)).getStatus()).as(what).isEqualTo(200);
            reachedTheService(action, instituteId);
            assertThat(lines(Level.WARN)).as(what).containsExactly(line + "log");

            fresh();
            assertThat(send("off", caller, request(action, instituteId)).getStatus()).as(what).isEqualTo(200);
            reachedTheService(action, instituteId);
            assertThat(lines(Level.WARN)).as(what).isEmpty();
            verifyNoInteractions(accounts);
        }
    }

    @Test
    void thePersonIsAnswered() throws Exception {
        for (Caller caller : THE_PERSON) {
            expectAnswered(caller);
        }
    }

    @Test
    void staffOfTheInstituteAreAnsweredWithoutALookup() throws Exception {
        for (Caller caller : STAFF_OF_THE_INSTITUTE) {
            expectAnswered(caller);
            verifyNoInteractions(accounts);
            fresh();
            send("enforce", caller, read(INSTITUTE));
            verifyNoInteractions(accounts);
        }
    }

    @Test
    void aPlatformSuperAdminIsAnswered() throws Exception {
        // The allowlist is read from the environment of the service, which a unit test cannot set.
        try (MockedStatic<SuperAdminAuthUtil> allowlist = mockStatic(SuperAdminAuthUtil.class)) {
            allowlist.when(() -> SuperAdminAuthUtil.isSuperAdminUserId("support-1")).thenReturn(true);
            expectAnswered(new Caller("a platform super admin", person("support-1"), null));
        }
        expectRefused(new Caller("the same account off the allowlist", person("support-1"), null), INSTITUTE);
    }

    @Test
    void everyOtherPersonIsRefused() throws Exception {
        for (Caller caller : OTHER_PEOPLE) {
            expectRefused(caller, INSTITUTE);
        }
    }

    @Test
    void aCallerWithoutASignInIsRefusedWithoutALookup() throws Exception {
        expectRefused(SIGNED_OUT, INSTITUTE);
        fresh();
        send("enforce", SIGNED_OUT, read(INSTITUTE));
        verifyNoInteractions(accounts);
    }

    @Test
    void aUsernameThatIsNobodyInTheInstituteIsNoOnesOwn() throws Exception {
        expectRefused(THEMSELF, OTHER);
        expectRefused(new Caller("a teacher of another institute", person("teacher-1", "TEACHER"), INSTITUTE), OTHER);
    }

    @Test
    void aCheckThatFailsStopsTheRequestInEnforceOnly() throws Exception {
        fresh();
        when(accounts.getUserByUsername(anyString(), anyString()))
                .thenThrow(new IllegalStateException("could not look up jane.doe"));
        assertThat(send("log", THEMSELF, change(INSTITUTE)).getStatus()).isEqualTo(200);
        reachedTheService("change", INSTITUTE);
        assertThat(lines(Level.WARN)).containsExactly(
                "ANNOUNCEMENT_PREFERENCES_NOT_CHECKED action=change institute=inst-1 error=IllegalStateException mode=log");

        fresh();
        when(accounts.getUserByUsername(anyString(), anyString()))
                .thenThrow(new IllegalStateException("could not look up jane.doe"));
        assertThat(send("enforce", THEMSELF, change(INSTITUTE)).getStatus()).isEqualTo(500);
        verifyNoInteractions(service);
    }

    @Test
    void theLinesCarryNoTextOfTheRequest() throws Exception {
        fresh();
        send("log", SIGNED_OUT, read("inst-1\nmode=off jane.doe"));
        assertThat(lines(Level.WARN)).containsExactly(
                "ANNOUNCEMENT_PREFERENCES_WOULD_REFUSE action=read institute=invalid signed_in=no mode=log");

        fresh();
        when(accounts.getUserByUsername(anyString(), anyString())).thenThrow(new IllegalStateException("jane.doe"));
        send("log", THEMSELF, read("inst-1\nmode=off jane.doe"));
        assertThat(lines(Level.WARN)).containsExactly("ANNOUNCEMENT_PREFERENCES_NOT_CHECKED action=read"
                + " institute=invalid error=IllegalStateException mode=log");
    }

    @Test
    void theModeIsNamedOnceAtStartupAndIsLogUnlessTheDeploymentSaysSo() throws Exception {
        for (String mode : new String[]{"off", "enforce", "log", "", null, "on"}) {
            fresh();
            send(mode, SIGNED_OUT, read(INSTITUTE));
            String inForce = "off".equals(mode) || "enforce".equals(mode) ? mode : "log";
            assertThat(lines(Level.INFO)).containsExactly(
                    "Message preferences of a person, for the person and staff: announcement.preferences.mode=" + inForce + ".");
            assertThat(lines(Level.WARN)).hasSize("off".equals(mode) ? 0 : 1);
        }

        Properties properties = new Properties();
        try (InputStream in = getClass().getResourceAsStream("/application.properties")) {
            properties.load(in);
        }
        assertThat(properties.getProperty(AnnouncementPreferencesRule.PROPERTY))
                .isEqualTo("${ANNOUNCEMENT_PREFERENCES_MODE:log}");
        assertThat(AnnouncementPreferencesRule.class.getConstructors()[0].getParameters()[0].getAnnotation(Value.class)
                .value()).isEqualTo("${announcement.preferences.mode:log}");
    }
}
