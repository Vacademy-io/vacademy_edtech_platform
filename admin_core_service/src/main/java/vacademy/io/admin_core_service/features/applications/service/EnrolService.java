package vacademy.io.admin_core_service.features.applications.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.context.annotation.Lazy;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.applications.dto.EnrolOptionsDTO;
import vacademy.io.admin_core_service.features.applications.entity.AdmissionApplication;
import vacademy.io.admin_core_service.features.applications.entity.ApplicationChoice;
import vacademy.io.admin_core_service.features.applications.entity.Decision;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.admin_core_service.features.institute_learner.manager.StudentRegistrationManager;
import vacademy.io.admin_core_service.features.intake.entity.Intake;
import vacademy.io.admin_core_service.features.intake.repository.IntakeRepository;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingInstance;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingStep;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingStepInstance;
import vacademy.io.admin_core_service.features.onboarding.repository.OnboardingInstanceRepository;
import vacademy.io.admin_core_service.features.onboarding.service.OnboardingStudentCreationService;
import vacademy.io.admin_core_service.features.audience.service.UserLeadProfileService;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.exceptions.InvalidRequestException;
import vacademy.io.common.exceptions.ResourceNotFoundException;
import vacademy.io.common.institute.entity.Institute;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Which batches an applicant can join, and joining one. */
@Service
public class EnrolService {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final ApplicationDecisions decisions;
    private final IntakeRepository intakes;
    private final OnboardingInstanceRepository runs;
    private final OnboardingStudentCreationService students;
    private final InstituteRepository institutes;
    private final AuthService authService;
    private final UserLeadProfileService leadProfiles;
    private final NamedParameterJdbcTemplate jdbc;
    /** Lazy: it reaches the workflow engine, which has a node that starts onboarding, which comes back here. */
    private final StudentRegistrationManager registrations;
    private final EnrolFeePlans feePlans;
    private final vacademy.io.admin_core_service.features.elective.service.Electives electives;
    private final vacademy.io.admin_core_service.features.department.service.AcademicDepartments departments;

    public EnrolService(ApplicationDecisions decisions, IntakeRepository intakes, OnboardingInstanceRepository runs,
                        OnboardingStudentCreationService students, InstituteRepository institutes, AuthService authService,
                        @Lazy UserLeadProfileService leadProfiles, NamedParameterJdbcTemplate jdbc,
                        @Lazy StudentRegistrationManager registrations, EnrolFeePlans feePlans,
                        vacademy.io.admin_core_service.features.department.service.AcademicDepartments departments,
                        vacademy.io.admin_core_service.features.elective.service.Electives electives) {
        this.feePlans = feePlans;
        this.departments = departments;
        this.electives = electives;
        this.decisions = decisions;
        this.intakes = intakes;
        this.runs = runs;
        this.students = students;
        this.institutes = institutes;
        this.authService = authService;
        this.leadProfiles = leadProfiles;
        this.jdbc = jdbc;
        this.registrations = registrations;
    }

    /** On unless the flow says staff always choose. */
    public static boolean isAutomatic(OnboardingStep step) {
        try {
            return !StringUtils.hasText(step.getStepTypeConfig())
                    || MAPPER.readTree(step.getStepTypeConfig()).path("auto").asBoolean(true);
        } catch (Exception e) {
            return false;
        }
    }

    /** Every programme of the intake, as people do change their mind after paying; the one they took comes first. */
    public EnrolOptionsDTO options(OnboardingStepInstance stepInstance, OnboardingStep step) {
        AdmissionApplication application = decisions.ofRun(stepInstance.getOnboardingInstanceId()).orElse(null);
        if (application == null) return new EnrolOptionsDTO(false, List.of(), isAutomatic(step), null);
        Optional<ApplicationChoice> joined = decisions.choicesOf(application.getId()).stream()
                .filter(c -> c.getDecision() == Decision.ENROLLED).findFirst();
        String joinedName = joined.map(ApplicationChoice::getPackageSessionId).map(this::batchName).orElse(null);
        return new EnrolOptionsDTO(true, programmes(application), isAutomatic(step), joinedName);
    }

    public Optional<String> onlyBatch(OnboardingStepInstance stepInstance) {
        List<EnrolOptionsDTO.Batch> batches = decisions.ofRun(stepInstance.getOnboardingInstanceId())
                .map(a -> programmes(a).stream().filter(EnrolOptionsDTO.Programme::chosen)
                        .flatMap(p -> p.batches().stream()).toList())
                .orElse(List.of());
        // With several fee plans on the batch somebody has to say which, so it waits for staff.
        // The same when the plan has optional parts: somebody has to ask the family what they take.
        if (batches.size() != 1) return Optional.empty();
        List<EnrolOptionsDTO.FeePlan> plans = batches.get(0).feePlans();
        boolean nothingToAsk = plans.isEmpty() || (plans.size() == 1 && plans.get(0).options().isEmpty());
        return nothingToAsk ? Optional.of(batches.get(0).id()) : Optional.empty();
    }

    /** The fee plans one batch is offered on, for the person choosing where this run enrols. */
    public List<EnrolOptionsDTO.FeePlan> feePlansOf(OnboardingStepInstance stepInstance, String batchId) {
        OnboardingInstance run = runs.findById(stepInstance.getOnboardingInstanceId())
                .orElseThrow(() -> new ResourceNotFoundException("Onboarding not found"));
        requireOwnBatch(run.getInstituteId(), batchId);
        return feePlans.offered(batchId);
    }

    /** Inside the transaction that completes the step. */
    public void enrol(OnboardingStepInstance stepInstance, String batchId, String feePlanId, List<String> feeOptionIds,
                      List<String> electiveSubjectIds, String actorUserId) {
        OnboardingInstance run = runs.findById(stepInstance.getOnboardingInstanceId())
                .orElseThrow(() -> new ResourceNotFoundException("Onboarding not found"));
        requireOwnBatch(run.getInstituteId(), batchId);
        String planId = feePlans.choose(batchId, feePlanId);
        AdmissionApplication application = decisions.ofRun(run.getId()).orElse(null);
        String centreId = null;
        if (application != null) {
            String programmeId = programmes(application).stream()
                    .filter(p -> p.batches().stream().anyMatch(b -> b.id().equals(batchId)))
                    .map(EnrolOptionsDTO.Programme::id).findFirst()
                    .orElseThrow(() -> new InvalidRequestException("That batch is not part of the intake they applied to."));
            centreId = intakes.findById(application.getIntakeId()).map(Intake::getSubOrgId).orElse(null);
            decisions.enrolled(application, programmeId, batchId);
        }
        // A department that collects its own fees does so as a centre; an intake's own centre comes first.
        if (!StringUtils.hasText(centreId)) {
            centreId = departments.centreOfBatch(run.getInstituteId(), batchId).orElse(null);
        }
        boolean joined = students.createStudentIfAbsent(stepInstance, batchId, centreId);
        String userId = run.getEffectiveSubjectUserId();
        leadProfiles.markConvertedIfExists(run.getSubjectUserId(), run.getInstituteId());
        if (!userId.equals(run.getSubjectUserId())) leadProfiles.markConvertedIfExists(userId, run.getInstituteId());
        // Their subject choice is theirs whether or not this made a new enrolment.
        if (electiveSubjectIds != null && !electiveSubjectIds.isEmpty()) {
            electives.choose(batchId, userId, electiveSubjectIds, actorUserId);
        }
        if (!joined) return;
        if (planId != null) feePlans.bill(run.getInstituteId(), userId, batchId, planId, centreId, feeOptionIds);
        UserDTO user = authService.getUsersFromAuthServiceByUserIds(List.of(userId)).stream().findFirst().orElse(null);
        Institute centre = StringUtils.hasText(centreId) ? institutes.findById(centreId).orElse(null) : null;
        if (user != null) registrations.triggerEnrollmentWorkflow(run.getInstituteId(), user, batchId, centre);
    }

    private void requireOwnBatch(String instituteId, String batchId) {
        Integer found = jdbc.queryForObject("""
                SELECT COUNT(*) FROM package_session ps JOIN package_institute pi ON pi.package_id = ps.package_id
                WHERE ps.id = :id AND pi.institute_id = :instituteId AND ps.status = 'ACTIVE'
                """, new MapSqlParameterSource("id", batchId).addValue("instituteId", instituteId), Integer.class);
        if (found == null || found == 0) throw new InvalidRequestException("Choose one of the institute's open batches.");
    }

    /** Batches of the intake's session when it has one, else of any session. Parent batches only hold other batches. */
    private List<EnrolOptionsDTO.Programme> programmes(AdmissionApplication application) {
        List<ApplicationChoice> choices = decisions.choicesOf(application.getId()).stream()
                .filter(c -> c.getDecision() != Decision.NOT_SELECTED && c.getDecision() != Decision.DECLINED
                        && c.getDecision() != Decision.RELEASED).toList();
        String taken = choices.stream().filter(c -> c.getDecision() == Decision.ENROLLED || c.getDecision() == Decision.ACCEPTED)
                .map(ApplicationChoice::getProgrammeId).findFirst()
                .orElse(choices.size() == 1 ? choices.get(0).getProgrammeId() : null);
        Map<String, EnrolOptionsDTO.Programme> out = new LinkedHashMap<>();
        jdbc.query("""
                SELECT ip.id AS programme_id, p.package_name, l.level_name, ps.id AS batch_id, ps.name AS batch_name,
                       g.group_name, s.session_name
                FROM intake_programme ip
                JOIN intake i ON i.id = ip.intake_id
                LEFT JOIN package p ON p.id = ip.package_id
                LEFT JOIN level l ON l.id = ip.level_id
                LEFT JOIN package_session ps ON ps.package_id = ip.package_id AND ps.level_id = ip.level_id AND ps.status = 'ACTIVE'
                      AND (i.session_id IS NULL OR ps.session_id = i.session_id) AND ps.is_parent IS NOT TRUE
                LEFT JOIN session s ON s.id = ps.session_id
                LEFT JOIN groups g ON g.id = ps.group_id
                WHERE ip.intake_id = :intakeId AND (ip.status = 'ACTIVE' OR ip.id = :taken)
                ORDER BY (ip.id = :taken) DESC, ip.display_order, s.start_date DESC NULLS LAST, ps.name, ps.id
                """, new MapSqlParameterSource("intakeId", application.getIntakeId()).addValue("taken", taken == null ? "" : taken), rs -> {
            String id = rs.getString("programme_id");
            EnrolOptionsDTO.Programme programme = out.get(id);
            if (programme == null) {
                programme = new EnrolOptionsDTO.Programme(id, rs.getString("package_name"), rs.getString("level_name"),
                        id.equals(taken), new ArrayList<>());
                out.put(id, programme);
            }
            if (rs.getString("batch_id") != null) {
                programme.batches().add(new EnrolOptionsDTO.Batch(rs.getString("batch_id"),
                        name(rs.getString("session_name"), rs.getString("group_name"), rs.getString("batch_name")),
                        feePlans.offered(rs.getString("batch_id"))));
            }
        });
        return List.copyOf(out.values());
    }

    private String batchName(String batchId) {
        return jdbc.query("""
                SELECT p.package_name, l.level_name, s.session_name, ps.name FROM package_session ps
                LEFT JOIN package p ON p.id = ps.package_id LEFT JOIN level l ON l.id = ps.level_id
                LEFT JOIN session s ON s.id = ps.session_id WHERE ps.id = :id
                """, new MapSqlParameterSource("id", batchId), (rs, n) -> name(rs.getString("package_name"),
                rs.getString("level_name"), rs.getString("session_name"), rs.getString("name"))).stream().findFirst().orElse(null);
    }

    private static String name(String... parts) {
        return String.join(" · ", Arrays.stream(parts).filter(StringUtils::hasText).distinct().toList());
    }
}
