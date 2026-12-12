package vacademy.io.admin_core_service.features.class_timetable.planner;

import ai.timefold.solver.core.api.score.analysis.ScoreAnalysis;
import ai.timefold.solver.core.api.score.buildin.hardmediumsoft.HardMediumSoftScore;
import ai.timefold.solver.core.api.solver.SolutionManager;
import ai.timefold.solver.core.api.solver.Solver;
import ai.timefold.solver.core.api.solver.SolverFactory;
import ai.timefold.solver.core.config.solver.SolverConfig;
import ai.timefold.solver.core.config.solver.termination.TerminationConfig;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import vacademy.io.admin_core_service.features.class_timetable.planner.PlannerDtos.*;
import vacademy.io.admin_core_service.features.class_timetable.planner.domain.Lesson;
import vacademy.io.admin_core_service.features.class_timetable.planner.domain.Plan;
import vacademy.io.admin_core_service.features.class_timetable.planner.domain.PlanRules;
import vacademy.io.common.exceptions.VacademyException;

import java.util.*;
import java.util.concurrent.Semaphore;

/**
 * Runs the constraint solver on one week. A plan is {@code complete} only when no hard rule is broken and nothing is
 * left out; anything else comes back with what was left out, never with a clash hidden in it.
 */
@Slf4j
@Component
public class PlannerSolver {

    static final int DEFAULT_SECONDS = 20;
    static final int MAX_SECONDS = 60;
    static final int MAX_LESSONS = 3000;
    /** Solving is CPU-heavy: at most two at a time on one server. */
    private final Semaphore running = new Semaphore(2);

    private final SolverConfig baseConfig = new SolverConfig()
            .withSolutionClass(Plan.class)
            .withEntityClasses(Lesson.class)
            .withConstraintProviderClass(PlanRules.class);
    private final SolverFactory<Plan> scoringFactory = SolverFactory.create(baseConfig.copyConfig()
            .withTerminationSpentLimit(java.time.Duration.ofSeconds(1)));

    public CheckResult check(PlanInput input) {
        validate(input);
        return PlanCheck.check(input);
    }

    public PlanResult solve(PlanInput input) {
        validate(input);
        CheckResult check = PlanCheck.check(input);
        PlanBuilder.Built built = PlanBuilder.build(input);
        if (built.plan().getLessons().size() > MAX_LESSONS) {
            throw new VacademyException(HttpStatus.BAD_REQUEST,
                    "A plan can hold at most " + MAX_LESSONS + " periods a week. Plan fewer batches at a time.");
        }
        if (!running.tryAcquire()) {
            throw new VacademyException(HttpStatus.TOO_MANY_REQUESTS,
                    "The planner is busy with other timetables. Try again in a minute.");
        }
        long started = System.currentTimeMillis();
        try {
            int seconds = input.seconds() == null ? DEFAULT_SECONDS
                    : Math.max(2, Math.min(MAX_SECONDS, input.seconds()));
            SolverConfig config = baseConfig.copyConfig().withTerminationConfig(new TerminationConfig()
                    .withSpentLimit(java.time.Duration.ofSeconds(seconds))
                    .withUnimprovedSpentLimit(java.time.Duration.ofSeconds(Math.min(8, seconds))));
            Solver<Plan> solver = SolverFactory.<Plan>create(config).buildSolver();
            Plan solved = built.plan().getLessons().isEmpty() ? built.plan() : solver.solve(built.plan());
            return result(solved, built, check, System.currentTimeMillis() - started);
        } finally {
            running.release();
        }
    }

    private PlanResult result(Plan solved, PlanBuilder.Built built, CheckResult check, long millis) {
        Map<String, Integer> broken = new TreeMap<>();
        Map<String, Integer> quality = new TreeMap<>();
        if (!solved.getLessons().isEmpty()) {
            SolutionManager<Plan, HardMediumSoftScore> manager = SolutionManager.create(scoringFactory);
            ScoreAnalysis<HardMediumSoftScore> analysis = manager.analyze(solved);
            analysis.constraintMap().values().forEach(c -> {
                HardMediumSoftScore s = c.score();
                int matches = c.matches() == null ? 0 : c.matches().size();
                if (s.hardScore() < 0) {
                    broken.put(c.constraintRef().constraintName(), matches);
                } else if (s.softScore() < 0) {
                    String name = c.constraintRef().constraintName();
                    quality.put(name, -s.softScore() / PlanRules.SOFT_WEIGHT.getOrDefault(name, 1));
                }
            });
        }
        List<LeftOut> leftOut = PlanBuilder.leftOut(solved, built.noTeacher());
        List<Placement> placements = PlanBuilder.placements(solved);
        if (!broken.isEmpty()) {
            // Never hand back a week with a clash in it: drop the placements, keep the report.
            log.warn("class_planner.hard_rules_broken {}", broken);
            placements = List.of();
        }
        List<Problem> problems = new ArrayList<>(check.problems());
        built.unusableLocks().forEach(l -> problems.add(new Problem(ProblemKind.LOCK_UNUSABLE, l.subject(),
                l.batchId(), l.teacherId(), null, null)));
        CheckResult fullCheck = new CheckResult(problems.isEmpty(), problems, check.subjects(), check.batches());
        boolean complete = broken.isEmpty() && leftOut.isEmpty() && built.unusableLocks().isEmpty();
        return new PlanResult(complete, placements, leftOut, broken, quality, fullCheck, millis);
    }

    static void validate(PlanInput in) {
        if (in == null || in.days() == null || in.days().isEmpty() || in.periods() == null
                || in.periods().isEmpty()) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "Choose the working days and the periods first");
        }
        if (in.days().size() > 7 || in.periods().size() > 20) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "A week has at most 7 days and 20 periods a day");
        }
        if (in.batches() == null || in.batches().isEmpty() || in.teachers() == null) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "Add the batches and teachers to plan");
        }
        Set<String> seen = new HashSet<>();
        for (BatchInput b : in.batches()) {
            if (b.batchId() == null || !seen.add(b.batchId()) || b.needs() == null) {
                throw new VacademyException(HttpStatus.BAD_REQUEST, "Each batch can be added once, with its subjects");
            }
            for (SubjectNeed n : b.needs()) {
                if (n.subject() == null || n.subject().isBlank() || n.perWeek() < 0 || n.perWeek() > 140) {
                    throw new VacademyException(HttpStatus.BAD_REQUEST, "Each subject needs a name and periods a week");
                }
            }
        }
        Set<String> teacherIds = new HashSet<>();
        for (TeacherInput t : in.teachers()) {
            if (t.userId() == null || !teacherIds.add(t.userId())) {
                throw new VacademyException(HttpStatus.BAD_REQUEST, "Each teacher can be added once");
            }
        }
    }
}
