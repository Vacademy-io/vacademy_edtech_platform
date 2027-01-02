package vacademy.io.admin_core_service.features.workflow.spel;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class WorkflowNameFunctionsTest {

    @Test
    void splitsWithoutTheNameService() {
        WorkflowNameFunctions names = new WorkflowNameFunctions(null, Map.of("instituteId", "x"));
        assertEquals("Mary", names.first(Map.of("fullName", "Mary Anne Smith")));
        assertEquals("Anne Smith", names.last(Map.of("full_name", "Mary Anne Smith")));
        assertEquals("Jane", names.first("Jane Doe"));
        assertEquals("", names.first(null));
    }

    @Test
    void isBoundAsNamesInWorkflowExpressions() {
        SpelEvaluator spel = new SpelEvaluator(new WorkflowDateFunctions());
        Object first = spel.evaluate("#names.first(#ctx['user'])",
                Map.of("user", Map.of("fullName", "Jane Smith"), "instituteId", "x"));
        Object last = spel.evaluate("#names.last(#ctx['user'])",
                Map.of("user", Map.of("fullName", "Jane Smith"), "instituteId", "x"));
        assertEquals("Jane", first);
        assertEquals("Smith", last);
    }
}
