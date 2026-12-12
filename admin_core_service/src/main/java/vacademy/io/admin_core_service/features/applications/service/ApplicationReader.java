package vacademy.io.admin_core_service.features.applications.service;

import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.applications.dto.ApplicationDTO;
import vacademy.io.admin_core_service.features.applications.dto.ApplicationIntakeDTO;
import vacademy.io.admin_core_service.features.applications.dto.ChoiceDTO;
import vacademy.io.admin_core_service.features.applications.dto.MeritRowDTO;
import vacademy.io.admin_core_service.features.applications.entity.Decision;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.common.auth.dto.UserDTO;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Applications as staff see them. Progress and people come from the onboarding run, so nothing here can go stale. */
@Service
@RequiredArgsConstructor
public class ApplicationReader {

    private static final String APPLICATIONS = """
            WITH app AS (
                SELECT a.id, a.number, a.intake_id, i.name AS intake_name, a.onboarding_instance_id, a.created_at,
                       COALESCE(NULLIF(run.resolved_subject_user_id, ''), run.subject_user_id) AS person_id,
                       run.subject_user_id, st.step_name,
                       CASE
                           WHEN run.status IN ('CANCELLED', 'ABANDONED') THEN 'CLOSED'
                           WHEN c.enrolled > 0 THEN 'ENROLLED'
                           WHEN c.accepted > 0 THEN 'ACCEPTED'
                           WHEN run.status = 'COMPLETED' THEN 'COMPLETED'
                           WHEN c.offered > 0 THEN 'OFFERED'
                           WHEN c.waitlisted > 0 THEN 'WAITLISTED'
                           WHEN c.expired > 0 THEN 'OFFER_EXPIRED'
                           WHEN c.pending = 0 AND c.declined > 0 THEN 'DECLINED'
                           WHEN c.pending = 0 AND c.choices > 0 THEN 'NOT_SELECTED'
                           ELSE 'IN_PROGRESS'
                       END AS state
                FROM admission_application a
                JOIN intake i ON i.id = a.intake_id
                JOIN onboarding_instance run ON run.id = a.onboarding_instance_id
                LEFT JOIN onboarding_step st ON st.id = run.current_step_id
                CROSS JOIN LATERAL (
                    SELECT COUNT(*) AS choices,
                           COUNT(*) FILTER (WHERE decision = 'PENDING') AS pending,
                           COUNT(*) FILTER (WHERE decision = 'OFFERED' AND (offer_expires_on IS NULL OR offer_expires_on >= :today)) AS offered,
                           COUNT(*) FILTER (WHERE decision = 'OFFERED' AND offer_expires_on < :today) AS expired,
                           COUNT(*) FILTER (WHERE decision = 'WAITLISTED') AS waitlisted,
                           COUNT(*) FILTER (WHERE decision = 'DECLINED') AS declined,
                           COUNT(*) FILTER (WHERE decision = 'ACCEPTED') AS accepted,
                           COUNT(*) FILTER (WHERE decision = 'ENROLLED') AS enrolled
                    FROM admission_application_choice WHERE application_id = a.id
                ) c
                WHERE a.institute_id = :instituteId
            )
            """;

    private final NamedParameterJdbcTemplate jdbc;
    private final AuthService authService;

    public static LocalDate today() {
        return LocalDate.now();
    }

    /** Intakes that take applications, or took some before. */
    public List<ApplicationIntakeDTO> intakes(String instituteId, Function<String, FlowAccess> access, Collection<String> centreIds) {
        MapSqlParameterSource params = params(instituteId);
        Map<String, List<ApplicationIntakeDTO.Programme>> programmes = new HashMap<>();
        jdbc.query("""
                SELECT ip.id, ip.intake_id, ip.seats, p.package_name, l.level_name, MAX(dept.name) AS department_name,
                       COUNT(c.id) FILTER (WHERE run.status NOT IN ('CANCELLED', 'ABANDONED') AND c.decision <> 'RELEASED') AS applicants,
                       COUNT(c.id) FILTER (WHERE run.status = 'IN_PROGRESS' AND c.decision = 'OFFERED'
                                             AND (c.offer_expires_on IS NULL OR c.offer_expires_on >= :today)) AS offered,
                       COUNT(c.id) FILTER (WHERE run.status NOT IN ('CANCELLED', 'ABANDONED') AND c.decision IN ('ACCEPTED', 'ENROLLED')) AS accepted,
                       COUNT(c.id) FILTER (WHERE run.status = 'IN_PROGRESS' AND c.decision = 'WAITLISTED') AS waitlisted
                FROM intake i
                JOIN intake_programme ip ON ip.intake_id = i.id
                LEFT JOIN package p ON p.id = ip.package_id
                LEFT JOIN level l ON l.id = ip.level_id
                LEFT JOIN department_course dco ON dco.package_id = ip.package_id AND dco.institute_id = i.institute_id
                LEFT JOIN hr_department dept ON dept.id = dco.department_id AND COALESCE(dept.status, 'ACTIVE') = 'ACTIVE'
                LEFT JOIN admission_application_choice c ON c.programme_id = ip.id
                LEFT JOIN admission_application a ON a.id = c.application_id
                LEFT JOIN onboarding_instance run ON run.id = a.onboarding_instance_id
                WHERE i.institute_id = :instituteId
                GROUP BY ip.id, p.package_name, l.level_name
                HAVING ip.status = 'ACTIVE' OR COUNT(c.id) > 0
                ORDER BY ip.display_order
                """, params, rs -> {
            programmes.computeIfAbsent(rs.getString("intake_id"), k -> new ArrayList<>()).add(new ApplicationIntakeDTO.Programme(
                    rs.getString("id"), rs.getString("package_name"), rs.getString("level_name"), (Integer) rs.getObject("seats"),
                    rs.getLong("applicants"), rs.getLong("offered"), rs.getLong("accepted"), rs.getLong("waitlisted"),
                    rs.getString("department_name")));
        });
        List<ApplicationIntakeDTO> out = new ArrayList<>();
        jdbc.query("""
                SELECT i.id, i.name, i.status, i.sub_org_id, i.application_flow_id, i.application_max_choices, f.name AS flow_name,
                       (SELECT COUNT(*) FROM admission_application a WHERE a.intake_id = i.id) AS applications
                FROM intake i LEFT JOIN onboarding_flow f ON f.id = i.application_flow_id
                WHERE i.institute_id = :instituteId
                  AND (i.application_flow_id IS NOT NULL OR EXISTS (SELECT 1 FROM admission_application a WHERE a.intake_id = i.id))
                ORDER BY i.status, i.created_at DESC
                """, params, rs -> {
            String centreId = rs.getString("sub_org_id");
            if (!centreIds.isEmpty() && (centreId == null || !centreIds.contains(centreId))) return;
            String flowId = rs.getString("application_flow_id");
            FlowAccess can = flowId == null ? FlowAccess.NONE : access.apply(flowId);
            if (!can.view()) return;
            out.add(new ApplicationIntakeDTO(rs.getString("id"), rs.getString("name"), rs.getString("status"), flowId,
                    rs.getString("flow_name"), rs.getInt("application_max_choices"), can.hasSelection(), can.decide(),
                    rs.getLong("applications"), programmes.getOrDefault(rs.getString("id"), List.of())));
        });
        return out;
    }

    public record FlowAccess(boolean view, boolean decide, boolean hasSelection) {
        public static final FlowAccess NONE = new FlowAccess(false, false, false);
    }

    private static final String WANTS_PROGRAMME = """
            AND EXISTS (SELECT 1 FROM admission_application_choice c WHERE c.application_id = app.id
                          AND c.programme_id = :programmeId AND c.decision <> 'RELEASED')
            """;

    public Page<ApplicationDTO> page(String instituteId, String intakeId, String programmeId, String state, String search,
                                     int pageNo, int pageSize) {
        MapSqlParameterSource params = params(instituteId).addValue("intakeId", intakeId);
        StringBuilder where = new StringBuilder("WHERE app.intake_id = :intakeId\n");
        if (StringUtils.hasText(state)) {
            where.append("AND app.state = :state\n");
            params.addValue("state", state);
        }
        if (StringUtils.hasText(programmeId)) {
            where.append(WANTS_PROGRAMME);
            params.addValue("programmeId", programmeId);
        }
        if (StringUtils.hasText(search)) {
            where.append("""
                    AND (CAST(app.number AS TEXT) = :exact
                         OR EXISTS (SELECT 1 FROM audience_response r
                                    WHERE (r.user_id IN (app.person_id, app.subject_user_id) OR r.student_user_id = app.person_id)
                                      AND (r.parent_name ILIKE :like OR r.parent_email ILIKE :like OR r.parent_mobile LIKE :like))
                         OR EXISTS (SELECT 1 FROM student s WHERE s.user_id IN (app.person_id, app.subject_user_id)
                                      AND (s.full_name ILIKE :like OR s.email ILIKE :like OR s.mobile_number LIKE :like)))
                    """);
            String text = search.trim();
            params.addValue("exact", text.replace("#", ""))
                    .addValue("like", "%" + text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%");
        }
        PageRequest page = PageRequest.of(Math.max(pageNo, 0), Math.min(Math.max(pageSize, 1), 200));
        Long total = jdbc.queryForObject(APPLICATIONS + "SELECT COUNT(*) FROM app " + where, params, Long.class);
        if (total == null || total == 0) return new PageImpl<>(List.of(), page, 0);
        params.addValue("limit", page.getPageSize()).addValue("offset", page.getOffset());
        return new PageImpl<>(read(APPLICATIONS + "SELECT * FROM app " + where
                + " ORDER BY app.number DESC LIMIT :limit OFFSET :offset", params), page, total);
    }

    /** How many are in each state, for the counts above the list. */
    public Map<String, Long> states(String instituteId, String intakeId, String programmeId) {
        Map<String, Long> out = new HashMap<>();
        boolean one = StringUtils.hasText(programmeId);
        jdbc.query(APPLICATIONS + "SELECT app.state, COUNT(*) AS n FROM app WHERE app.intake_id = :intakeId\n"
                        + (one ? WANTS_PROGRAMME : "") + "GROUP BY app.state",
                params(instituteId).addValue("intakeId", intakeId).addValue("programmeId", programmeId), rs -> {
                    out.put(rs.getString("state"), rs.getLong("n"));
                });
        return out;
    }

    public List<ApplicationDTO> ofPerson(String instituteId, String userId) {
        return read(APPLICATIONS + " SELECT * FROM app WHERE :userId IN (app.person_id, app.subject_user_id) ORDER BY app.number DESC",
                params(instituteId).addValue("userId", userId));
    }

    private List<ApplicationDTO> read(String sql, MapSqlParameterSource params) {
        List<ApplicationDTO> found = jdbc.query(sql, params, (rs, n) -> new ApplicationDTO(rs.getString("id"), rs.getLong("number"),
                rs.getString("intake_id"), rs.getString("intake_name"), rs.getString("onboarding_instance_id"),
                rs.getString("person_id"), null, null, null, rs.getString("state"), rs.getString("step_name"),
                rs.getTimestamp("created_at"), List.of()));
        if (found.isEmpty()) return found;
        Map<String, List<ChoiceDTO>> choices = choices(found.stream().map(ApplicationDTO::id).toList());
        Map<String, UserDTO> people = people(found.stream().map(ApplicationDTO::userId).distinct().toList());
        return found.stream().map(a -> {
            UserDTO u = people.get(a.userId());
            return new ApplicationDTO(a.id(), a.number(), a.intakeId(), a.intakeName(), a.onboardingInstanceId(), a.userId(),
                    u == null ? null : u.getFullName(), u == null ? null : u.getEmail(), u == null ? null : u.getMobileNumber(),
                    a.state(), a.currentStepName(), a.createdAt(), choices.getOrDefault(a.id(), List.of()));
        }).toList();
    }

    public Map<String, List<ChoiceDTO>> choices(Collection<String> applicationIds) {
        Map<String, List<ChoiceDTO>> out = new HashMap<>();
        if (applicationIds.isEmpty()) return out;
        jdbc.query("""
                SELECT c.*, p.package_name, l.level_name
                FROM admission_application_choice c
                JOIN intake_programme ip ON ip.id = c.programme_id
                LEFT JOIN package p ON p.id = ip.package_id
                LEFT JOIN level l ON l.id = ip.level_id
                WHERE c.application_id IN (:ids) ORDER BY c.preference, c.id
                """, new MapSqlParameterSource("ids", applicationIds), rs -> {
            LocalDate expires = expires(rs);
            String decision = rs.getString("decision");
            out.computeIfAbsent(rs.getString("application_id"), k -> new ArrayList<>()).add(new ChoiceDTO(rs.getString("id"),
                    rs.getString("programme_id"), rs.getString("package_name"), rs.getString("level_name"), rs.getInt("preference"),
                    decision, expires, expired(decision, expires)));
        });
        return out;
    }

    /**
     * Everybody who wants this programme, best first. Closed applications and people who took another course are left out.
     * readyOnly keeps those who have reached the selection step, i.e. whose exams and interviews are done.
     */
    public Page<MeritRowDTO> merit(String programmeId, boolean readyOnly, int pageNo, int pageSize) {
        List<MeritRowDTO> rows = jdbc.query("""
                SELECT a.id, a.number, a.onboarding_instance_id, c.preference, c.decision, c.offer_expires_on, st.step_name,
                       COALESCE(NULLIF(run.resolved_subject_user_id, ''), run.subject_user_id) AS person_id,
                       (c.decision <> 'PENDING' OR COALESCE(st.step_type, '') = 'SELECTION') AS ready
                FROM admission_application_choice c
                JOIN admission_application a ON a.id = c.application_id
                JOIN onboarding_instance run ON run.id = a.onboarding_instance_id
                LEFT JOIN onboarding_step st ON st.id = run.current_step_id
                WHERE c.programme_id = :programmeId AND c.decision <> 'RELEASED' AND run.status NOT IN ('CANCELLED', 'ABANDONED')
                """, new MapSqlParameterSource("programmeId", programmeId), (rs, n) -> {
            LocalDate expires = expires(rs);
            return new MeritRowDTO(null, null, rs.getString("id"), rs.getLong("number"), rs.getString("onboarding_instance_id"),
                    rs.getString("person_id"), null, rs.getInt("preference"), rs.getString("decision"), expires,
                    expired(rs.getString("decision"), expires), rs.getString("step_name"), rs.getBoolean("ready"), List.of());
        });
        if (readyOnly) rows = rows.stream().filter(MeritRowDTO::ready).toList();
        List<MeritRowDTO> ranked = MeritOrder.rank(rows, marks(rows.stream().map(MeritRowDTO::onboardingInstanceId).toList()));

        PageRequest page = PageRequest.of(Math.max(pageNo, 0), Math.min(Math.max(pageSize, 1), 200));
        List<MeritRowDTO> shown = ranked.stream().skip(page.getOffset()).limit(page.getPageSize()).toList();
        Map<String, UserDTO> people = people(shown.stream().map(MeritRowDTO::userId).distinct().toList());
        return new PageImpl<>(shown.stream().map(r -> {
            UserDTO u = people.get(r.userId());
            return new MeritRowDTO(r.rank(), r.score(), r.applicationId(), r.number(), r.onboardingInstanceId(), r.userId(),
                    u == null ? null : u.getFullName(), r.preference(), r.decision(), r.offerExpiresOn(), r.expired(),
                    r.currentStepName(), r.ready(), r.marks());
        }).toList(), page, ranked.size());
    }

    /** The exam and interview marks on these runs, in the order the steps were taken. */
    private Map<String, List<MeritRowDTO.Mark>> marks(List<String> runIds) {
        Map<String, List<MeritRowDTO.Mark>> out = new LinkedHashMap<>();
        if (runIds.isEmpty()) return out;
        jdbc.query("""
                SELECT si.onboarding_instance_id, s.step_type, s.step_name, s.step_type_config, si.step_data
                FROM onboarding_step_instance si JOIN onboarding_step s ON s.id = si.step_id
                WHERE si.onboarding_instance_id IN (:ids) AND s.step_type IN ('EXAM', 'INTERVIEW') AND si.step_data IS NOT NULL
                ORDER BY s.step_order
                """, new MapSqlParameterSource("ids", runIds), rs -> {
            Double percent = MeritOrder.percent(rs.getString("step_type"), rs.getString("step_type_config"), rs.getString("step_data"));
            if (percent != null) {
                out.computeIfAbsent(rs.getString("onboarding_instance_id"), k -> new ArrayList<>())
                        .add(new MeritRowDTO.Mark(rs.getString("step_name"), percent));
            }
        });
        return out;
    }

    private Map<String, UserDTO> people(List<String> userIds) {
        return userIds.isEmpty() ? Map.of() : authService.getUsersFromAuthServiceByUserIds(new ArrayList<>(userIds)).stream()
                .collect(Collectors.toMap(UserDTO::getId, Function.identity(), (a, b) -> a));
    }

    private static MapSqlParameterSource params(String instituteId) {
        return new MapSqlParameterSource("instituteId", instituteId).addValue("today", today());
    }

    private static LocalDate expires(ResultSet rs) throws SQLException {
        return rs.getObject("offer_expires_on", LocalDate.class);
    }

    private static boolean expired(String decision, LocalDate expires) {
        return Decision.OFFERED.name().equals(decision) && expires != null && expires.isBefore(today());
    }
}
