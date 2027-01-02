package vacademy.io.admin_core_service.features.workflow.spel;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.expression.MapAccessor;
import org.springframework.expression.AccessException;
import org.springframework.expression.Expression;
import org.springframework.expression.ExpressionParser;
import org.springframework.expression.MethodResolver;
import org.springframework.expression.TypeLocator;
import org.springframework.expression.spel.SpelEvaluationException;
import org.springframework.expression.spel.SpelNode;
import org.springframework.expression.spel.SpelParseException;
import org.springframework.expression.spel.ast.Assign;
import org.springframework.expression.spel.ast.ConstructorReference;
import org.springframework.expression.spel.ast.FunctionReference;
import org.springframework.expression.spel.ast.MethodReference;
import org.springframework.expression.spel.ast.OpDec;
import org.springframework.expression.spel.ast.OpInc;
import org.springframework.expression.spel.standard.SpelExpression;
import org.springframework.expression.spel.standard.SpelExpressionParser;
import org.springframework.expression.spel.support.StandardEvaluationContext;
import org.springframework.expression.spel.support.StandardTypeLocator;
import org.springframework.stereotype.Component;
import vacademy.io.admin_core_service.features.workflow.engine.StepInstituteGuard;

import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * SpEL (Spring Expression Language) evaluator with enhanced error tracking.
 * Tracks evaluation failures for workflow execution logging.
 */
@Slf4j
@Component
public class SpelEvaluator {

    /** Methods {@link #peek} may call, beside getters without arguments: they answer and change nothing. */
    private static final Set<String> READING_METHODS = Set.of("get", "getOrDefault", "toString", "trim", "strip",
            "concat", "valueOf", "replace", "substring", "split", "toLowerCase", "toUpperCase");
    /** getId and the like; getAndSet and the like write. */
    private static final Pattern GETTER = Pattern.compile("get(?!And)[A-Z].*");
    /** A text's replace answers a new text; a map's changes the map, so {@link #peek} does not call that one. */
    private static final MethodResolver REPLACE_OF_TEXTS_ONLY = (context, target, name, argumentTypes) -> {
        if ("replace".equals(name) && !(target instanceof String)) {
            throw new AccessException("replace is read ahead for a text only");
        }
        return null;
    };

    private final WorkflowDateFunctions dateFunctions;

    /**
     * When true (default), expressions run with {@link WorkflowExpressionPolicy}: only the
     * allow-listed types, constructors and members resolve. Setting
     * {@code workflow.expression.restricted=false} (env WORKFLOW_EXPRESSION_RESTRICTED) brings
     * back the previous context without a code change.
     */
    private volatile boolean restricted = true;

    @org.springframework.beans.factory.annotation.Autowired
    @org.springframework.context.annotation.Lazy
    private vacademy.io.admin_core_service.features.name_split.PersonNameService personNameService;

    @org.springframework.beans.factory.annotation.Autowired
    @org.springframework.context.annotation.Lazy
    private StepInstituteGuard instituteGuard;

    public SpelEvaluator(WorkflowDateFunctions dateFunctions) {
        this.dateFunctions = dateFunctions;
    }

    @Value("${workflow.expression.restricted:true}")
    public void setRestricted(boolean restricted) {
        this.restricted = restricted;
        if (!restricted) {
            log.warn("Workflow expressions run with the unrestricted evaluation context (workflow.expression.restricted=false)");
        }
    }

    public boolean isRestricted() {
        return restricted;
    }

    /**
     * Evaluates a SpEL expression with the given context variables.
     *
     * @param expressionString The SpEL expression to evaluate
     * @param contextVars      Context variables available to the expression
     * @return The evaluated result, or null if evaluation fails
     * @throws SpelEvaluationError if evaluation fails (for error tracking)
     */
    public Object evaluate(String expressionString, Map<String, Object> contextVars) {
        return evaluate(expressionString, contextVars, null);
    }

    /**
     * Evaluate with additional named SpEL variables (e.g. {@code item} so per-item
     * expressions can use {@code #item['field']} in addition to {@code #ctx['item']}).
     */
    public Object evaluate(String expressionString, Map<String, Object> contextVars,
                           Map<String, Object> extraVars) {
        if (expressionString == null || expressionString.isBlank()) {
            return null;
        }

        String exprStr = expressionString.trim();
        contextVars = LeadStatusStageCondition.contextFor(exprStr, contextVars);

        ExpressionParser parser = new SpelExpressionParser();
        StandardEvaluationContext context = contextOf(contextVars, extraVars);

        try {
            Expression expr = parser.parseExpression(exprStr);
            Object result = expr.getValue(context);
            log.debug("Successfully evaluated SpEL expression: {}", exprStr);
            return result;
        } catch (SpelEvaluationException e) {
            log.error("SpEL evaluation failed for expression: '{}'. Context keys: {}. Error: {}",
                    exprStr, contextVars != null ? contextVars.keySet() : "null", e.getMessage());

            // Throw custom exception for error tracking
            throw new SpelEvaluationError(
                    "Failed to evaluate SpEL expression: " + exprStr,
                    exprStr,
                    contextVars,
                    e);
        } catch (SpelParseException e) {
            log.error("SpEL parse failed for expression: '{}'. Error: {}", exprStr, e.getMessage());

            throw new SpelEvaluationError(
                    "Failed to parse SpEL expression: " + exprStr,
                    exprStr,
                    contextVars,
                    e);
        } catch (Exception e) {
            log.error("Unexpected error evaluating SpEL expression: '{}'. Error: {}", exprStr, e.getMessage(), e);

            throw new SpelEvaluationError(
                    "Unexpected error evaluating SpEL expression: " + exprStr,
                    exprStr,
                    contextVars,
                    e);
        }
    }

    /**
     * What an expression answers before its step runs, when it does nothing but read: null for one that
     * could change something, and for one that has no answer yet. Every method counts as one that could,
     * except a getter without arguments and {@link #READING_METHODS}. A failure is no error here.
     */
    public Object peek(String expressionString, Map<String, Object> contextVars) {
        if (expressionString == null || expressionString.isBlank()) {
            return null;
        }
        String exprStr = expressionString.trim();
        try {
            SpelExpression expr = new SpelExpressionParser().parseRaw(exprStr);
            if (!onlyReads(expr.getAST())) {
                return null;
            }
            StandardEvaluationContext context = contextOf(LeadStatusStageCondition.contextFor(exprStr, contextVars), null);
            context.addMethodResolver(REPLACE_OF_TEXTS_ONLY);
            return expr.getValue(context);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static boolean onlyReads(SpelNode node) {
        if (node instanceof Assign || node instanceof OpInc || node instanceof OpDec
                || node instanceof ConstructorReference || node instanceof FunctionReference
                || (node instanceof MethodReference method && !READING_METHODS.contains(method.getName())
                        && !(method.getChildCount() == 0 && GETTER.matcher(method.getName()).matches()))) {
            return false;
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            if (!onlyReads(node.getChild(i))) {
                return false;
            }
        }
        return true;
    }

    private StandardEvaluationContext contextOf(Map<String, Object> contextVars, Map<String, Object> extraVars) {
        StandardEvaluationContext context;
        if (restricted) {
            // Same root object and Map access as below; type/method/property lookups go through
            // the allow-list (MapAccessor is installed first there too).
            context = WorkflowExpressionPolicy.newContext(contextVars, workflowIdOf(contextVars));
        } else {
            context = new StandardEvaluationContext(contextVars);
            context.setTypeLocator(new SafeTypeLocator());
            // Dot access on Map values (e.g. #ctx['user'].fullName). Context objects that start
            // life as beans (UserDTO) come back as LinkedHashMaps after a persisted-DELAY pause
            // serializes the context to JSONB — without this accessor every dot-style expression
            // in a node AFTER a multi-day delay would throw EL1008 and drop/abort the run.
            context.addPropertyAccessor(new MapAccessor());
        }
        context.setVariable("ctx", contextVars);
        // Date helpers: #dates.nextWeekday(...) lets any node compute an anchor date from config
        // using the same strictly-next logic the DELAY node schedules against.
        context.setVariable("dates", dateFunctions);
        // Name helpers: #names.first(#ctx['user']) / #names.last(...) give the same first and
        // last name eWay and the payment emails use (stored Last Name when names are separate).
        context.setVariable("names", new WorkflowNameFunctions(personNameService, contextVars,
                given -> instituteGuard == null ? given : instituteGuard.forExpression(given)));
        if (extraVars != null) {
            extraVars.forEach(context::setVariable);
        }
        return context;
    }

    /**
     * Evaluates a SpEL expression and returns null on failure instead of throwing
     * exception.
     * Useful for optional expressions where failure should not stop execution.
     *
     * @param expressionString The SpEL expression to evaluate
     * @param contextVars      Context variables available to the expression
     * @return The evaluated result, or null if evaluation fails
     */
    public Object evaluateSafe(String expressionString, Map<String, Object> contextVars) {
        try {
            return evaluate(expressionString, contextVars);
        } catch (SpelEvaluationError e) {
            log.warn("SpEL evaluation failed (safe mode): {}", e.getMessage());
            return null;
        }
    }

    /** Workflow id for refusal warnings; the engine seeds it into every run context. */
    private static String workflowIdOf(Map<String, Object> contextVars) {
        if (contextVars == null) {
            return null;
        }
        for (String key : new String[] {"workflowId", "workflow_id"}) {
            Object v = contextVars.get(key);
            if (v != null) {
                return String.valueOf(v);
            }
        }
        return null;
    }

    /**
     * Previous context's type locator (used only when workflow.expression.restricted=false).
     * Type locator that allows safe JDK types but blocks dangerous ones
     * like Runtime, ProcessBuilder, Class, etc.
     */
    private static class SafeTypeLocator implements TypeLocator {
        private static final Set<String> BLOCKED_PACKAGES = Set.of(
                "java.lang.Runtime", "java.lang.ProcessBuilder", "java.lang.System",
                "java.lang.Class", "java.lang.ClassLoader", "java.lang.Thread",
                "java.lang.reflect", "java.io.File", "java.nio.file",
                "javax.script", "java.net.URL", "java.net.URI"
        );

        // Safe JDK utility types that the prefix-based block list would otherwise
        // catch by accident. e.g. the "java.net.URL" entry (meant to block the
        // network URL class) also prefix-matches java.net.URLEncoder /
        // java.net.URLDecoder, which are pure string codecs with no I/O. These are
        // allow-listed so expressions can URL-encode text (e.g. certificate URLs).
        private static final Set<String> ALLOWED_TYPES = Set.of(
                "java.net.URLEncoder", "java.net.URLDecoder"
        );

        private final StandardTypeLocator delegate = new StandardTypeLocator();

        @Override
        public Class<?> findType(String typeName) {
            if (!ALLOWED_TYPES.contains(typeName)) {
                for (String blocked : BLOCKED_PACKAGES) {
                    if (typeName.startsWith(blocked)) {
                        throw new IllegalStateException("Type access denied for security: " + typeName);
                    }
                }
            }
            return delegate.findType(typeName);
        }
    }

    /**
     * Custom exception for SpEL evaluation errors.
     * Includes expression and context for detailed error logging.
     */
    public static class SpelEvaluationError extends RuntimeException {
        private final String expression;
        private final Map<String, Object> context;

        public SpelEvaluationError(String message, String expression, Map<String, Object> context, Throwable cause) {
            super(message, cause);
            this.expression = expression;
            this.context = context;
        }

        public String getExpression() {
            return expression;
        }

        public Map<String, Object> getContext() {
            return context;
        }

        public String getDetailedMessage() {
            return String.format("Expression: '%s', Context keys: %s, Error: %s",
                    expression,
                    context != null ? context.keySet() : "null",
                    getMessage());
        }
    }
}
