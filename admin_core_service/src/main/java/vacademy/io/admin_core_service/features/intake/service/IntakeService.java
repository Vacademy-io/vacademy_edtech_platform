package vacademy.io.admin_core_service.features.intake.service;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.intake.dto.IntakeChoicesDTO;
import vacademy.io.admin_core_service.features.intake.dto.IntakeDTO;
import vacademy.io.admin_core_service.features.intake.dto.LeadListIntakeDTO;
import vacademy.io.admin_core_service.features.intake.dto.LeadListOverviewDTO;
import vacademy.io.admin_core_service.features.intake.dto.SaveIntakeRequest;
import vacademy.io.admin_core_service.features.intake.entity.Intake;
import vacademy.io.admin_core_service.features.intake.entity.IntakeProgramme;
import vacademy.io.admin_core_service.features.intake.entity.LeadListIntake;
import vacademy.io.admin_core_service.features.intake.repository.IntakeProgrammeRepository;
import vacademy.io.admin_core_service.features.intake.repository.IntakeRepository;
import vacademy.io.admin_core_service.features.intake.repository.LeadListIntakeRepository;
import vacademy.io.admin_core_service.features.onboarding.repository.OnboardingFlowRepository;
import vacademy.io.common.exceptions.InvalidRequestException;
import vacademy.io.common.exceptions.ResourceNotFoundException;

import java.util.Collection;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class IntakeService {

    private static final int MAX_CHOICES = 5;
    private static final int MAX_APPLIED = 10;

    private final IntakeRepository intakes;
    private final IntakeProgrammeRepository programmes;
    private final LeadListIntakeRepository listIntakes;
    private final AdmissionSetup admissionSetup;
    private final LeadInterestWriter interestWriter;
    private final LeadInterestReader interestReader;
    private final OnboardingFlowRepository flows;
    private final NamedParameterJdbcTemplate jdbc;

    /** centreIds: a centre's admin sees the institute-wide intakes and their own centre's; empty = no limit. */
    public List<IntakeDTO> list(String instituteId, Collection<String> centreIds, boolean withCounts) {
        List<Intake> found = intakes.findByInstituteId(instituteId).stream()
                .filter(i -> centreIds.isEmpty() || i.getSubOrgId() == null || centreIds.contains(i.getSubOrgId()))
                .sorted(Comparator.comparing(Intake::getCreatedAt).reversed())
                .toList();
        if (found.isEmpty()) return List.of();

        Map<String, List<IntakeProgramme>> byIntake = programmes.findByIntakeIdInOrderByDisplayOrder(
                        found.stream().map(Intake::getId).toList()).stream()
                .filter(p -> IntakeProgramme.ACTIVE.equals(p.getStatus()))
                .collect(Collectors.groupingBy(IntakeProgramme::getIntakeId));
        List<IntakeProgramme> all = byIntake.values().stream().flatMap(List::stream).toList();
        Map<String, String> courses = names("package", "package_name", ids(all, IntakeProgramme::getPackageId));
        Map<String, String> levels = names("level", "level_name", ids(all, IntakeProgramme::getLevelId));
        Map<String, String> sessions = names("session", "session_name",
                found.stream().map(Intake::getSessionId).filter(StringUtils::hasText).collect(Collectors.toSet()));

        Map<String, List<IntakeDTO.LeadList>> lists = leadLists(found.stream().map(Intake::getId).toList());
        Map<String, Long> people = new HashMap<>();
        if (withCounts) {
            interestReader.counts(instituteId).forEach(c ->
                    people.put(c.total() ? c.intakeId() : countKey(c.intakeId(), c.programmeId()), c.people()));
        }
        return found.stream().map(i -> new IntakeDTO(i.getId(), i.getName(), i.getSessionId(), sessions.get(i.getSessionId()),
                i.getSubOrgId(), i.getOpensOn(), i.getClosesOn(), i.getStatus(),
                withCounts ? people.getOrDefault(i.getId(), 0L) : null,
                withCounts ? people.getOrDefault(countKey(i.getId(), null), 0L) : null,
                byIntake.getOrDefault(i.getId(), List.of()).stream().map(p -> new IntakeDTO.Programme(p.getId(),
                        p.getPackageId(), courses.get(p.getPackageId()), p.getLevelId(), levels.get(p.getLevelId()), p.getSeats(),
                        withCounts ? people.getOrDefault(countKey(i.getId(), p.getId()), 0L) : null)).toList(),
                lists.getOrDefault(i.getId(), List.of()), new SaveIntakeRequest.Applications(
                        i.getApplicationFlowId(), i.getApplicationMaxChoices(), i.isApplicantsFillOnline()))).toList();
    }

    private Map<String, List<IntakeDTO.LeadList>> leadLists(List<String> intakeIds) {
        Map<String, List<IntakeDTO.LeadList>> out = new HashMap<>();
        jdbc.query("""
                SELECT l.intake_id, a.id, a.campaign_name FROM lead_list_intake l
                JOIN audience a ON a.id = l.audience_id
                WHERE l.intake_id IN (:ids) AND a.status <> 'DELETED' ORDER BY a.campaign_name
                """, new MapSqlParameterSource("ids", intakeIds), rs -> {
            out.computeIfAbsent(rs.getString("intake_id"), k -> new java.util.ArrayList<>())
                    .add(new IntakeDTO.LeadList(rs.getString("id"), rs.getString("campaign_name")));
        });
        return out;
    }

    private static String countKey(String intakeId, String programmeId) {
        return intakeId + "/" + programmeId;
    }

    public List<Intake> ofInstitute(String instituteId) {
        return intakes.findByInstituteId(instituteId);
    }

    public Intake get(String intakeId) {
        return intakes.findById(intakeId).orElseThrow(() -> new ResourceNotFoundException("Intake not found"));
    }

    @Transactional
    public String create(String instituteId, SaveIntakeRequest request, String userId) {
        Intake intake = new Intake();
        intake.setInstituteId(instituteId);
        intake.setCreatedByUserId(userId);
        return save(intake, request);
    }

    @Transactional
    public void update(Intake intake, SaveIntakeRequest request) {
        save(intake, request);
    }

    private String save(Intake intake, SaveIntakeRequest r) {
        check(r);
        intake.setName(r.name().trim());
        intake.setSessionId(blankToNull(r.sessionId()));
        intake.setSubOrgId(blankToNull(r.subOrgId()));
        intake.setOpensOn(r.opensOn());
        intake.setClosesOn(r.closesOn());
        if (r.status() != null) intake.setStatus(Intake.ARCHIVED.equals(r.status()) ? Intake.ARCHIVED : Intake.ACTIVE);
        saveApplications(intake, r.applications());
        intake.setUpdatedAt(new Date());
        String id = intakes.save(intake).getId();
        saveProgrammes(intake.getInstituteId(), id, r.programmes());
        return id;
    }

    private void saveApplications(Intake intake, SaveIntakeRequest.Applications wanted) {
        if (wanted == null) return;
        String flowId = blankToNull(wanted.flowId());
        if (flowId != null && !flowId.equals(intake.getApplicationFlowId()) && flows.findById(flowId)
                .filter(f -> f.getInstituteId().equals(intake.getInstituteId()) && "ACTIVE".equals(f.getStatus())).isEmpty()) {
            throw new InvalidRequestException("Choose one of the institute's active onboarding flows");
        }
        // The applications would be left with nobody who may see them.
        if (flowId == null && intake.getApplicationFlowId() != null && intakes.hasApplications(intake.getId())) {
            throw new InvalidRequestException("People have already applied to this intake. Archive it to stop taking applications.");
        }
        intake.setApplicationFlowId(flowId);
        intake.setApplicationMaxChoices(wanted.maxChoices() == null ? 3 : Math.min(Math.max(wanted.maxChoices(), 1), MAX_APPLIED));
        intake.setApplicantsFillOnline(wanted.fillOnline());
    }

    static void check(SaveIntakeRequest r) {
        if (!StringUtils.hasText(r.name())) throw new InvalidRequestException("Give the intake a name");
        if (r.opensOn() != null && r.closesOn() != null && r.closesOn().isBefore(r.opensOn())) {
            throw new InvalidRequestException("The closing date is before the opening date");
        }
        Set<String> seen = new HashSet<>();
        for (SaveIntakeRequest.Programme p : r.programmes() == null ? List.<SaveIntakeRequest.Programme>of() : r.programmes()) {
            if (!StringUtils.hasText(p.packageId()) || !StringUtils.hasText(p.levelId())) {
                throw new InvalidRequestException("Choose a course and level for every programme");
            }
            if (p.seats() != null && p.seats() < 0) throw new InvalidRequestException("Seats cannot be below 0");
            if (!seen.add(p.packageId() + "/" + p.levelId())) throw new InvalidRequestException("A programme is listed twice");
        }
    }

    private void saveProgrammes(String instituteId, String intakeId, List<SaveIntakeRequest.Programme> wanted) {
        if (wanted == null) return;
        requireOwnCourses(instituteId, wanted.stream().map(SaveIntakeRequest.Programme::packageId).collect(Collectors.toSet()));
        Map<String, IntakeProgramme> left = new HashMap<>();
        programmes.findByIntakeIdInOrderByDisplayOrder(List.of(intakeId))
                .forEach(p -> left.put(p.getPackageId() + "/" + p.getLevelId(), p));
        int order = 0;
        for (SaveIntakeRequest.Programme w : wanted) {
            IntakeProgramme p = left.remove(w.packageId() + "/" + w.levelId());
            if (p == null) {
                p = new IntakeProgramme();
                p.setIntakeId(intakeId);
                p.setPackageId(w.packageId());
                p.setLevelId(w.levelId());
            }
            p.setSeats(w.seats());
            p.setDisplayOrder(order++);
            p.setStatus(IntakeProgramme.ACTIVE);
            programmes.save(p);
        }
        left.values().forEach(p -> {
            p.setStatus(IntakeProgramme.REMOVED);
            programmes.save(p);
        });
    }

    private void requireOwnCourses(String instituteId, Set<String> packageIds) {
        if (packageIds.isEmpty()) return;
        Set<String> own = new HashSet<>(jdbc.queryForList(
                "SELECT package_id FROM package_institute WHERE institute_id = :instituteId AND package_id IN (:ids)",
                new MapSqlParameterSource("instituteId", instituteId).addValue("ids", packageIds), String.class));
        if (!own.containsAll(packageIds)) throw new InvalidRequestException("A chosen course is not in this institute");
    }

    /** Every lead list that collects for an intake or holds leads who asked about one. */
    public List<LeadListOverviewDTO> listOverview(String instituteId, boolean withCounts) {
        Map<String, LeadListIntake> links = new HashMap<>();
        jdbc.query("""
                SELECT l.audience_id, l.intake_id, l.ask_visitor, l.programme_ids FROM lead_list_intake l
                JOIN audience a ON a.id = l.audience_id
                WHERE a.institute_id = :instituteId AND a.status <> 'DELETED'
                """, new MapSqlParameterSource("instituteId", instituteId), rs -> {
            LeadListIntake link = new LeadListIntake();
            link.setAudienceId(rs.getString("audience_id"));
            link.setIntakeId(rs.getString("intake_id"));
            link.setAskVisitor(rs.getBoolean("ask_visitor"));
            link.setProgrammeIds(rs.getString("programme_ids"));
            links.put(link.getAudienceId(), link);
        });
        Map<String, List<LeadListOverviewDTO.Asked>> asked = new HashMap<>();
        if (withCounts) {
            interestReader.countsByList(instituteId).forEach(c -> asked.computeIfAbsent(c.audienceId(), k -> new java.util.ArrayList<>())
                    .add(new LeadListOverviewDTO.Asked(c.intakeId(), c.programmeId(), c.people())));
        }
        Set<String> ids = new LinkedHashSet<>(links.keySet());
        ids.addAll(asked.keySet());
        return ids.stream().map(id -> {
            LeadListIntake link = links.get(id);
            return new LeadListOverviewDTO(id, link == null ? null : link.getIntakeId(), link != null && link.isAskVisitor(),
                    link == null ? List.of() : link.programmeIdList(), asked.getOrDefault(id, List.of()));
        }).toList();
    }

    public LeadListIntakeDTO ofList(String audienceId) {
        return listIntakes.findById(audienceId)
                .map(l -> new LeadListIntakeDTO(l.getIntakeId(), l.isAskVisitor(), l.getMaxChoices(), l.programmeIdList(), false))
                .orElse(new LeadListIntakeDTO(null, false, 1, List.of(), false));
    }

    @Transactional
    public void saveList(String audienceId, String instituteId, LeadListIntakeDTO request, String userId) {
        if (!StringUtils.hasText(request.intakeId())) {
            listIntakes.findById(audienceId).ifPresent(listIntakes::delete);
            return;
        }
        Intake intake = get(request.intakeId());
        if (!intake.getInstituteId().equals(instituteId)) throw new ResourceNotFoundException("Intake not found");
        Set<String> offered = active(intake.getId()).stream().map(IntakeProgramme::getId).collect(Collectors.toSet());
        LeadListIntake list = listIntakes.findById(audienceId).orElseGet(LeadListIntake::new);
        list.setAudienceId(audienceId);
        list.setIntakeId(intake.getId());
        list.setAskVisitor(request.askVisitor());
        list.setMaxChoices(Math.min(Math.max(request.maxChoices(), 1), MAX_CHOICES));
        list.setProgrammeIds(request.programmeIds() == null ? null : blankToNull(request.programmeIds().stream()
                .filter(offered::contains).distinct().collect(Collectors.joining(","))));
        list.setUpdatedAt(new Date());
        listIntakes.save(list);
        if (request.applyToExisting()) interestWriter.fillList(list, userId);
    }

    /** What the public form of a list asks. Nothing when the list does not ask or its intake was archived. */
    public IntakeChoicesDTO choices(String instituteId, String audienceId) {
        Optional<LeadListIntake> configured = listIntakes.findById(audienceId);
        if (configured.isEmpty()) return defaultChoices(instituteId);
        LeadListIntake list = configured.filter(LeadListIntake::isAskVisitor).orElse(null);
        if (list == null) return IntakeChoicesDTO.NONE;
        Intake intake = intakes.findById(list.getIntakeId()).orElse(null);
        if (intake == null || !instituteId.equals(intake.getInstituteId()) || !Intake.ACTIVE.equals(intake.getStatus())) {
            return IntakeChoicesDTO.NONE;
        }
        Set<String> own = new LinkedHashSet<>(list.programmeIdList());
        List<IntakeProgramme> offered = active(intake.getId()).stream()
                .filter(p -> own.isEmpty() || own.contains(p.getId())).toList();
        Map<String, String> courses = names("package", "package_name", ids(offered, IntakeProgramme::getPackageId));
        Map<String, String> levels = names("level", "level_name", ids(offered, IntakeProgramme::getLevelId));
        return new IntakeChoicesDTO(intake.getName(), list.getMaxChoices(), offered.stream().map(p -> new IntakeChoicesDTO.Option(
                p.getId(), courses.get(p.getPackageId()), levels.get(p.getLevelId()))).toList());
    }

    /**
     * A list that was never given an intake of its own: when the institute asks every lead, its form asks
     * about the intake that is open now. Answering stays optional.
     */
    private IntakeChoicesDTO defaultChoices(String instituteId) {
        if (!admissionSetup.asksEveryLead(instituteId)) return IntakeChoicesDTO.NONE;
        Intake intake = admissionSetup.openIntake(instituteId).flatMap(intakes::findById).orElse(null);
        if (intake == null) return IntakeChoicesDTO.NONE;
        return choicesOf(intake);
    }

    /** Every course of the intake, as many to pick as one application takes. */
    public IntakeChoicesDTO choicesOf(Intake intake) {
        List<IntakeProgramme> offered = active(intake.getId());
        if (offered.isEmpty()) return IntakeChoicesDTO.NONE;
        Map<String, String> courses = names("package", "package_name", ids(offered, IntakeProgramme::getPackageId));
        Map<String, String> levels = names("level", "level_name", ids(offered, IntakeProgramme::getLevelId));
        return new IntakeChoicesDTO(intake.getName(), Math.max(1, intake.getApplicationMaxChoices()),
                offered.stream().map(p -> new IntakeChoicesDTO.Option(p.getId(), courses.get(p.getPackageId()),
                        levels.get(p.getLevelId()))).toList());
    }

    private List<IntakeProgramme> active(String intakeId) {
        return programmes.findByIntakeIdAndStatusOrderByDisplayOrder(intakeId, IntakeProgramme.ACTIVE);
    }

    private static Set<String> ids(List<IntakeProgramme> rows, java.util.function.Function<IntakeProgramme, String> id) {
        return rows.stream().map(id).collect(Collectors.toSet());
    }

    /** table and column are constants from this class, never input. */
    private Map<String, String> names(String table, String column, Set<String> ids) {
        Map<String, String> out = new HashMap<>();
        if (ids.isEmpty()) return out;
        jdbc.query("SELECT id, " + column + " AS name FROM " + table + " WHERE id IN (:ids)",
                new MapSqlParameterSource("ids", ids), rs -> {
                    out.put(rs.getString("id"), rs.getString("name"));
                });
        return out;
    }

    private static String blankToNull(String value) {
        return StringUtils.hasText(value) ? value : null;
    }
}
