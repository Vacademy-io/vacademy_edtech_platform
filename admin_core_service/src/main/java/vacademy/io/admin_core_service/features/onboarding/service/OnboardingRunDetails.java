package vacademy.io.admin_core_service.features.onboarding.service;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.onboarding.dto.OnboardingInstanceDTO;
import vacademy.io.admin_core_service.features.onboarding.dto.OnboardingStepInstanceDTO;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * What somebody needs to recognise a run in a list: the flow's name, the steps still ahead and the
 * application it belongs to. Also puts the list in reading order: open runs first, then the newest.
 */
@Component
@RequiredArgsConstructor
public class OnboardingRunDetails {

    private final NamedParameterJdbcTemplate jdbc;

    private record Step(String id, int order, String name, String type) {
    }

    public List<OnboardingInstanceDTO> describe(List<OnboardingInstanceDTO> runs) {
        if (runs.isEmpty()) return runs;
        List<String> flowIds = runs.stream().map(OnboardingInstanceDTO::getFlowId).distinct().toList();
        Map<String, String> flowNames = new HashMap<>();
        jdbc.query("SELECT id, name FROM onboarding_flow WHERE id IN (:ids)", new MapSqlParameterSource("ids", flowIds),
                rs -> { flowNames.put(rs.getString("id"), rs.getString("name")); });
        Map<String, List<Step>> steps = new HashMap<>();
        jdbc.query("""
                SELECT id, flow_id, step_order, step_name, step_type FROM onboarding_step
                WHERE flow_id IN (:ids) AND status = 'ACTIVE' ORDER BY step_order
                """, new MapSqlParameterSource("ids", flowIds), rs -> {
            steps.computeIfAbsent(rs.getString("flow_id"), k -> new ArrayList<>()).add(new Step(rs.getString("id"),
                    rs.getInt("step_order"), rs.getString("step_name"), rs.getString("step_type")));
        });
        Map<String, OnboardingInstanceDTO.Application> applications = applications(
                runs.stream().map(OnboardingInstanceDTO::getId).toList());
        for (OnboardingInstanceDTO run : runs) {
            run.setFlowName(flowNames.get(run.getFlowId()));
            run.setApplication(applications.get(run.getId()));
            run.setUpcomingSteps("IN_PROGRESS".equals(run.getStatus())
                    ? upcoming(run, steps.getOrDefault(run.getFlowId(), List.of())) : List.of());
        }
        return runs.stream().sorted(Comparator
                .comparing((OnboardingInstanceDTO r) -> !"IN_PROGRESS".equals(r.getStatus()))
                .thenComparing(OnboardingInstanceDTO::getStartedAt, Comparator.nullsLast(Comparator.<Date>reverseOrder())))
                .toList();
    }

    /** The flow's steps after the furthest one this run has reached. */
    private static List<OnboardingInstanceDTO.UpcomingStep> upcoming(OnboardingInstanceDTO run, List<Step> flowSteps) {
        Set<String> reached = run.getStepInstances() == null ? Set.of()
                : run.getStepInstances().stream().map(OnboardingStepInstanceDTO::getStepId).collect(Collectors.toSet());
        int furthest = flowSteps.stream().filter(s -> reached.contains(s.id())).mapToInt(Step::order).max().orElse(Integer.MIN_VALUE);
        return flowSteps.stream().filter(s -> !reached.contains(s.id()) && s.order() > furthest)
                .map(s -> new OnboardingInstanceDTO.UpcomingStep(s.name(), s.type())).toList();
    }

    /** Course names only: what was decided on each is not for every reader. */
    private Map<String, OnboardingInstanceDTO.Application> applications(List<String> runIds) {
        Map<String, OnboardingInstanceDTO.Application> out = new HashMap<>();
        jdbc.query("""
                SELECT a.onboarding_instance_id, a.number, i.name AS intake_name, p.package_name, l.level_name
                FROM admission_application a
                JOIN intake i ON i.id = a.intake_id
                LEFT JOIN admission_application_choice c ON c.application_id = a.id
                LEFT JOIN intake_programme ip ON ip.id = c.programme_id
                LEFT JOIN package p ON p.id = ip.package_id
                LEFT JOIN level l ON l.id = ip.level_id
                WHERE a.onboarding_instance_id IN (:ids)
                ORDER BY a.number, c.preference
                """, new MapSqlParameterSource("ids", runIds), rs -> {
            OnboardingInstanceDTO.Application application = out.computeIfAbsent(rs.getString("onboarding_instance_id"),
                    k -> silently(() -> new OnboardingInstanceDTO.Application(rs.getLong("number"), rs.getString("intake_name"), new ArrayList<>())));
            String course = rs.getString("package_name");
            if (!StringUtils.hasText(course)) return;
            String level = rs.getString("level_name");
            application.courses().add(StringUtils.hasText(level) && !"DEFAULT".equalsIgnoreCase(level) ? course + " · " + level : course);
        });
        return out;
    }

    private interface Reading<T> {
        T get() throws java.sql.SQLException;
    }

    private static <T> T silently(Reading<T> reading) {
        try {
            return reading.get();
        } catch (java.sql.SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Has a place in a batch here already, so nothing in a new run should keep them out of their account. */
    public boolean isLearner(String instituteId, String userId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM student_session_institute_group_mapping
                               WHERE institute_id = :instituteId AND user_id = :userId AND status = 'ACTIVE')
                """, new MapSqlParameterSource("instituteId", instituteId).addValue("userId", userId), Boolean.class));
    }
}
