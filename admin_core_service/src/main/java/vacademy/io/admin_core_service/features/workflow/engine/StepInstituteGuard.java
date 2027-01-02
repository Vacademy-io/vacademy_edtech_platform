package vacademy.io.admin_core_service.features.workflow.engine;

import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.core.security.RecordInstituteResolver;
import vacademy.io.admin_core_service.core.security.RecordInstituteResolver.Kind;
import vacademy.io.admin_core_service.features.workflow.enums.ExecutionLogStatus;
import vacademy.io.admin_core_service.features.workflow.enums.NodeType;
import vacademy.io.admin_core_service.features.workflow.service.WorkflowExecutionLogger;

import java.util.Collection;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.LongSupplier;

/**
 * A step of a workflow acts for the institute the workflow belongs to ({@link WorkflowRun}), whatever
 * institute its settings or the run context name, and on records of that institute.
 *
 * <p>A step that reads the institute it acts for, or reads, sends or changes an institute's records, asks
 * here before it acts: {@link #step} for the thread's run, then on the {@link Step} the institute it reads
 * ({@link Step#institute}), the records it is given by id ({@link Step#uses}), what it gives a ready-made
 * query ({@link Step#query}), and at last {@link Step#check}. HTTP_REQUEST does not ask: which services of
 * this platform it may call, and for which institute, is a rule of its own
 * ({@code workflow.http.internal-calls.mode}). SEND_PUSH_NOTIFICATION does not ask either: it sends nothing
 * and only writes to the log.
 *
 * <p>An institute that is blank or the workflow's own gives the workflow's own. A record belongs to the
 * institutes {@link RecordInstituteResolver} finds for it; one id among several institutes is enough. An id
 * that names nothing, and a record without an institute, are left to the step. The records of one step are
 * looked up together, one statement per kind of record and 500 ids, and for custom fields a second one at
 * most. In enforce mode this holds for a loop as far as {@code SpelEvaluator.peek} reads the ids of its items
 * ahead: an id whose expression calls a method that peek does not call is still looked up item by item.
 *
 * <p>{@code workflow.own-institute.mode} (env WORKFLOW_OWN_INSTITUTE_MODE): {@code off} looks at nothing.
 * {@code log} (default) lets every step act on what it was given and writes
 * {@code WORKFLOW_OTHER_INSTITUTE step=... what=... param=... workflowId=... instituteId=... mode=log}
 * for one that names another institute, or a record of one: {@code step} is the node type, {@code what}
 * the query key, or the key the value was read from, {@code param} the step's parameter,
 * {@code instituteId} the workflow's own. One line per step run and reason, with {@code count=...} when
 * several values are meant. {@code enforce} writes the same line with {@code mode=enforce} and gives the
 * step a sentence to fail with; the loop of an ACTION step that is refused at a later item has done the
 * items before it. Any other value means log.
 *
 * <p>When the records cannot be looked up, {@code WORKFLOW_INSTITUTE_LOOKUP_FAILED} is written with the
 * class name of the failure. {@code log} lets the step act and looks up no record for the next 30 seconds,
 * so that the steps after it do not wait for an answer as well; {@code enforce} refuses the step and looks
 * up the records of the next one.
 *
 * <p>Outside a run nothing is looked at: read the institute on the engine's thread and hand it on to
 * threads of the step's own.
 */
@Slf4j
@Component
public class StepInstituteGuard {

    static final String OFF = "off";
    static final String LOG = "log";
    static final String ENFORCE = "enforce";

    /** The start of every sentence a step is refused with. */
    private static final String REFUSED = "This step was refused: ";
    static final String NOT_CHECKED = REFUSED
            + "whether its records belong to this workflow's institute could not be checked just now.";

    private static final String UNDERSCORES = "__";
    /**
     * What the engine and the jobs around it write into a run context to steer the run, and the two keys
     * steps read their institute from.
     */
    static final Set<String> ENGINE_KEYS = Set.of("dryRun", "workflowId", "executionId", "currentNodeId",
            "instituteId", "instituteIdForWhatsapp", "__workflowName", "__executed_notification_nodes",
            "__resumed_at_node", "__resumed_from_delay", "__skip_delay_once", "__workflow_paused",
            "__iteratorExecutionDetails");

    /** How long log mode looks up no record after a lookup that failed. */
    static final long PAUSE_MS = 30_000;

    private final RecordInstituteResolver records;
    private final WorkflowExecutionLogger executionLogger;
    private final String mode;

    LongSupplier clock = System::currentTimeMillis;
    /** The end of the pause after the last lookup that failed, for the steps of all runs. */
    private volatile long pausedUntil;

    public StepInstituteGuard(RecordInstituteResolver records,
                              WorkflowExecutionLogger executionLogger,
                              @Value("${workflow.own-institute.mode:log}") String mode) {
        this.records = records;
        this.executionLogger = executionLogger;
        String value = mode == null ? "" : mode.trim().toLowerCase(Locale.ROOT);
        this.mode = OFF.equals(value) || ENFORCE.equals(value) ? value : LOG;
    }

    @PostConstruct
    void logSetting() {
        log.info("Institute a workflow step acts for: workflow.own-institute.mode={}.", mode);
    }

    /** What the step that runs now on this thread names. */
    public Step step(NodeType type) {
        WorkflowRun run = OFF.equals(mode) ? null : WorkflowRun.current();
        return new Step(type, run != null && StringUtils.hasText(run.instituteId()) ? run : null);
    }

    /** Whether {@code error} is a sentence of {@link Step#check}. */
    public static boolean isRefusal(Object error) {
        return error instanceof String sentence && sentence.startsWith(REFUSED);
    }

    /** Puts a refused step into the run log, for the steps that write no entry of their own. */
    public void logRefusal(Map<String, Object> context, NodeType type, String sentence) {
        if (context.get("executionId") instanceof String executionId
                && context.get("currentNodeId") instanceof String nodeId) {
            String logId = executionLogger.startNodeExecution(executionId, nodeId, type, context);
            if (logId != null) {
                executionLogger.completeNodeExecution(logId, ExecutionLogStatus.FAILED, null, sentence);
            }
        }
    }

    /**
     * The institute {@code #names} reads a person's stored last name in: in enforce mode the workflow's own.
     * An expression is no step: what a step does with the answer is checked where the step acts.
     */
    public String forExpression(String given) {
        WorkflowRun run = ENFORCE.equals(mode) ? WorkflowRun.current() : null;
        return run != null && StringUtils.hasText(run.instituteId()) ? run.instituteId() : given;
    }

    /**
     * What a webhook brings into the run context: its JSON. The keys the engine gives a value itself
     * ({@link #ENGINE_KEYS}, and every key that starts with two underscores) are not taken from it in
     * enforce mode. In log mode {@code WORKFLOW_WEBHOOK_KEY key=...} says that one came.
     */
    public Map<String, Object> fromWebhook(String workflowId, Map<String, Object> payload) {
        Map<String, Object> context = payload == null ? new HashMap<>() : new HashMap<>(payload);
        if (OFF.equals(mode)) {
            return context;
        }
        Set<String> names = new TreeSet<>();
        context.keySet().stream().filter(StepInstituteGuard::isEngineKey)
                .forEach(key -> names.add(ENGINE_KEYS.contains(key) ? key : UNDERSCORES + "other"));
        names.forEach(name -> log.warn("WORKFLOW_WEBHOOK_KEY key={} workflowId={} mode={}", name, logId(workflowId), mode));
        if (ENFORCE.equals(mode)) {
            context.keySet().removeIf(StepInstituteGuard::isEngineKey);
        }
        return context;
    }

    private static boolean isEngineKey(String key) {
        return key != null && (key.startsWith(UNDERSCORES) || ENGINE_KEYS.contains(key));
    }

    /** Where a value came from: the query key or the key it was read from, and the parameter it is for. */
    private record Source(String what, String param) {
    }

    /** One run of a step. Used on the thread of the run only. */
    public final class Step {

        private final NodeType type;
        /** Null when nothing is looked at. */
        private final WorkflowRun run;

        /** Ids that were named and not looked up yet. */
        private final Map<Kind, Map<Source, Set<String>>> named = new EnumMap<>(Kind.class);
        private final Map<Kind, Set<String>> lookedUp = new EnumMap<>(Kind.class);
        private final Map<Kind, Set<String>> ofOthers = new EnumMap<>(Kind.class);

        /** Values that mean another institute and are not in a line yet. */
        private final Map<Source, Set<String>> others = new LinkedHashMap<>();
        private final Set<Source> written = new HashSet<>();
        private boolean lookupFailed;
        private String refusal;

        private Step(NodeType type, WorkflowRun run) {
            this.type = type;
            this.run = run;
        }

        /** {@link #institute(String, String, String)} for the step's own {@code instituteId}. */
        public String institute(String what, String given) {
            return institute(what, PrebuiltQueryInputs.INSTITUTE, given);
        }

        /**
         * The institute the step acts for: the workflow's own. In log mode, and outside a run, it is
         * {@code given} as it came.
         *
         * @param what  the key {@code given} was read from
         * @param param the step's parameter it is for
         */
        public String institute(String what, String param, String given) {
            if (run == null) {
                return given;
            }
            if (StringUtils.hasText(given) && !run.instituteId().equals(given.trim())) {
                other(new Source(what, param), given.trim());
            }
            return enforced() ? run.instituteId() : given;
        }

        /** {@link #institute(String, String)} for the first of these keys that has a value in {@code context}. */
        public String institute(Map<String, Object> context, String... keys) {
            String what = null;
            String given = null;
            for (String key : keys) {
                what = key;
                given = (String) context.get(key);
                if (StringUtils.hasText(given)) {
                    break;
                }
            }
            return institute(what, given);
        }

        /**
         * A record the step reads, changes or uses.
         *
         * @param value an id, several separated by commas, or a collection of ids
         */
        public void uses(String what, String param, Kind kind, Object value) {
            if (run == null || lookupFailed) {
                return;
            }
            Set<String> ids = new LinkedHashSet<>();
            addIds(ids, value);
            if (kind == Kind.PERSON) {
                ids.removeAll(run.people());
            } else if (kind == Kind.WORKFLOW) {
                ids.remove(run.workflowId());
            }
            if (!ids.isEmpty()) {
                named.computeIfAbsent(kind, k -> new LinkedHashMap<>())
                        .computeIfAbsent(new Source(what, param), s -> new LinkedHashSet<>()).addAll(ids);
            }
        }

        /** {@link #uses} for the first of these keys that has a value in the run context. */
        public void usesFirstOf(Map<String, Object> context, String param, Kind kind, String... keys) {
            for (String key : keys) {
                String value = context.get(key) == null ? "" : String.valueOf(context.get(key));
                if (!value.isBlank() && !"null".equals(value)) {
                    uses(key, param, kind, value);
                    return;
                }
            }
        }

        /**
         * What a ready-made query is given: the institute, and the records {@link PrebuiltQueryInputs} lists
         * for its key. In enforce mode the workflow's own institute is put into {@code parameters} where they
         * have the parameter, and for a query that answers rows of every institute without it.
         */
        public void query(String key, Map<String, Object> parameters) {
            PrebuiltQueryInputs.Entry entry = run == null ? null : PrebuiltQueryInputs.of(key);
            if (entry == null) {
                return;
            }
            boolean given = parameters.containsKey(PrebuiltQueryInputs.INSTITUTE);
            boolean needed = entry.rows() == PrebuiltQueryInputs.Rows.OF_THE_INSTITUTE_OR_ALL;
            if (given || needed) {
                Object value = parameters.get(PrebuiltQueryInputs.INSTITUTE);
                String institute = institute(key, value == null ? null : String.valueOf(value));
                if (enforced()) {
                    parameters.put(PrebuiltQueryInputs.INSTITUTE, institute);
                } else if (needed && (!given || (value != null && String.valueOf(value).isBlank()))) {
                    other(new Source(key, PrebuiltQueryInputs.INSTITUTE), "every institute");
                }
            }
            for (PrebuiltQueryInputs.Given named : entry.given(parameters)) {
                uses(key, named.parameter(), named.kind(), named.value());
            }
        }

        /**
         * Looks up the records named since the last call and writes the lines.
         *
         * @return in enforce mode the sentence the step fails with; null when it may act
         */
        public String check() {
            if (run == null) {
                return null;
            }
            lookUp();
            others.forEach((source, values) -> {
                if (written.add(source)) {
                    log.warn("WORKFLOW_OTHER_INSTITUTE step={} what={} param={} workflowId={} instituteId={} mode={}{}",
                            type, source.what(), source.param(), logId(run.workflowId()), logId(run.instituteId()),
                            mode, values.size() > 1 ? " count=" + values.size() : "");
                }
                if (refusal == null) {
                    refusal = REFUSED + "its " + source.param() + (PrebuiltQueryInputs.INSTITUTE.equals(source.param())
                            ? " is another institute than the one this workflow belongs to."
                            : " names a record of another institute than the one this workflow belongs to.");
                }
            });
            others.clear();
            if (lookupFailed && refusal == null) {
                refusal = NOT_CHECKED;
            }
            return enforced() ? refusal : null;
        }

        /**
         * {@link #check} for one of the items a step goes through. In log mode it does nothing: the records
         * of all items are looked up together by the {@link #check} after the last one.
         */
        public String checkItem() {
            return enforced() ? check() : null;
        }

        /** Whether a step that names another institute is kept from acting, so that its records are worth reading ahead. */
        public boolean enforced() {
            return run != null && ENFORCE.equals(mode);
        }

        private void other(Source source, String value) {
            others.computeIfAbsent(source, s -> new HashSet<>()).add(value);
        }

        private void lookUp() {
            named.forEach((kind, bySource) -> {
                Set<String> known = lookedUp.computeIfAbsent(kind, k -> new HashSet<>());
                Set<String> elsewhere = ofOthers.computeIfAbsent(kind, k -> new HashSet<>());
                Set<String> ids = new LinkedHashSet<>();
                bySource.values().forEach(ids::addAll);
                ids.removeAll(known);
                if (!ids.isEmpty() && !lookupFailed && !paused()) {
                    try {
                        elsewhere.addAll(records.ofOtherInstitutes(kind, ids, run.instituteId()));
                        known.addAll(ids);
                    } catch (RuntimeException e) {
                        lookupFailed = true;
                        pausedUntil = clock.getAsLong() + PAUSE_MS;
                        Source first = bySource.keySet().iterator().next();
                        log.warn("WORKFLOW_INSTITUTE_LOOKUP_FAILED step={} what={} param={} workflowId={} instituteId={} error={} mode={}",
                                type, first.what(), first.param(), logId(run.workflowId()), logId(run.instituteId()),
                                e.getClass().getSimpleName(), mode);
                    }
                }
                bySource.forEach((source, values) -> values.stream().filter(elsewhere::contains)
                        .forEach(id -> other(source, id)));
            });
            named.clear();
        }

        private boolean paused() {
            return !enforced() && clock.getAsLong() < pausedUntil;
        }
    }

    private static void addIds(Set<String> ids, Object value) {
        if (value instanceof Collection<?> several) {
            several.forEach(one -> addIds(ids, one));
        } else if (value != null) {
            for (String id : String.valueOf(value).split(",")) {
                // A query cuts blanks off with one or the other, and they do not agree on every blank.
                ids.add(id.trim());
                ids.add(id.strip());
            }
            ids.remove("");
        }
    }

    /** An id as the lines write it: letters, digits, {@code _} and {@code -}; else {@code invalid}. */
    private static String logId(String id) {
        return id != null && id.matches("[A-Za-z0-9_-]{1,64}") ? id : "invalid";
    }
}
