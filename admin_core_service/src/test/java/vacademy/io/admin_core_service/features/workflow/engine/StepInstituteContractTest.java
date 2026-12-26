package vacademy.io.admin_core_service.features.workflow.engine;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AssignableTypeFilter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.util.ClassUtils;
import vacademy.io.admin_core_service.features.workflow.engine.action.DataProcessorStrategy;
import vacademy.io.admin_core_service.features.workflow.engine.action.DataProcessorStrategyRegistry;
import vacademy.io.admin_core_service.features.workflow.engine.http.HttpHelperUtils;
import vacademy.io.admin_core_service.features.workflow.engine.http.HttpRequestStrategyRegistry;
import vacademy.io.admin_core_service.features.workflow.enums.NodeType;
import vacademy.io.admin_core_service.features.workflow.repository.WorkflowExecutionRepository;
import vacademy.io.admin_core_service.features.workflow.repository.WorkflowExecutionStateRepository;
import vacademy.io.admin_core_service.features.workflow.service.WorkflowExecutionLogger;
import vacademy.io.admin_core_service.features.workflow.spel.SpelEvaluator;

import javax.sql.DataSource;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Every type of node, held against the classes and the sources of the engine: a step that reads the
 * institute it acts for, or is given something that reads, sends or changes records, asks
 * {@link StepInstituteGuard}.
 */
class StepInstituteContractTest {

    private static final Path ENGINE = Path.of("src/main/java/vacademy/io/admin_core_service/features/workflow/engine");

    /** What a step may be given without asking: it works on the run context, or hands on to a class that asks. */
    private static final Set<Class<?>> WITHOUT_ASKING = Set.of(ObjectMapper.class, SpelEvaluator.class,
            WorkflowExecutionLogger.class,
            // DELAY stores the state of its own run.
            WorkflowExecutionStateRepository.class, WorkflowExecutionRepository.class,
            // ACTION and HTTP_REQUEST choose one of the classes in engine/action and engine/http.
            DataProcessorStrategyRegistry.class, HttpRequestStrategyRegistry.class, HttpHelperUtils.class);

    /** Where the types are that read, send or change something: this platform's, Spring's and the database's. */
    private static final List<String> READS_OR_CHANGES = List.of("vacademy.", "org.springframework.",
            "jakarta.persistence.", "javax.sql.", "java.sql.");

    /** Statements that name an institute, do not hand it to the guard, and are no unchecked read of one. */
    private static final Set<String> NO_READ_BY_A_STEP = Set.of(
            // The parameters of a query, all of which are checked right after.
            "QueryNodeHandler: if (!queryParams.containsKey(\"instituteId\") && context.containsKey(\"instituteId\"))",
            "QueryNodeHandler: queryParams.put(\"instituteId\", context.get(\"instituteId\"))",
            // Whether there is one to check.
            "ActivateEnrollmentProcessorStrategy: else if (context.get(\"instituteIdForWhatsapp\") instanceof String sender)",
            // The body of a request, with the institute that was checked.
            "CombotNodeHandler: finalPayload.put(\"instituteId\", instituteId)",
            // The query parameter of a request, compared with the workflow's own institute there.
            "InternalHttpRequestStrategy: private static final String INSTITUTE_PARAMETER = \"instituteId\"",
            // A column of a table. What a step puts into it, or looks for in it, goes through the guard.
            "UpdateRecordNodeHandler: private static final String INSTITUTE_COLUMN = \"institute_id\"");

    /** A key an institute is read by: as a text of its own, or in an expression. */
    private static final Pattern KEY = Pattern.compile(
            "\"(?:instituteId|instituteIdForWhatsapp|institute_id)\"|\\['(?:instituteId|instituteIdForWhatsapp|institute_id)'\\]");
    private static final Pattern ASKED = Pattern.compile("\\.institute\\(");

    // ── the classes ───────────────────────────────────────────────────────────

    private static List<Class<?>> implementations(Class<?> type) {
        ClassPathScanningCandidateComponentProvider scan = new ClassPathScanningCandidateComponentProvider(false);
        scan.addIncludeFilter(new AssignableTypeFilter(type));
        return scan.findCandidateComponents(StepInstituteContractTest.class.getPackageName()).stream()
                .map(BeanDefinition::getBeanClassName)
                .<Class<?>>map(name -> ClassUtils.resolveClassName(name, null))
                .toList();
    }

    private static Set<Class<?>> given(Class<?> step) {
        return Arrays.stream(step.getDeclaredFields())
                .filter(field -> !Modifier.isStatic(field.getModifiers()))
                .map(Field::getType)
                .filter(type -> READS_OR_CHANGES.stream().anyMatch(type.getName()::startsWith))
                .collect(Collectors.toCollection(HashSet::new));
    }

    /** Fields a step can reach records through, next to some it cannot. */
    @SuppressWarnings("unused")
    private static class GivenTheDatabase {
        private EntityManager entities;
        private EntityManagerFactory factory;
        private DataSource database;
        private Connection connection;
        private JdbcTemplate statements;
        private WorkflowExecutionRepository repository;
        private String name;
        private List<String> names;
    }

    @Test
    void theDatabaseItselfIsSomethingAStepIsGiven() {
        assertEquals(Set.of(EntityManager.class, EntityManagerFactory.class, DataSource.class, Connection.class,
                JdbcTemplate.class, WorkflowExecutionRepository.class), given(GivenTheDatabase.class));
    }

    @Test
    void everyNodeTypeHasOneHandlerInTheEngine() {
        List<Class<?>> handlers = implementations(NodeHandler.class);
        for (NodeType type : NodeType.values()) {
            List<String> ofType = handlers.stream()
                    .filter(handler -> ((NodeHandler) Mockito.mock(handler, Mockito.CALLS_REAL_METHODS)).supports(type.name()))
                    .map(Class::getSimpleName).toList();
            assertEquals(type == NodeType.ROUTER ? 0 : 1, ofType.size(), type + " " + ofType);
            // It tells the guard its own type.
            if (type != NodeType.ACTION && ofType.stream().anyMatch(name -> asks(handlers, name))) {
                assertTrue(source(ofType.get(0)).contains("instituteGuard.step(NodeType." + type + ")"), type.name());
            }
        }
        assertEquals(NodeType.values().length - 1, handlers.size());
    }

    private static boolean asks(List<Class<?>> steps, String name) {
        return steps.stream().filter(step -> step.getSimpleName().equals(name))
                .anyMatch(step -> given(step).contains(StepInstituteGuard.class));
    }

    @Test
    void aStepThatIsGivenAnythingThatReadsSendsOrChangesAsksTheGuard() {
        Set<String> asking = new TreeSet<>();
        for (Class<?> step : Stream.concat(implementations(NodeHandler.class).stream(),
                implementations(DataProcessorStrategy.class).stream()).toList()) {
            Set<Class<?>> given = given(step);
            if (given.contains(StepInstituteGuard.class)) {
                asking.add(step.getSimpleName());
                assertTrue(DataProcessorStrategy.class.isAssignableFrom(step) == source(step.getSimpleName())
                        .contains("instituteGuard.step(NodeType.ACTION)"), step.getSimpleName());
            } else {
                given.removeAll(WITHOUT_ASKING);
                assertEquals(Set.of(), given, step.getSimpleName() + " is given something and does not ask");
            }
        }
        assertEquals(new TreeSet<>(Set.of("ActivateEnrollmentProcessorStrategy", "CallAiNodeHandler", "CombotNodeHandler",
                "IteratorProcessorStrategy", "QueryNodeHandler", "ScheduleTaskNodeHandler", "SendEmailNodeHandler",
                "SendWhatsAppNodeHandler", "SetLeadStatusNodeHandler", "SetLeadTierNodeHandler", "UpdateRecordNodeHandler")), asking);
    }

    // ── the sources ───────────────────────────────────────────────────────────

    /** The statements of a source that name an institute outside of what they hand to the guard. */
    private static List<String> unchecked(String source) {
        String code = source.replaceAll("(?s)/\\*.*?\\*/", " ").replaceAll("//[^\n]*", " ");
        List<String> found = new ArrayList<>();
        for (String statement : withoutWhatTheGuardIsGiven(code).split("[;{}]")) {
            if (KEY.matcher(statement).find()) {
                found.add(statement.replaceAll("\\s+", " ").trim());
            }
        }
        return found;
    }

    private static String withoutWhatTheGuardIsGiven(String code) {
        StringBuilder rest = new StringBuilder();
        Matcher asked = ASKED.matcher(code);
        int from = 0;
        while (asked.find(from)) {
            rest.append(code, from, asked.end());
            int open = 1;
            for (from = asked.end(); open > 0; from++) {
                open += code.charAt(from) == '(' ? 1 : code.charAt(from) == ')' ? -1 : 0;
            }
            rest.append(')');
        }
        return rest.append(code.substring(from)).toString();
    }

    private static List<Path> sources() {
        try (Stream<Path> files = Files.walk(ENGINE)) {
            return files.filter(file -> file.toString().endsWith(".java")).sorted().toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String source(String className) {
        Path file = sources().stream().filter(f -> f.getFileName().toString().equals(className + ".java")).findFirst().orElseThrow();
        try {
            return Files.readString(file);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Test
    void everyReadOfTheInstituteOfAStepGoesThroughTheGuard() {
        Set<String> found = new TreeSet<>();
        for (Path file : sources()) {
            String name = file.getFileName().toString().replace(".java", "");
            // The guard and the table it reads name the keys themselves.
            if (!name.equals("StepInstituteGuard") && !name.equals("PrebuiltQueryInputs")) {
                unchecked(source(name)).forEach(statement -> found.add(name + ": " + statement));
            }
        }
        assertTrue(sources().size() >= 30, "the sources of the engine are not at " + ENGINE);
        assertEquals(new TreeSet<>(NO_READ_BY_A_STEP), found);
    }

    @Test
    void aReadThatDoesNotGoThroughTheGuardIsFound() {
        String handler = """
                /** Sends for the "instituteId" of the run. */
                class NewNodeHandler {
                    private static final String KEY = "instituteId";
                    Map<String, Object> handle(Map<String, Object> context) {
                        // context.get("instituteId") is checked below
                        String checked = step.institute("instituteId", (String) context.get("instituteId"));
                        String second = step.institute(context, "instituteIdForWhatsapp",
                                "instituteId");
                        String read = (String) context.get("instituteId");
                        send(step.institute("instituteId", read), context.getOrDefault("instituteIdForWhatsapp", ""));
                        send(spel.evaluate("#ctx['instituteId']", context));
                        return Map.of();
                    }
                }
                """;
        assertEquals(List.of("private static final String KEY = \"instituteId\"",
                "String read = (String) context.get(\"instituteId\")",
                "send(step.institute(), context.getOrDefault(\"instituteIdForWhatsapp\", \"\"))",
                "send(spel.evaluate(\"#ctx['instituteId']\", context))"),
                unchecked(handler));
    }
}
