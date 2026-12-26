package vacademy.io.admin_core_service.features.workflow.spel;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/** An expression that is read before its step runs: it answers what it will answer then, or nothing. */
class SpelEvaluatorPeekTest {

    private final SpelEvaluator spel = new SpelEvaluator(new WorkflowDateFunctions());

    private static Map<String, Object> context() {
        Map<String, Object> context = new HashMap<>();
        context.put("item", new HashMap<>(Map.of("userId", " user-1 ", "batches", new ArrayList<>(List.of("ps-1", "ps-2")))));
        context.put("instituteId", "inst-1");
        context.put("count", 1);
        context.put("since", new Date(5));
        return context;
    }

    @Test
    void anExpressionThatReadsAnswersAsItWillLater() {
        for (boolean restricted : new boolean[] {true, false}) {
            spel.setRestricted(restricted);
            for (String expression : List.of("'user-1'", "#ctx['item']['userId']", "#ctx['item'].userId",
                    "#ctx['item']['userId'].trim()", "#ctx.get('item').get('userId')", "#ctx['item']['batches'][1]",
                    "#ctx['item']['batches'].![#this + '-x']", "#ctx['item']['batches'].?[#this == 'ps-2']",
                    "#ctx['missing'] ?: 'user-2'", "#ctx['count'] > 0 ? 'a' : 'b'", "{'batchId': #ctx['item']['userId']}",
                    " #ctx.getOrDefault('missing', 5) ", "#ctx['since'].getTime()", "T(String).valueOf(#ctx['count'])",
                    "#ctx['count'].toString()", "#ctx['item']['userId'].strip()",
                    "#ctx['item']['batches'][0].concat('-x')", "#ctx['item']['batches'][0].replace('ps', 'batch')",
                    "#ctx['item']['batches'][0].substring(3)", "#ctx['item']['batches'][0].split('-')[1]",
                    "#ctx['item']['batches'][0].toUpperCase()", "'PS-1'.toLowerCase()")) {
                Object later = spel.evaluate(expression, context());
                assertNotNull(later, expression);
                assertEquals(later, spel.peek(expression, context()), expression);
            }
        }
    }

    /** Each of these is an expression a step may use; its answer is not known before the step runs. */
    @Test
    void anExpressionThatCouldChangeSomethingIsNotRunAndHasNoAnswer() {
        for (boolean restricted : new boolean[] {true, false}) {
            spel.setRestricted(restricted);
            for (String expression : List.of("#ctx['instituteId'] = 'inst-2'", "{#ctx['instituteId'] = 'inst-2', 'x'}[1]",
                    "#ctx.put('instituteId', 'inst-2')", "#ctx['item']['batches'].add('ps-3')",
                    "#ctx.replace('instituteId', 'inst-2')", "#ctx['since'].setTime(6)",
                    "#ctx['count'] > 0 ? #ctx.remove('instituteId') : 'x'", "#ctx['count']++", "--#ctx['count']",
                    "new java.util.ArrayList(#ctx['item']['batches'])", "#names.last(#ctx['item'])")) {
                Map<String, Object> context = context();
                assertNull(spel.peek(expression, context), expression);
                assertEquals(context(), context, expression);
            }
            Map<String, Object> context = context();
            spel.evaluate("#ctx['instituteId'] = 'inst-2'", context);
            assertEquals("inst-2", context.get("instituteId"), "the step itself runs it");
        }
    }

    /** A getter is called by its name and without arguments; getAndIncrement and the like write. */
    @Test
    void aMethodThatIsNoGetterIsNotCalledAhead() {
        for (boolean restricted : new boolean[] {true, false}) {
            spel.setRestricted(restricted);
            Map<String, Object> context = context();
            context.put("number", new AtomicInteger(1));
            assertNull(spel.peek("#ctx['number'].getAndIncrement()", context));
            assertEquals(1, spel.evaluate("#ctx['number'].getAndIncrement()", context), "nothing was added before");
            // These two only read, and are not among the calls that are known to.
            for (String expression : List.of("T(java.util.Calendar).getInstance().getActualMaximum(2)",
                    "#ctx['item']['userId'].intern()")) {
                assertNotNull(spel.evaluate(expression, context), expression);
                assertNull(spel.peek(expression, context), expression);
            }
        }
    }

    @Test
    void anExpressionThatFailsHasNoAnswerYet() {
        for (String expression : new String[] {null, "", "  ", "#ctx['item'", "plain text", "#ctx['missing']['id']",
                "#ctx['item']['batches'][7]"}) {
            assertNull(spel.peek(expression, context()), expression);
        }
        assertNull(spel.peek("#ctx['item']", null));
    }
}
