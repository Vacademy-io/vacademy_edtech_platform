package vacademy.io.admin_core_service.features.workflow.spel;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.admin_core_service.core.security.RecordInstituteResolver;
import vacademy.io.admin_core_service.features.name_split.NameParts;
import vacademy.io.admin_core_service.features.name_split.PersonNameService;
import vacademy.io.admin_core_service.features.workflow.engine.StepInstituteGuard;
import vacademy.io.admin_core_service.features.workflow.engine.WorkflowRun;
import vacademy.io.admin_core_service.features.workflow.service.WorkflowExecutionLogger;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** {@code #names} reads the last name a person gave in the institute of the workflow. */
class NamesInTheWorkflowsInstituteTest {

    private static final String LAST_NAME = "#names.last(#ctx['user'])";

    private final PersonNameService names = mock(PersonNameService.class);
    private final SpelEvaluator spel = new SpelEvaluator(new WorkflowDateFunctions());

    @BeforeEach
    void everyInstituteHasItsOwnLastName() {
        when(names.resolve(eq("user-1"), any(), anyString()))
                .thenAnswer(call -> new NameParts("Mary", "of " + call.getArgument(1)));
        ReflectionTestUtils.setField(spel, "personNameService", names);
        WorkflowRun.set(new WorkflowRun("wf-1", "inst-1"));
    }

    @AfterEach
    void endTheRun() {
        WorkflowRun.set(null);
    }

    private static Map<String, Object> context(String instituteId) {
        Map<String, Object> context = new HashMap<>(Map.of("user", Map.of("id", "user-1", "fullName", "Mary Anne Smith")));
        context.put("instituteId", instituteId);
        return context;
    }

    private Object lastName(String mode, String instituteId) {
        ReflectionTestUtils.setField(spel, "instituteGuard",
                new StepInstituteGuard(mock(RecordInstituteResolver.class), mock(WorkflowExecutionLogger.class), mode));
        return spel.evaluate(LAST_NAME, context(instituteId));
    }

    @Test
    void theInstituteOfTheContextCountsUntilItIsEnforced() {
        for (String mode : new String[] {"off", "log"}) {
            assertEquals("of inst-2", lastName(mode, "inst-2"), mode);
            assertEquals("of inst-1", lastName(mode, "inst-1"), mode);
        }
        assertEquals("of inst-1", lastName("enforce", "inst-2"));
        assertEquals("of inst-1", lastName("enforce", "inst-1"));
        assertEquals("of inst-1", lastName("enforce", null));
    }

    @Test
    void outsideARunAndWithoutTheGuardItIsTheInstituteOfTheContext() {
        WorkflowRun.set(null);
        assertEquals("of inst-2", lastName("enforce", "inst-2"));
        ReflectionTestUtils.setField(spel, "instituteGuard", null);
        WorkflowRun.set(new WorkflowRun("wf-1", "inst-1"));
        assertEquals("of inst-2", spel.evaluate(LAST_NAME, context("inst-2")));
    }

    /** The beans as the service starts them, with the mode of the property; without one it is log. */
    @Test
    void theServiceGivesExpressionsTheGuard() {
        Map<String, String> expected = Map.of("", "of inst-2", "log", "of inst-2", "enforce", "of inst-1");
        expected.forEach((mode, lastName) -> {
            try (AnnotationConfigApplicationContext service = new AnnotationConfigApplicationContext()) {
                if (!mode.isEmpty()) {
                    service.getEnvironment().getPropertySources()
                            .addFirst(new MapPropertySource("settings", Map.of("workflow.own-institute.mode", mode)));
                }
                service.registerBean(PersonNameService.class, () -> names);
                service.registerBean(RecordInstituteResolver.class, () -> mock(RecordInstituteResolver.class));
                service.registerBean(WorkflowExecutionLogger.class, () -> mock(WorkflowExecutionLogger.class));
                service.register(WorkflowDateFunctions.class, StepInstituteGuard.class, SpelEvaluator.class);
                service.refresh();
                assertEquals(lastName, service.getBean(SpelEvaluator.class).evaluate(LAST_NAME, context("inst-2")), mode);
            }
        });
    }
}
