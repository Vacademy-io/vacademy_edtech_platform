package vacademy.io.admin_core_service.core.security;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.PropertiesPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;
import vacademy.io.common.exceptions.VacademyException;

import java.io.InputStream;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;

/**
 * {@link InstituteAccessValidator#guardNewPeople}: who may add a person. And
 * {@link InstituteAccessValidator#guardRolesOfNewPeople}: the role names it looks for, the line it
 * writes and the values of security.faculty-role-names.mode. The routes that call them are in
 * RolesOfNewPeopleRoutesTest.
 */
class InstituteAccessValidatorNewPeopleRolesTest {

    private static final String INSTITUTE = "inst-1";
    private static final String LINE = "FACULTY_ROLE_WOULD_REFUSE";
    private static final CustomUserDetails TEACHER = principal("teacher-1", "TEACHER");
    private static final CustomUserDetails ADMIN = principal("admin-1", "ADMIN");

    private final InstituteAccessValidator validator = new InstituteAccessValidator();
    private ListAppender<ILoggingEvent> logs;
    private Level levelBefore;

    @BeforeEach
    void setUp() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("clientId", INSTITUTE);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        Logger logger = (Logger) LoggerFactory.getLogger(InstituteAccessValidator.class);
        levelBefore = logger.getLevel();
        logger.setLevel(Level.TRACE);
        logs = new ListAppender<>();
        logs.start();
        logger.addAppender(logs);
    }

    @AfterEach
    void tearDown() {
        Logger logger = (Logger) LoggerFactory.getLogger(InstituteAccessValidator.class);
        logger.detachAppender(logs);
        logger.setLevel(levelBefore);
        RequestContextHolder.resetRequestAttributes();
    }

    private static CustomUserDetails principal(String userId, String... authorities) {
        UserServiceDTO dto = new UserServiceDTO();
        dto.setUserId(userId);
        dto.setUsername(userId);
        dto.setFullName("Test User");
        dto.setRootUser(true);
        dto.setAuthorities(List.of(authorities));
        return new CustomUserDetails(dto);
    }

    private InstituteAccessValidator in(String mode) {
        validator.setFacultyRoleNamesMode(mode);
        logs.list.clear();
        return validator;
    }

    private List<String> written() {
        return logs.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
    }

    @Test
    @DisplayName("a person is added by staff of the institute, in every mode; a refusal is one line, and adding nobody asks nothing")
    void whoMayAddAPerson() {
        UserDTO person = new UserDTO();
        person.setRoles(List.of("TEACHER"));
        CustomUserDetails learner = principal("learner-1", "STUDENT");
        for (String mode : List.of("off", "log", "enforce")) {
            assertDoesNotThrow(() -> in(mode).guardNewPeople(TEACHER, INSTITUTE, List.of(person)));
            assertDoesNotThrow(() -> in(mode).guardNewPeople(learner, INSTITUTE, null));
            assertDoesNotThrow(() -> in(mode).guardNewPeople(learner, INSTITUTE, Arrays.asList(null, null)));
            assertEquals(List.of(), written());

            assertThrows(ForbiddenException.class, () -> in(mode).guardNewPeople(learner, INSTITUTE, Arrays.asList(person, null, person)));
            assertEquals(List.of("NEW_PEOPLE_REFUSED route=unknown user=learner-1 institute=inst-1 people=2"), written());
            assertEquals(Level.WARN, logs.list.get(0).getLevel());
            assertThrows(ForbiddenException.class, () -> in(mode).guardNewPeople(TEACHER, "inst-2", List.of(person)));
            assertEquals(List.of("NEW_PEOPLE_REFUSED route=unknown user=teacher-1 institute=inst-2 people=1"), written());
        }
    }

    @Test
    @DisplayName("ADMIN, HR_ADMIN and HR_MANAGER are looked for in any case and with padding, other names are not")
    void theNamesItLooksFor() {
        for (String name : List.of("ADMIN", "admin", " Admin ", "HR_ADMIN", "hr_admin", "HR_MANAGER ", "Hr_Manager")) {
            String word = name.trim().toUpperCase(Locale.ROOT);
            assertThrows(ForbiddenException.class,
                    () -> in("enforce").guardRolesOfNewPeople(TEACHER, INSTITUTE, List.of("TEACHER", name)), name);
            assertEquals(
                    List.of(LINE + " route=unknown user=teacher-1 institute=inst-1 role=" + word + " mode=enforce"),
                    written());
            assertDoesNotThrow(() -> in("enforce").guardRolesOfNewPeople(ADMIN, INSTITUTE, List.of(name)), name);
            assertEquals(List.of(), written());
        }
        for (String name : List.of("TEACHER", "EVALUATOR", "MENTOR", "STUDENT", "Front Desk", "HR", "ADMINISTRATOR",
                "CONTENT CREATOR", "")) {
            assertDoesNotThrow(() -> in("enforce").guardRolesOfNewPeople(TEACHER, INSTITUTE, List.of(name)), name);
            assertEquals(List.of(), written(), name);
        }
        assertDoesNotThrow(() -> in("enforce").guardRolesOfNewPeople(TEACHER, INSTITUTE, null));
        assertDoesNotThrow(() -> in("enforce").guardRolesOfNewPeople(TEACHER, INSTITUTE, List.of()));
        assertDoesNotThrow(() -> in("enforce").guardRolesOfNewPeople(TEACHER, INSTITUTE, Arrays.asList(null, "TEACHER")));
        assertEquals(List.of(), written());
    }

    @Test
    @DisplayName("one line names every such role of the request once, in fixed words, whatever the request wrote")
    void oneLinePerRequest() {
        in("log").guardRolesOfNewPeople(TEACHER, INSTITUTE,
                Arrays.asList("hr_manager", null, "HR_MANAGER", "TEACHER", " admin", "asha.rao@example.com"));
        assertEquals(List.of(LINE + " route=unknown user=teacher-1 institute=inst-1 role=ADMIN,HR_MANAGER mode=log"),
                written());
        assertEquals(Level.WARN, logs.list.get(0).getLevel());

        in("log").guardRolesOfNewPeople(principal("u 1\nx", "TEACHER"), "inst 1\r\n" + LINE, List.of("HR_ADMIN"));
        assertEquals(List.of(LINE + " route=unknown user=invalid institute=invalid role=HR_ADMIN mode=log"), written());
    }

    @Test
    @DisplayName("a request without a caller or an institute goes on in log mode and gets the reader's answer in enforce")
    void noCallerOrNoInstitute() {
        in("log").guardRolesOfNewPeople(null, INSTITUTE, List.of("ADMIN"));
        assertEquals(List.of(LINE + " route=unknown user=null institute=inst-1 role=ADMIN mode=log"), written());
        in("log").guardRolesOfNewPeople(ADMIN, " ", List.of("ADMIN"));
        assertEquals(List.of(LINE + " route=unknown user=admin-1 institute=invalid role=ADMIN mode=log"), written());

        assertThrows(VacademyException.class,
                () -> in("enforce").guardRolesOfNewPeople(null, INSTITUTE, List.of("ADMIN")));
        assertThrows(VacademyException.class, () -> in("enforce").guardRolesOfNewPeople(ADMIN, " ", List.of("ADMIN")));
    }

    @Test
    @DisplayName("off and enforce are read with padding and in any case, every other value is log; one line at startup names it")
    void theValuesOfTheSwitch() {
        for (String[] valueAndMode : new String[][] {{"off", "off"}, {" OFF ", "off"}, {"log", "log"},
                {"enforce", "enforce"}, {" Enforce", "enforce"}, {"true", "log"}, {"", "log"}, {null, "log"}}) {
            logs.list.clear();
            validator.setFacultyRoleNamesMode(valueAndMode[0]);
            assertEquals(List.of("security.faculty-role-names.mode=" + valueAndMode[1]), written());
            assertEquals(Level.INFO, logs.list.get(0).getLevel());

            logs.list.clear();
            if ("enforce".equals(valueAndMode[1])) {
                assertThrows(ForbiddenException.class,
                        () -> validator.guardRolesOfNewPeople(TEACHER, INSTITUTE, List.of("ADMIN")));
            } else {
                assertDoesNotThrow(() -> validator.guardRolesOfNewPeople(TEACHER, INSTITUTE, List.of("ADMIN")));
            }
            assertEquals("off".equals(valueAndMode[1]) ? 0 : 1, written().size(), valueAndMode[0]);
        }
    }

    /** The service as it starts: its property file, when there is one, under the deployment's environment. */
    private List<String> startupLines(boolean withPropertyFile, Map<String, Object> environment) throws Exception {
        logs.list.clear();
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
            // The machine the test runs on has no say.
            context.getEnvironment().getPropertySources().remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
            context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("deployment", environment));
            if (withPropertyFile) {
                Properties declared = new Properties();
                try (InputStream in = getClass().getResourceAsStream("/application.properties")) {
                    declared.load(in);
                }
                context.getEnvironment().getPropertySources()
                        .addLast(new PropertiesPropertySource("application", declared));
            }
            // What the validator is built from; it is not called here.
            context.getBeanFactory().registerSingleton("entityManagerFactory", mock(EntityManagerFactory.class));
            context.register(InstituteAccessValidator.class);
            context.refresh();
        }
        return written();
    }

    @Test
    @DisplayName("the switch is log unless the deployment sets SECURITY_FACULTY_ROLE_NAMES_MODE")
    void theSwitchIsLogUnlessTheDeploymentSaysSo() throws Exception {
        String line = "security.faculty-role-names.mode=";
        assertEquals(List.of(line + "log"), startupLines(true, Map.of()));
        assertEquals(List.of(line + "enforce"),
                startupLines(true, Map.of("SECURITY_FACULTY_ROLE_NAMES_MODE", "enforce")));
        assertEquals(List.of(line + "off"), startupLines(true, Map.of("SECURITY_FACULTY_ROLE_NAMES_MODE", "off")));
        assertEquals(List.of(line + "log"), startupLines(false, Map.of()));
        // An instance no context has set up is on log too.
        logs.list.clear();
        new InstituteAccessValidator().guardRolesOfNewPeople(TEACHER, INSTITUTE, List.of("ADMIN"));
        assertEquals(List.of(LINE + " route=unknown user=teacher-1 institute=inst-1 role=ADMIN mode=log"), written());
    }
}
