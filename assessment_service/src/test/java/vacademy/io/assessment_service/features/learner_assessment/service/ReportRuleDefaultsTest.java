package vacademy.io.assessment_service.features.learner_assessment.service;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.support.ResourcePropertySource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.assessment_service.features.assessment.service.aireport.ReportProfileService;

import java.io.InputStream;
import java.lang.reflect.Constructor;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * The four switches of the learner report rules, as the service ships them: each property is in
 * application.properties with its environment variable and the default log, each rule reads its
 * own property, and setting a variable changes that rule and no other.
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

    /** The rules as Spring builds them from the shipped file and the given environment variables only. */
    private static AnnotationConfigApplicationContext rules(Map<String, Object> variables) throws Exception {
        AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext();
        MutablePropertySources sources = context.getEnvironment().getPropertySources();
        // The machine that runs the test plays no part.
        sources.remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
        sources.remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
        sources.addFirst(new MapPropertySource("variables", new HashMap<>(variables)));
        sources.addLast(new ResourcePropertySource("classpath:application.properties"));
        context.getBeanFactory().registerSingleton("jdbc", mock(NamedParameterJdbcTemplate.class));
        context.getBeanFactory().registerSingleton("reportProfileService", mock(ReportProfileService.class));
        context.register(ResultBeforeEnd.class, SurveyReportScope.class, ReportInstitute.class, LeaderboardRelease.class);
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
