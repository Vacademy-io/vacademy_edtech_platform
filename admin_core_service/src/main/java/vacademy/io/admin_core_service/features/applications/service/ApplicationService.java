package vacademy.io.admin_core_service.features.applications.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.applications.dto.ChangedDTO;
import vacademy.io.admin_core_service.features.applications.dto.DecideRequest;
import vacademy.io.admin_core_service.features.applications.entity.AdmissionApplication;
import vacademy.io.admin_core_service.features.applications.entity.ApplicationChoice;
import vacademy.io.admin_core_service.features.applications.entity.Decision;
import vacademy.io.admin_core_service.features.applications.repository.AdmissionApplicationRepository;
import vacademy.io.admin_core_service.features.applications.step.SelectionStepConfig;
import vacademy.io.admin_core_service.features.intake.entity.Intake;
import vacademy.io.admin_core_service.features.intake.entity.IntakeProgramme;
import vacademy.io.admin_core_service.features.intake.repository.IntakeProgrammeRepository;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingInstance;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingStepInstance;
import vacademy.io.admin_core_service.features.onboarding.enums.OnboardingInstanceStatus;
import vacademy.io.admin_core_service.features.onboarding.enums.OnboardingStepInstanceStatus;
import vacademy.io.admin_core_service.features.onboarding.repository.OnboardingInstanceRepository;
import vacademy.io.admin_core_service.features.onboarding.service.OnboardingInstanceService;
import vacademy.io.admin_core_service.features.onboarding.service.OnboardingStepInstanceService;
import vacademy.io.common.exceptions.InvalidRequestException;

import java.time.LocalDate;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/** What staff do with applications: start one, change the courses, decide, close. */
@Service
@RequiredArgsConstructor
public class ApplicationService {

    private static final int MAX_AT_ONCE = 500;

    private final AdmissionApplicationRepository applications;
    private final ApplicationDecisions decisions;
    private final ApplicationOpener opener;
    private final ApplicationAccess access;
    private final IntakeProgrammeRepository programmes;
    private final OnboardingInstanceService runs;
    private final OnboardingInstanceRepository runRepository;
    private final OnboardingStepInstanceService steps;

    /** Somebody already going through this process without an application gets one on the run they are on. */
    @Transactional
    public AdmissionApplication start(Intake intake, String userId, List<String> programmeIds, String startedByUserId) {
        if (!Intake.ACTIVE.equals(intake.getStatus())) throw new InvalidRequestException("This intake is archived");
        if (!StringUtils.hasText(userId)) throw new InvalidRequestException("Choose who is applying");
        Set<String> wanted = requireProgrammes(intake, programmeIds);
        Optional<OnboardingInstance> current = runRepository.findRuns(intake.getApplicationFlowId(), userId).stream()
                .filter(r -> OnboardingInstanceStatus.IN_PROGRESS.name().equals(r.getStatus()))
                .filter(r -> applications.findByOnboardingInstanceId(r.getId()).isEmpty()).findFirst();
        OnboardingInstance run = current.orElseGet(() ->
                runs.startManually(intake.getApplicationFlowId(), userId, intake.getInstituteId(), startedByUserId));
        // Starting the run may have opened one already, from what the person asked about.
        AdmissionApplication opened = applications.findByOnboardingInstanceId(run.getId()).orElse(null);
        if (opened == null) return opener.open(intake, run, List.copyOf(wanted));
        opened.setIntakeId(intake.getId());
        decisions.change(applications.save(opened), wanted);
        return opened;
    }

    @Transactional
    public void changeChoices(Intake intake, AdmissionApplication application, List<String> programmeIds) {
        Set<String> wanted = requireProgrammes(intake, programmeIds);
        boolean taken = decisions.choicesOf(application.getId()).stream().map(ApplicationChoice::getDecision)
                .anyMatch(d -> d == Decision.ACCEPTED || d == Decision.ENROLLED);
        if (taken) throw new InvalidRequestException("They have already accepted a course. Choose another batch when enrolling them.");
        decisions.change(application, wanted);
    }

    private Set<String> requireProgrammes(Intake intake, List<String> programmeIds) {
        Set<String> wanted = new LinkedHashSet<>(programmeIds == null ? List.of() : programmeIds);
        if (wanted.isEmpty()) throw new InvalidRequestException("Choose at least one course");
        if (wanted.size() > intake.getApplicationMaxChoices()) {
            throw new InvalidRequestException("This intake takes at most " + intake.getApplicationMaxChoices() + " courses per application");
        }
        Set<String> offered = programmes.findByIntakeIdAndStatusOrderByDisplayOrder(intake.getId(), IntakeProgramme.ACTIVE)
                .stream().map(IntakeProgramme::getId).collect(Collectors.toSet());
        if (!offered.containsAll(wanted)) throw new InvalidRequestException("A chosen course is not in this intake");
        return wanted;
    }

    @Transactional
    public ChangedDTO decide(Intake intake, DecideRequest request, String userId) {
        requireSome(request.applicationIds());
        Decision decision = decision(request.decision());
        LocalDate until = null;
        if (decision == Decision.OFFERED) {
            Integer days = access.selectionStep(intake.getApplicationFlowId()).map(SelectionStepConfig::of)
                    .map(SelectionStepConfig::offerValidDays).orElse(null);
            until = request.offerExpiresOn() != null ? request.offerExpiresOn()
                    : days == null ? null : ApplicationReader.today().plusDays(days);
        }
        return decisions.decide(intake.getInstituteId(), request, decision, until, userId);
    }

    private static Decision decision(String raw) {
        return Decision.BY_STAFF.stream().filter(d -> d.name().equals(raw)).findFirst()
                .orElseThrow(() -> new InvalidRequestException("Choose what to decide"));
    }

    /** Ends the run of somebody who was not selected or gave up. */
    @Transactional
    public boolean close(AdmissionApplication application, String reason, String userId) {
        Optional<OnboardingStepInstance> open = steps.listStepInstances(application.getOnboardingInstanceId()).stream()
                .filter(s -> OnboardingStepInstanceStatus.IN_PROGRESS.name().equals(s.getStatus())).findFirst();
        open.ifPresent(s -> steps.stop(s.getId(), reason, userId));
        return open.isPresent();
    }

    public static void requireSome(List<String> applicationIds) {
        if (applicationIds == null || applicationIds.isEmpty() || applicationIds.size() > MAX_AT_ONCE) {
            throw new InvalidRequestException("Choose between 1 and " + MAX_AT_ONCE + " applications");
        }
    }
}
