package vacademy.io.admin_core_service.features.applications.service;

import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vacademy.io.admin_core_service.features.applications.dto.ChangedDTO;
import vacademy.io.admin_core_service.features.applications.dto.DecideRequest;
import vacademy.io.admin_core_service.features.applications.entity.AdmissionApplication;
import vacademy.io.admin_core_service.features.applications.entity.ApplicationChoice;
import vacademy.io.admin_core_service.features.applications.entity.Decision;
import vacademy.io.admin_core_service.features.applications.repository.AdmissionApplicationRepository;
import vacademy.io.admin_core_service.features.applications.repository.ApplicationChoiceRepository;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingInstance;
import vacademy.io.admin_core_service.features.onboarding.enums.OnboardingInstanceStatus;
import vacademy.io.admin_core_service.features.onboarding.repository.OnboardingInstanceRepository;
import vacademy.io.common.exceptions.InvalidRequestException;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Date;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/** What is decided on each choice: by staff from the merit list, by the family on an offer, by the enrolment. */
@Service
@RequiredArgsConstructor
public class ApplicationDecisions {

    private final AdmissionApplicationRepository applications;
    private final ApplicationChoiceRepository choices;
    private final OnboardingInstanceRepository runs;
    private final ApplicationEventPublisher eventPublisher;

    public Optional<AdmissionApplication> ofRun(String onboardingInstanceId) {
        return applications.findByOnboardingInstanceId(onboardingInstanceId);
    }

    public List<ApplicationChoice> choicesOf(String applicationId) {
        return choices.findByApplicationIdOrderByPreference(applicationId);
    }

    /** offerUntil is used for offers. Somebody who answered, enrolled or was closed in the meantime is skipped. */
    @Transactional
    public ChangedDTO decide(String instituteId, DecideRequest request, Decision decision, LocalDate offerUntil, String userId) {
        if (decision == Decision.OFFERED && offerUntil != null && offerUntil.isBefore(ApplicationReader.today())) {
            throw new InvalidRequestException("The last day to accept is in the past.");
        }
        Set<String> open = open(applications.lockAll(request.applicationIds()));
        List<String> offered = new ArrayList<>();
        int changed = 0;
        for (ApplicationChoice choice : choices.findByProgrammeIdAndApplicationIdIn(request.programmeId(), open.isEmpty() ? List.of("") : open)) {
            if (choice.getDecision().isFinal()) continue;
            choice.setDecision(decision);
            choice.setOfferExpiresOn(decision == Decision.OFFERED ? offerUntil : null);
            choice.setDecidedByUserId(userId);
            choice.setDecidedAt(new Date());
            choice.setRespondedAt(null);
            choices.save(choice);
            changed++;
            if (decision == Decision.OFFERED) offered.add(choice.getId());
        }
        if (request.tellFamily() && !offered.isEmpty()) eventPublisher.publishEvent(new OffersMade(instituteId, offered));
        return new ChangedDTO(changed, request.applicationIds().size() - changed);
    }

    private Set<String> open(List<AdmissionApplication> locked) {
        Set<String> running = runs.findAllById(locked.stream().map(AdmissionApplication::getOnboardingInstanceId).toList()).stream()
                .filter(r -> OnboardingInstanceStatus.IN_PROGRESS.name().equals(r.getStatus()))
                .map(OnboardingInstance::getId).collect(Collectors.toSet());
        return locked.stream().filter(a -> running.contains(a.getOnboardingInstanceId()))
                .map(AdmissionApplication::getId).collect(Collectors.toSet());
    }

    /** Takes one choice and gives up the others. Staff may take any on the family's behalf; a family only what is offered. */
    @Transactional
    public void accept(AdmissionApplication application, String choiceId, boolean byFamily) {
        applications.lockAll(List.of(application.getId()));
        List<ApplicationChoice> all = choicesOf(application.getId());
        ApplicationChoice taken = find(all, choiceId);
        if (byFamily) requireOpenOffer(taken);
        all.forEach(c -> {
            if (c != taken && !c.getDecision().isFinal() && c.getDecision() != Decision.NOT_SELECTED && c.getDecision() != Decision.DECLINED) {
                c.setDecision(Decision.RELEASED);
            }
        });
        taken.setDecision(Decision.ACCEPTED);
        taken.setRespondedAt(new Date());
        choices.saveAll(all);
    }

    @Transactional
    public void decline(AdmissionApplication application, String choiceId) {
        applications.lockAll(List.of(application.getId()));
        ApplicationChoice choice = find(choicesOf(application.getId()), choiceId);
        requireOpenOffer(choice);
        choice.setDecision(Decision.DECLINED);
        choice.setRespondedAt(new Date());
        choices.save(choice);
    }

    /** They joined this programme, even if it is not the one they had taken. */
    @Transactional
    public void enrolled(AdmissionApplication application, String programmeId, String packageSessionId) {
        applications.lockAll(List.of(application.getId()));
        List<ApplicationChoice> all = new ArrayList<>(choicesOf(application.getId()));
        ApplicationChoice joined = all.stream().filter(c -> c.getProgrammeId().equals(programmeId)).findFirst().orElse(null);
        if (joined == null) {
            joined = new ApplicationChoice(application.getId(), programmeId, all.size() + 1);
            all.add(joined);
        }
        for (ApplicationChoice c : all) {
            if (c != joined && c.getDecision() != Decision.NOT_SELECTED && c.getDecision() != Decision.DECLINED) {
                c.setDecision(Decision.RELEASED);
            }
        }
        joined.setDecision(Decision.ENROLLED);
        joined.setPackageSessionId(packageSessionId);
        choices.saveAll(all);
    }

    /** The new list in order of preference. A choice that was offered or taken cannot be dropped. */
    @Transactional
    public void change(AdmissionApplication application, Collection<String> programmeIds) {
        applications.lockAll(List.of(application.getId()));
        List<ApplicationChoice> before = choicesOf(application.getId());
        for (ApplicationChoice c : before) {
            if (programmeIds.contains(c.getProgrammeId())) continue;
            if (c.getDecision() == Decision.OFFERED || c.getDecision() == Decision.ACCEPTED || c.getDecision() == Decision.ENROLLED) {
                throw new InvalidRequestException("A course that was offered or accepted cannot be taken off. Withdraw the offer first.");
            }
            choices.delete(c);
        }
        int preference = 1;
        for (String programmeId : programmeIds) {
            ApplicationChoice choice = before.stream().filter(c -> c.getProgrammeId().equals(programmeId)).findFirst()
                    .orElseGet(() -> new ApplicationChoice(application.getId(), programmeId, 0));
            choice.setPreference(preference++);
            choices.save(choice);
        }
    }

    private static ApplicationChoice find(List<ApplicationChoice> all, String choiceId) {
        return all.stream().filter(c -> c.getId().equals(choiceId)).findFirst()
                .orElseThrow(() -> new InvalidRequestException("That course is not on this application."));
    }

    private static void requireOpenOffer(ApplicationChoice choice) {
        if (choice.isOpenOffer(ApplicationReader.today())) return;
        throw new InvalidRequestException(choice.getDecision() == Decision.OFFERED
                ? "This offer has expired. Ask the institute if it can be extended." : "There is no open offer for this course.");
    }
}
