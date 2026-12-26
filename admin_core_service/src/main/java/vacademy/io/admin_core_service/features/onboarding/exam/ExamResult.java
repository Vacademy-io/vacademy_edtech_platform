package vacademy.io.admin_core_service.features.onboarding.exam;

import com.fasterxml.jackson.databind.node.ObjectNode;
import vacademy.io.admin_core_service.features.onboarding.steptype.StepData;

import java.util.Date;

/** Where one person stands on an exam step, worked out from what the step has recorded. */
final class ExamResult {

    static final String PREPARING = "PREPARING";
    static final String NOT_TAKEN = "NOT_TAKEN";
    /** Taken, with marks still to be given or released. */
    static final String MARKING = "MARKING";
    static final String BELOW_PASS = "BELOW_PASS";
    static final String PASSED = "PASSED";
    static final String LET_THROUGH = "LET_THROUGH";

    static final String ASSESSMENT = "assessment_id";
    static final String NAME = "assessment_name";
    static final String OPENS = "opens_at";
    static final String CLOSES = "closes_at";
    static final String PROBLEM = "problem";
    static final String MARKS = "marks";
    static final String MAX = "max_marks";
    static final String PERCENT = "percent";
    static final String FINAL = "final_attempts";
    static final String HELD = "held_attempts";
    /** Attempts already made when one more was given; a result counts again only after that. */
    static final String RETRY_AFTER = "retry_after";
    static final String REASON = "let_through_reason";

    private ExamResult() {
    }

    static String state(ExamStepConfig config, ObjectNode data) {
        if (StepData.text(data, REASON) != null) return LET_THROUGH;
        if (config.online() && !registered(config, data)) return PREPARING;
        if (passed(config, data)) return PASSED;
        if (config.online()) {
            int attempts = data.path(FINAL).asInt() + data.path(HELD).asInt();
            if (attempts <= data.path(RETRY_AFTER).asInt()) return NOT_TAKEN;
            return data.path(HELD).asInt() > 0 ? MARKING : BELOW_PASS;
        }
        return StepData.number(data, MARKS) == null ? NOT_TAKEN : BELOW_PASS;
    }

    /** How somebody did, and whether staff made an exception, is for the institute to tell them. */
    static String stateForFamily(ExamStepConfig config, ObjectNode data) {
        String state = state(config, data);
        return BELOW_PASS.equals(state) ? MARKING : LET_THROUGH.equals(state) ? PASSED : state;
    }

    /** Registered on the assessment the step names now, not on one it named before. */
    static boolean registered(ExamStepConfig config, ObjectNode data) {
        return config.assessmentId() != null && config.assessmentId().equals(StepData.text(data, ASSESSMENT));
    }

    static boolean passed(ExamStepConfig config, ObjectNode data) {
        boolean hasResult = config.online() ? data.path(FINAL).asInt() > 0 : StepData.number(data, MARKS) != null;
        if (!hasResult) return false;
        if (config.passPercent() == null) return true;
        Double percent = StepData.number(data, PERCENT);
        return percent != null && percent >= config.passPercent();
    }

    static void register(ObjectNode data, String assessmentId, String name, Date opensAt, Date closesAt) {
        data.removeAll();
        data.put(ASSESSMENT, assessmentId);
        data.put(NAME, name);
        if (opensAt != null) data.put(OPENS, opensAt.getTime());
        if (closesAt != null) data.put(CLOSES, closesAt.getTime());
    }

    static void score(ObjectNode data, Double marks, Double max, Double percent, long finals, long held) {
        data.put(MARKS, marks);
        data.put(MAX, max);
        data.put(PERCENT, percent);
        data.put(FINAL, finals);
        data.put(HELD, held);
    }

    static double percent(double marks, double max) {
        return Math.round(marks * 1000.0 / max) / 10.0;
    }

    static Date date(ObjectNode data, String key) {
        return data.path(key).isNumber() ? new Date(data.path(key).longValue()) : null;
    }
}
