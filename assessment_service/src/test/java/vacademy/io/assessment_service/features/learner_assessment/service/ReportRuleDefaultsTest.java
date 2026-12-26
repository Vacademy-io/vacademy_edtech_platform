package vacademy.io.assessment_service.features.learner_assessment.service;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.support.ResourcePropertySource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.stereotype.Component;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.assessment_service.features.assessment.entity.Assessment;
import vacademy.io.assessment_service.features.assessment.manager.AssessmentLinkQuestionsManager;
import vacademy.io.assessment_service.features.assessment.service.aireport.ReportProfileService;

import java.io.InputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Parameter;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/**
 * The four switches of the learner report rules, as the service ships them: each property is in
 * application.properties with its environment variable and the default log, each rule reads its
 * own property, and setting a variable changes that rule and no other. The question list follows
 * the switch of the results before the end.
 */
class ReportRuleDefaultsTest {

    private record Switch(Class<?> rule, String property, String variable) {
    }

    private static final Switch[] SWITCHES = {
            new Switch(ResultBeforeEnd.class, "assessment.result-before-end.mode", "ASSESSMENT_RESULT_BEFORE_END_MODE"),
            new Switch(SurveyReportScope.class, "assessment.survey-report-scope.mode", "ASSESSMENT_SURVEY_REPORT_SCOPE_MODE"),
            new Switch(ReportInstitute.class, "assessment.report-institute.mode", "ASSESSMENT_REPORT_INSTITUTE_MODE"),
            new Switch(LeaderboardRelease.class, "assessment.leaderboard-release.mode", "ASSESSMENT_LEADERBOARD_RELEASE_MODE"),
    };

    /** What Spring gives this class, apart from its settings. */
    private static Stream<Class<?>> collaborators(Class<?> built) {
        Stream<Class<?>> parameters = Arrays.stream(built.getConstructors()).flatMap(c -> Arrays.stream(c.getParameters()))
                .filter(p -> !p.isAnnotationPresent(Value.class)).map(Parameter::getType);
        Stream<Class<?>> fields = Arrays.stream(built.getDeclaredFields())
                .filter(f -> f.isAnnotationPresent(Autowired.class)).map(Field::getType);
        return Stream.concat(parameters, fields);
    }

    /**
     * The rules, and {@code more}, as Spring builds them from the shipped file and the given
     * environment variables only. Whatever else they are given is a mock.
     */
    private static AnnotationConfigApplicationContext rules(Map<String, Object> variables, Class<?>... more) throws Exception {
        AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext();
        MutablePropertySources sources = context.getEnvironment().getPropertySources();
        // The machine that runs the test plays no part.
        sources.remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
        sources.remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
        sources.addFirst(new MapPropertySource("variables", new HashMap<>(variables)));
        sources.addLast(new ResourcePropertySource("classpath:application.properties"));
        List<Class<?>> built = Stream.concat(Arrays.stream(SWITCHES).map(Switch::rule), Arrays.stream(more)).toList();
        built.stream().flatMap(ReportRuleDefaultsTest::collaborators).distinct().filter(type -> !built.contains(type))
                .forEach(type -> context.getBeanFactory().registerSingleton(type.getName(), mock(type)));
        built.forEach(context::register);
        context.refresh();
        return context;
    }

    private static Map<String, String> modes(AnnotationConfigApplicationContext context) {
        Map<String, String> modes = new LinkedHashMap<>();
        for (Switch s : SWITCHES) {
            modes.put(s.property(), (String) ReflectionTestUtils.getField(context.getBean(s.rule()), "mode"));
        }
        return modes;
    }

    private static Map<String, String> all(String mode) {
        Map<String, String> modes = new LinkedHashMap<>();
        for (Switch s : SWITCHES) {
            modes.put(s.property(), mode);
        }
        return modes;
    }

    @Test
    void theShippedFileNamesEachSwitchWithItsVariableAndTheDefaultLog() throws Exception {
        Properties shipped = new Properties();
        try (InputStream in = getClass().getResourceAsStream("/application.properties")) {
            shipped.load(in);
        }
        for (Switch s : SWITCHES) {
            assertThat(shipped.getProperty(s.property())).as(s.property()).isEqualTo("${" + s.variable() + ":log}");
        }
    }

    @Test
    void eachRuleReadsItsOwnPropertyWithTheDefaultLog() throws Exception {
        for (Switch s : SWITCHES) {
            Constructor<?> injected = Arrays.stream(s.rule().getConstructors()).findFirst().orElseThrow();
            Value value = injected.getParameters()[0].getAnnotation(Value.class);
            assertThat(value).as(s.rule().getSimpleName()).isNotNull();
            assertThat(value.value()).isEqualTo("${" + s.property() + ":log}");
            assertThat(ReflectionTestUtils.getField(s.rule(), "PROPERTY")).isEqualTo(s.property());
        }
    }

    @Test
    void builtFromTheShippedFileEveryRuleIsInLogMode() throws Exception {
        try (AnnotationConfigApplicationContext context = rules(Map.of())) {
            assertThat(modes(context)).isEqualTo(all("log"));
        }
    }

    @Test
    void theClassFiguresHoldSolutionsForTheExamsTheReportProfileHoldsThemFor() throws Exception {
        String window = "examWindowDays";
        for (Map<String, Object> variables : List.<Map<String, Object>>of(Map.of(),
                Map.of("ASSESSMENT_SOLUTIONS_EXAM_WINDOW_DAYS", "12"))) {
            try (AnnotationConfigApplicationContext context = rules(variables)) {
                Object expected = variables.isEmpty() ? 30 : 12;
                assertThat(ReflectionTestUtils.getField(context.getBean(LeaderboardRelease.class), window))
                        .isEqualTo(expected);
            }
        }
        // The same property as the service that answers the question for the comparison.
        assertThat(windowProperty(LeaderboardRelease.class)).isEqualTo(windowProperty(ReportProfileService.class))
                .isEqualTo("${assessment.solutions.exam-window-days:30}");
    }

    /** The property expression that sets the exam window of this class, on a constructor parameter or a field. */
    private static String windowProperty(Class<?> type) {
        Stream<Value> onParameters = Arrays.stream(type.getConstructors()).flatMap(c -> Arrays.stream(c.getParameters()))
                .map(p -> p.getAnnotation(Value.class));
        Stream<Value> onFields = Arrays.stream(type.getDeclaredFields()).map(f -> f.getAnnotation(Value.class));
        List<String> found = Stream.concat(onParameters, onFields).filter(Objects::nonNull).map(Value::value)
                .filter(v -> v.contains("exam-window-days")).toList();
        assertThat(found).as(type.getSimpleName()).hasSize(1);
        return found.get(0);
    }

    @Test
    void aVariableSetsItsOwnRuleAndNoOther() throws Exception {
        for (Switch s : SWITCHES) {
            for (String value : new String[] {"enforce", "off", " Enforce "}) {
                try (AnnotationConfigApplicationContext context = rules(Map.of(s.variable(), value))) {
                    Map<String, String> expected = all("log");
                    expected.put(s.property(), value.trim().toLowerCase());
                    assertThat(modes(context)).as(s.variable() + "=" + value).isEqualTo(expected);
                }
            }
        }
    }

    /** The question list as Spring builds it has the rule, and the rule has no switch of its own. */
    @Test
    void theQuestionListFollowsTheSwitchOfResultsBeforeTheEnd() throws Exception {
        assertThat(QuestionsBeforeStart.class).hasAnnotation(Component.class);
        for (String value : new String[] {null, "off", "log", "enforce"}) {
            Map<String, Object> variables = new HashMap<>();
            for (Switch s : SWITCHES) {
                // The other three say something else.
                variables.put(s.variable(), "enforce".equals(value) ? "off" : "enforce");
            }
            variables.remove("ASSESSMENT_RESULT_BEFORE_END_MODE");
            if (value != null) {
                variables.put("ASSESSMENT_RESULT_BEFORE_END_MODE", value);
            }
            try (AnnotationConfigApplicationContext context = rules(variables, QuestionsBeforeStart.class,
                    AssessmentLinkQuestionsManager.class)) {
                QuestionsBeforeStart rule = context.getBean(QuestionsBeforeStart.class);
                assertThat(ReflectionTestUtils.getField(context.getBean(AssessmentLinkQuestionsManager.class),
                        "questionsBeforeStart")).isSameAs(rule);
                Map<String, Assessment> asked = Map.of("s-1", ReportRuleFixtures.assessment("as-1", "EXAM", null, null));
                assertThat(rule.leftOut(ReportRuleFixtures.user("u-1", "STUDENT"), asked)).as(value)
                        .hasSize("enforce".equals(value) ? 1 : 0);
                verify(context.getBean(NamedParameterJdbcTemplate.class), times("off".equals(value) ? 0 : 1))
                        .queryForList(eq(QuestionsBeforeStart.STARTED_SQL), any(SqlParameterSource.class), eq(String.class));
            }
        }
    }

    @Test
    void aValueThatCannotBeReadIsLog() throws Exception {
        Map<String, Object> variables = new HashMap<>();
        for (Switch s : SWITCHES) {
            variables.put(s.variable(), "enforced");
        }
        try (AnnotationConfigApplicationContext context = rules(variables)) {
            assertThat(modes(context)).isEqualTo(all("log"));
        }
        variables.replaceAll((variable, value) -> "");
        try (AnnotationConfigApplicationContext context = rules(variables)) {
            assertThat(modes(context)).isEqualTo(all("log"));
        }
    }

    @Test
    void allFourCanBeEnforcedTogether() throws Exception {
        Map<String, Object> variables = new HashMap<>();
        for (Switch s : SWITCHES) {
            variables.put(s.variable(), "enforce");
        }
        try (AnnotationConfigApplicationContext context = rules(variables)) {
            assertThat(modes(context)).isEqualTo(all("enforce"));
        }
    }
}
