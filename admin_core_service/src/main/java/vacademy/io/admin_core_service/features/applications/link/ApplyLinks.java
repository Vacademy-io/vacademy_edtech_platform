package vacademy.io.admin_core_service.features.applications.link;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.applications.entity.AdmissionApplication;
import vacademy.io.admin_core_service.features.applications.service.ApplicationReader;
import vacademy.io.admin_core_service.features.applications.service.ApplicationService;
import vacademy.io.admin_core_service.features.intake.entity.Intake;
import vacademy.io.admin_core_service.features.intake.service.IntakeService;
import vacademy.io.admin_core_service.features.intake.service.LeadInterestWriter;
import vacademy.io.common.exceptions.InvalidRequestException;
import vacademy.io.common.exceptions.ResourceNotFoundException;

import java.security.SecureRandom;
import java.time.LocalDate;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Optional;

/** Makes the links enquiries apply with, and turns one into an application. */
@Service
@RequiredArgsConstructor
public class ApplyLinks {

    private static final SecureRandom RANDOM = new SecureRandom();

    private final ApplyLinkRepository links;
    private final IntakeService intakes;
    private final ApplicationService applications;
    private final LeadInterestWriter interests;
    private final NamedParameterJdbcTemplate jdbc;

    /** The enquiry a link belongs to. The person is the account every enquiry gets. */
    record Lead(String userId, String name, boolean active) {
    }

    record Applied(String userId, long number) {
    }

    /** The code of this enquiry's link, made on first use. The caller has checked both belong to the institute. */
    @Transactional
    public String codeFor(String instituteId, String responseId, String intakeId) {
        return links.findCode(responseId, intakeId).orElseGet(() -> {
            byte[] raw = new byte[16];
            RANDOM.nextBytes(raw);
            links.insertIfMissing(instituteId, intakeId, responseId, Base64.getUrlEncoder().withoutPadding().encodeToString(raw));
            return links.findCode(responseId, intakeId).orElseThrow();
        });
    }

    @Transactional
    public ApplyLink opened(String code) {
        ApplyLink link = links.findByCode(code).orElseThrow(ApplyLinks::unknown);
        if (link.getFirstOpenedAt() == null) links.markOpened(link.getId());
        return link;
    }

    Optional<Lead> lead(String responseId) {
        return jdbc.query("SELECT user_id, parent_name, audience_status FROM audience_response WHERE id = :id",
                new MapSqlParameterSource("id", responseId), (rs, n) -> new Lead(rs.getString("user_id"),
                        rs.getString("parent_name"), "ACTIVE".equals(rs.getString("audience_status")))).stream().findFirst();
    }

    /** The latest enquiry somebody made to the institute. Learners who never enquired have none. */
    Optional<String> latestLead(String instituteId, String userId) {
        return jdbc.queryForList("""
                SELECT r.id FROM audience_response r JOIN audience a ON a.id = r.audience_id
                WHERE r.user_id = :userId AND a.institute_id = :instituteId AND r.audience_status = 'ACTIVE'
                ORDER BY r.created_at DESC LIMIT 1
                """, new MapSqlParameterSource("userId", userId).addValue("instituteId", instituteId), String.class).stream().findFirst();
    }

    boolean hasApplied(String intakeId, String userId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM admission_application a JOIN onboarding_instance run ON run.id = a.onboarding_instance_id
                               WHERE a.intake_id = :intakeId AND :userId IN (run.subject_user_id, run.resolved_subject_user_id))
                """, new MapSqlParameterSource("intakeId", intakeId).addValue("userId", userId), Boolean.class));
    }

    static boolean takesApplications(Intake intake, LocalDate today) {
        return Intake.ACTIVE.equals(intake.getStatus()) && StringUtils.hasText(intake.getApplicationFlowId())
                && (intake.getOpensOn() == null || !intake.getOpensOn().isAfter(today))
                && (intake.getClosesOn() == null || !intake.getClosesOn().isBefore(today));
    }

    /** The courses picked on the page also become what the enquiry asked about, so the two never disagree. */
    @Transactional
    public Applied apply(String code, List<String> programmeIds) {
        ApplyLink link = links.lockByCode(code).orElseThrow(ApplyLinks::unknown);
        Intake intake = intakes.get(link.getIntakeId());
        Lead lead = lead(link.getResponseId()).filter(Lead::active).filter(l -> StringUtils.hasText(l.userId()))
                .orElseThrow(ApplyLinks::unknown);
        if (!takesApplications(intake, ApplicationReader.today())) {
            throw new InvalidRequestException("Applications are closed");
        }
        if (hasApplied(intake.getId(), lead.userId())) {
            throw new InvalidRequestException("You have already applied");
        }
        // Before the run starts: what is sent to a new applicant depends on how they applied.
        link.setAppliedAt(new Date());
        links.saveAndFlush(link);
        AdmissionApplication started = applications.start(intake, lead.userId(), programmeIds, lead.userId());
        interests.set(intake.getInstituteId(), List.of(link.getResponseId()), intake, programmeIds, null);
        return new Applied(lead.userId(), started.getNumber());
    }

    private static ResourceNotFoundException unknown() {
        return new ResourceNotFoundException("This link is not valid");
    }
}
