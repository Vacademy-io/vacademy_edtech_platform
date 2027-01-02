package vacademy.io.assessment_service.features.learner_assessment.scope;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.io.support.ResourcePropertySource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import vacademy.io.assessment_service.core.security.InstituteRoleLookup;
import vacademy.io.assessment_service.features.assessment.dto.admin_get_dto.StudentReportFilter;
import vacademy.io.assessment_service.features.assessment_folder.dto.LearnerFolderListRequest;

import java.io.InputStream;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static vacademy.io.assessment_service.features.learner_assessment.scope.ScopeFixtures.A;
import static vacademy.io.assessment_service.features.learner_assessment.scope.ScopeFixtures.user;

/**
 * The four rules built by Spring from the service's own application.properties: without a setting
 * of the deployment each is in log mode, and each follows its own environment variable.
 */
class ScopeSwitchDefaultsTest {

    /** property, environment variable, the rule that reads it. */
    private static final Object[][] SWITCHES = {
            {"assessment.participant-status-own.mode", "ASSESSMENT_PARTICIPANT_STATUS_OWN_MODE", ParticipantStatusOwn.class},
            {"assessment.learner-folder-scope.mode", "ASSESSMENT_LEARNER_FOLDER_SCOPE_MODE", LearnerFolderScope.class},
            {"assessment.report-list-filter.mode", "ASSESSMENT_REPORT_LIST_FILTER_MODE", LearnerReportListFilter.class},
            {"assessment.reattempt-request-participant.mode", "ASSESSMENT_REATTEMPT_REQUEST_PARTICIPANT_MODE", ReattemptRequestParticipant.class},
    };

    private ScopeFixtures.Lines lines;

    @BeforeEach
    void captureLines() {
        lines = new ScopeFixtures.Lines(ScopeMode.class.getPackageName());
    }

    @AfterEach
    void releaseLines() {
        lines.close();
    }

    /** The rules as the service builds them, with the deployment's variables in front of the file. */
    private static AnnotationConfigApplicationContext service(Map<String, Object> deployment) throws Exception {
        AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext();
        context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("deployment", deployment));
        context.getEnvironment().getPropertySources().addLast(new ResourcePropertySource("classpath:application.properties"));
        context.registerBean(NamedParameterJdbcTemplate.class, () -> mock(NamedParameterJdbcTemplate.class));
        context.registerBean(InstituteRoleLookup.class, () -> mock(InstituteRoleLookup.class));
        context.register(ScopeLines.class, ScopeReads.class, StaffOfInstitute.class, ParticipantStatusOwn.class,
                LearnerFolderScope.class, LearnerReportListFilter.class, ReattemptRequestParticipant.class);
        context.refresh();
        return context;
    }

    private static Map<String, Object> everySwitch(String value) {
        Map<String, Object> deployment = new HashMap<>();
        for (Object[] one : SWITCHES) {
            deployment.put((String) one[1], value);
        }
        return deployment;
    }

    @Test
    void withoutASettingEveryRuleIsInLogMode() throws Exception {
        for (Object[] one : SWITCHES) {
            assertThat(System.getenv((String) one[1])).as("%s is not set where the tests run", one[1]).isNull();
        }
        try (AnnotationConfigApplicationContext context = service(Map.of())) {
            assertThat(lines.all()).containsExactlyInAnyOrder(
                    "assessment.participant-status-own.mode=log",
                    "assessment.learner-folder-scope.mode=log",
                    "assessment.report-list-filter.mode=log",
                    "assessment.reattempt-request-participant.mode=log");
            // Log mode answers as sent.
            assertThat(context.getBean(ParticipantStatusOwn.class).userToAnswerAbout(user("u-1", "STUDENT"), A, "test-1", "u-2"))
                    .isEqualTo("u-2");
        }
    }

    @Test
    void everyRuleFollowsItsEnvironmentVariable() throws Exception {
        for (String value : List.of("enforce", "off", "log")) {
            lines.clear();
            try (AnnotationConfigApplicationContext context = service(everySwitch(value))) {
                assertThat(lines.all()).containsExactlyInAnyOrder(
                        "assessment.participant-status-own.mode=" + value,
                        "assessment.learner-folder-scope.mode=" + value,
                        "assessment.report-list-filter.mode=" + value,
                        "assessment.reattempt-request-participant.mode=" + value);
            }
        }
    }

    @Test
    void enforceFromTheEnvironmentIsEnforcedByTheRules() throws Exception {
        try (AnnotationConfigApplicationContext context = service(everySwitch("enforce"))) {
            assertThat(context.getBean(ParticipantStatusOwn.class).userToAnswerAbout(user("u-1", "STUDENT"), A, "test-1", "u-2"))
                    .isEqualTo("u-1");

            LearnerFolderListRequest folders = new LearnerFolderListRequest();
            folders.setUserIds(List.of("u-2"));
            context.getBean(LearnerFolderScope.class).apply(user("u-1", "STUDENT"), A, folders);
            assertThat(folders.getUserIds()).containsExactly("u-1");

            StudentReportFilter reports = new StudentReportFilter();
            reports.setStatus(List.of("PENDING"));
            context.getBean(LearnerReportListFilter.class).apply(user("u-1", "STUDENT"), A, A, reports);
            assertThat(reports.getStatus()).containsExactly("ENDED");
            assertThat(reports.getReleaseResultStatus()).containsExactly("RELEASED", "PENDING");
        }
    }

    @Test
    void oneVariableMovesOneRule() throws Exception {
        for (Object[] moved : SWITCHES) {
            lines.clear();
            try (AnnotationConfigApplicationContext context = service(Map.of((String) moved[1], "enforce"))) {
                for (Object[] one : SWITCHES) {
                    assertThat(lines.all()).as("%s set", moved[1]).contains(one[0] + "=" + (one == moved ? "enforce" : "log"));
                }
                assertThat(lines.all()).hasSize(SWITCHES.length);
            }
        }
    }

    @Test
    void aValueThatIsNoneOfTheThreeWordsIsLog() throws Exception {
        try (AnnotationConfigApplicationContext context = service(everySwitch("yes"))) {
            for (Object[] one : SWITCHES) {
                assertThat(lines.all()).contains(one[0] + "=log (the value given is none of off, log, enforce)");
            }
        }
    }

    /** The file, the rule's annotation and the rule's own name of the property spell the same key. */
    @Test
    void theFileAndTheRulesNameTheSameProperties() throws Exception {
        Properties file = new Properties();
        try (InputStream in = getClass().getResourceAsStream("/application.properties")) {
            file.load(in);
        }
        for (Object[] one : SWITCHES) {
            Class<?> rule = (Class<?>) one[2];
            assertThat(file.getProperty((String) one[0])).as("%s in application.properties", one[0])
                    .isEqualTo("${" + one[1] + ":log}");
            Value value = rule.getConstructors()[0].getParameters()[0].getAnnotation(Value.class);
            assertThat(value.value()).isEqualTo("${" + one[0] + ":log}");
            assertThat(rule.getField("PROPERTY").get(null)).isEqualTo(one[0]);
        }
    }
}
