package vacademy.io.admin_core_service.features.applications.service;

import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import vacademy.io.admin_core_service.features.applications.entity.AdmissionApplication;
import vacademy.io.admin_core_service.features.applications.entity.ApplicationChoice;
import vacademy.io.admin_core_service.features.applications.repository.AdmissionApplicationRepository;
import vacademy.io.admin_core_service.features.applications.repository.ApplicationChoiceRepository;
import vacademy.io.admin_core_service.features.intake.dto.LeadInterestDTO;
import vacademy.io.admin_core_service.features.intake.entity.Intake;
import vacademy.io.admin_core_service.features.intake.entity.IntakeProgramme;
import vacademy.io.admin_core_service.features.intake.repository.IntakeProgrammeRepository;
import vacademy.io.admin_core_service.features.intake.repository.IntakeRepository;
import vacademy.io.admin_core_service.features.intake.service.LeadInterestReader;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingInstance;
import vacademy.io.admin_core_service.features.onboarding.service.OnboardingRunStarted;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * However somebody gets onto an intake's application flow (an enquiry, staff, a workflow), they have an application,
 * with the courses they asked about as their choices.
 */
@Component
@RequiredArgsConstructor
public class ApplicationOpener {

    private final IntakeRepository intakes;
    private final IntakeProgrammeRepository programmes;
    private final AdmissionApplicationRepository applications;
    private final ApplicationChoiceRepository choices;
    private final LeadInterestReader interests;
    private final ApplicationEventPublisher eventPublisher;

    @EventListener
    public void on(OnboardingRunStarted event) {
        OnboardingInstance run = event.run();
        Map<String, Intake> open = intakes.findByApplicationFlowIdAndStatus(run.getFlowId(), Intake.ACTIVE).stream()
                .collect(Collectors.toMap(Intake::getId, Function.identity()));
        if (open.isEmpty()) return;
        Optional<LeadInterestDTO> asked = interests.ofPerson(run.getInstituteId(), run.getSubjectUserId()).stream()
                .filter(i -> open.containsKey(i.intakeId())).findFirst();
        // Two intakes can share a flow. With nothing to tell them apart, staff say which one.
        Intake intake = asked.map(i -> open.get(i.intakeId())).orElse(open.size() == 1 ? open.values().iterator().next() : null);
        if (intake == null) return;

        List<String> wanted = asked.map(i -> i.programmes().stream().map(LeadInterestDTO.Programme::id).toList()).orElse(List.of());
        Set<String> offered = programmes.findByIntakeIdAndStatusOrderByDisplayOrder(intake.getId(), IntakeProgramme.ACTIVE)
                .stream().map(IntakeProgramme::getId).collect(Collectors.toSet());
        open(intake, run, wanted.stream().filter(offered::contains).limit(intake.getApplicationMaxChoices()).toList());
    }

    /** Inside the caller's transaction. */
    AdmissionApplication open(Intake intake, OnboardingInstance run, List<String> programmeIds) {
        applications.lockNumbers(intake.getInstituteId());
        AdmissionApplication application = new AdmissionApplication();
        application.setInstituteId(intake.getInstituteId());
        application.setIntakeId(intake.getId());
        application.setOnboardingInstanceId(run.getId());
        application.setNumber(applications.lastNumber(intake.getInstituteId()) + 1);
        String id = applications.save(application).getId();
        int preference = 1;
        for (String programmeId : new LinkedHashSet<>(programmeIds)) {
            choices.save(new ApplicationChoice(id, programmeId, preference++));
        }
        eventPublisher.publishEvent(new ApplicationOpened(intake.getInstituteId(), intake.getId(), run.getEffectiveSubjectUserId()));
        return application;
    }
}
