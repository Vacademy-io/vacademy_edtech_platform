package vacademy.io.admin_core_service.features.intake.service;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.audience.dto.SubmitLeadRequestDTO;
import vacademy.io.admin_core_service.features.audience.entity.AudienceResponse;
import vacademy.io.admin_core_service.features.intake.entity.Intake;
import vacademy.io.admin_core_service.features.intake.entity.IntakeProgramme;
import vacademy.io.admin_core_service.features.intake.entity.LeadListIntake;
import vacademy.io.admin_core_service.features.intake.repository.IntakeProgrammeRepository;
import vacademy.io.admin_core_service.features.intake.repository.IntakeRepository;
import vacademy.io.admin_core_service.features.intake.repository.LeadListIntakeRepository;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Saves what a lead asked about. Saved per lead, never worked out from the list on read: the list
 * moves on to next year's intake, and last year's leads must keep theirs.
 *
 * Written with SQL through the entity manager, which first flushes the lead saved in the same transaction.
 */
@Service
@RequiredArgsConstructor
public class LeadInterestWriter {

    private static final String UNDECIDED = "-";

    private final LeadListIntakeRepository listIntakes;
    private final AdmissionSetup admissionSetup;
    private final IntakeRepository intakes;
    private final IntakeProgrammeRepository programmes;

    @PersistenceContext
    private EntityManager entityManager;

    /** request is null for leads that came without a form choice (ads, WhatsApp, webhooks). */
    @Transactional
    public void onNewLead(AudienceResponse lead, SubmitLeadRequestDTO request) {
        decide(lead.getAudienceId(), request)
                .ifPresent(d -> insertFor(List.of(lead.getId()), d, staffId(request)));
    }

    /** Someone already in the list asked again: a new choice, or a new intake, replaces the old one. */
    @Transactional
    public void onRepeatLead(String leadId, String audienceId, SubmitLeadRequestDTO request) {
        decide(audienceId, request).ifPresent(d -> {
            if (d.chosen() || !d.intakeId().equals(intakeOf(leadId))) {
                replace(List.of(leadId), d, staffId(request));
            }
        });
    }

    /** The institute's own leads among responseIds; others are left alone. */
    @Transactional
    public void set(String instituteId, List<String> responseIds, Intake intake, List<String> programmeIds, String byUserId) {
        List<String> own = ownLeads(instituteId, responseIds);
        if (own.isEmpty()) return;
        if (intake == null) {
            delete(own);
        } else {
            replace(own, InterestDecision.byStaff(intake.getId(), offered(intake.getId()), programmeIds), byUserId);
        }
    }

    /** Gives the list's intake to leads already in it that have none. */
    @Transactional
    public void fillList(LeadListIntake list, String byUserId) {
        InterestDecision d = InterestDecision.forList(list, offered(list.getIntakeId()), null);
        insert("r.audience_id = :target AND r.audience_status = 'ACTIVE'", list.getAudienceId(), d, byUserId);
    }

    private Optional<InterestDecision> decide(String audienceId, SubmitLeadRequestDTO request) {
        String staffId = staffId(request);
        if (staffId != null && StringUtils.hasText(request.getIntakeId())) {
            Optional<Intake> intake = intakes.findById(request.getIntakeId())
                    .filter(i -> Intake.ACTIVE.equals(i.getStatus()) && sameInstitute(i, audienceId));
            if (intake.isPresent()) {
                return Optional.of(InterestDecision.byStaff(intake.get().getId(), offered(intake.get().getId()),
                        request.getProgrammeIds()));
            }
        }
        if (audienceId == null) return Optional.empty();
        Optional<LeadListIntake> list = listIntakes.findById(audienceId);
        if (list.isPresent()) {
            return list.map(l -> InterestDecision.forList(l, offered(l.getIntakeId()),
                    request == null ? null : request.getProgrammeIds()));
        }
        return fromDefaultQuestion(audienceId, request);
    }

    /**
     * The list has no intake of its own, so its form asked about the institute's open intake (see
     * IntakeService#defaultChoices). Only an actual answer is kept: a lead who chose nothing stays without
     * a session, which is what marks it as still to be asked.
     */
    private Optional<InterestDecision> fromDefaultQuestion(String audienceId, SubmitLeadRequestDTO request) {
        if (request == null || request.getProgrammeIds() == null || request.getProgrammeIds().isEmpty()) return Optional.empty();
        List<?> found = entityManager.createNativeQuery("SELECT institute_id FROM audience WHERE id = :id")
                .setParameter("id", audienceId).getResultList();
        if (found.isEmpty() || found.get(0) == null) return Optional.empty();
        String instituteId = String.valueOf(found.get(0));
        if (!admissionSetup.asksEveryLead(instituteId)) return Optional.empty();
        return admissionSetup.openIntake(instituteId)
                .map(intakeId -> InterestDecision.byStaff(intakeId, offered(intakeId), request.getProgrammeIds()))
                .filter(d -> !d.programmeIds().isEmpty());
    }

    /** Set from the token on the signed-in endpoints only, so it also tells staff from a public form. */
    private static String staffId(SubmitLeadRequestDTO request) {
        return request == null || !StringUtils.hasText(request.getCreatedByUserId()) ? null : request.getCreatedByUserId();
    }

    private boolean sameInstitute(Intake intake, String audienceId) {
        List<?> found = entityManager.createNativeQuery("SELECT institute_id FROM audience WHERE id = :id")
                .setParameter("id", audienceId).getResultList();
        return !found.isEmpty() && Objects.equals(found.get(0), intake.getInstituteId());
    }

    private Set<String> offered(String intakeId) {
        return programmes.findByIntakeIdAndStatusOrderByDisplayOrder(intakeId, IntakeProgramme.ACTIVE).stream()
                .map(IntakeProgramme::getId).collect(Collectors.toCollection(LinkedHashSet::new));
    }

    private String intakeOf(String leadId) {
        List<?> found = entityManager.createNativeQuery(
                "SELECT intake_id FROM lead_interest WHERE response_id = :id LIMIT 1").setParameter("id", leadId).getResultList();
        return found.isEmpty() ? null : String.valueOf(found.get(0));
    }

    @SuppressWarnings("unchecked")
    private List<String> ownLeads(String instituteId, List<String> responseIds) {
        if (responseIds == null || responseIds.isEmpty()) return List.of();
        return entityManager.createNativeQuery("SELECT r.id FROM audience_response r JOIN audience a ON a.id = r.audience_id "
                        + "WHERE a.institute_id = :instituteId AND r.id IN (:ids)")
                .setParameter("instituteId", instituteId).setParameter("ids", responseIds).getResultList();
    }

    private void replace(List<String> leadIds, InterestDecision d, String byUserId) {
        delete(leadIds);
        insertFor(leadIds, d, byUserId);
    }

    private void delete(Collection<String> leadIds) {
        entityManager.createNativeQuery("DELETE FROM lead_interest WHERE response_id IN (:ids)")
                .setParameter("ids", leadIds).executeUpdate();
    }

    private void insertFor(List<String> leadIds, InterestDecision d, String byUserId) {
        insert("r.id IN (:target)", leadIds, d, byUserId);
    }

    /** One row per programme in order of preference, or a single row with no programme when undecided. */
    private void insert(String which, Object target, InterestDecision d, String byUserId) {
        String ids = d.programmeIds().isEmpty() ? UNDECIDED : String.join(",", d.programmeIds());
        entityManager.createNativeQuery("""
                        INSERT INTO lead_interest (id, response_id, institute_id, intake_id, programme_id, preference, created_by_user_id)
                        SELECT CAST(gen_random_uuid() AS varchar), r.id, i.institute_id, i.id, p.programme_id, p.place, CAST(:byUserId AS varchar)
                        FROM audience_response r
                        JOIN intake i ON i.id = :intakeId
                        CROSS JOIN unnest(string_to_array(:programmeIds, ',', '-')) WITH ORDINALITY AS p(programme_id, place)
                        WHERE
                        """ + which + " AND NOT EXISTS (SELECT 1 FROM lead_interest x WHERE x.response_id = r.id)")
                .setParameter("byUserId", byUserId).setParameter("intakeId", d.intakeId())
                .setParameter("programmeIds", ids).setParameter("target", target)
                .executeUpdate();
    }
}
