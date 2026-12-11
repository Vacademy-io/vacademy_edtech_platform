package vacademy.io.admin_core_service.features.applications.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import vacademy.io.admin_core_service.features.applications.dto.ChangedDTO;
import vacademy.io.admin_core_service.features.applications.dto.DecideRequest;
import vacademy.io.admin_core_service.features.applications.entity.AdmissionApplication;
import vacademy.io.admin_core_service.features.applications.entity.ApplicationChoice;
import vacademy.io.admin_core_service.features.applications.entity.Decision;
import vacademy.io.admin_core_service.features.applications.repository.AdmissionApplicationRepository;
import vacademy.io.admin_core_service.features.applications.repository.ApplicationChoiceRepository;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingInstance;
import vacademy.io.admin_core_service.features.onboarding.repository.OnboardingInstanceRepository;
import vacademy.io.common.exceptions.InvalidRequestException;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class ApplicationDecisionsTest {

    private final AdmissionApplicationRepository applications = mock(AdmissionApplicationRepository.class);
    private final ApplicationChoiceRepository choices = mock(ApplicationChoiceRepository.class);
    private final OnboardingInstanceRepository runs = mock(OnboardingInstanceRepository.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final ApplicationDecisions decisions = new ApplicationDecisions(applications, choices, runs, events);

    private final AdmissionApplication application = new AdmissionApplication();
    private final ApplicationChoice science = choice("c-sci", "sci", 1);
    private final ApplicationChoice arts = choice("c-arts", "arts", 2);
    private final ApplicationChoice commerce = choice("c-com", "com", 3);

    @BeforeEach
    void setUp() {
        application.setId("app");
        application.setOnboardingInstanceId("run");
        when(applications.lockAll(any())).thenReturn(List.of(application));
        when(choices.findByApplicationIdOrderByPreference("app")).thenReturn(List.of(science, arts, commerce));
        when(choices.findByProgrammeIdAndApplicationIdIn("sci", java.util.Set.of("app"))).thenReturn(List.of(science));
        when(choices.findByProgrammeIdAndApplicationIdIn("sci", List.of(""))).thenReturn(List.of());
        run("IN_PROGRESS");
    }

    @Test
    void aFamilyTakesOnlyAnOpenOfferAndGivesUpTheRest() {
        assertThatThrownBy(() -> decisions.accept(application, "c-sci", true)).hasMessageContaining("no open offer");
        offer(science, LocalDate.now().minusDays(1));
        assertThatThrownBy(() -> decisions.accept(application, "c-sci", true)).hasMessageContaining("expired");

        offer(science, LocalDate.now());
        arts.setDecision(Decision.NOT_SELECTED);
        decisions.accept(application, "c-sci", true);
        assertThat(List.of(science.getDecision(), arts.getDecision(), commerce.getDecision()))
                .containsExactly(Decision.ACCEPTED, Decision.NOT_SELECTED, Decision.RELEASED);
    }

    @Test
    void staffMayAcceptACourseThatWasNeverOffered() {
        decisions.accept(application, "c-arts", false);
        assertThat(arts.getDecision()).isEqualTo(Decision.ACCEPTED);
        assertThatThrownBy(() -> decisions.accept(application, "other", false)).isInstanceOf(InvalidRequestException.class);
    }

    @Test
    void decidingSkipsPeopleWhoAnsweredOrWereClosed() {
        assertThat(decide(Decision.OFFERED)).isEqualTo(new ChangedDTO(1, 0));
        verify(events).publishEvent(new OffersMade("i1", List.of("c-sci")));

        science.setDecision(Decision.ACCEPTED);
        assertThat(decide(Decision.NOT_SELECTED)).isEqualTo(new ChangedDTO(0, 1));
        assertThat(science.getDecision()).isEqualTo(Decision.ACCEPTED);

        science.setDecision(Decision.PENDING);
        run("CANCELLED");
        assertThat(decide(Decision.OFFERED)).isEqualTo(new ChangedDTO(0, 1));
    }

    @Test
    void joiningAnotherCourseThanTheAcceptedOneMovesThemThere() {
        science.setDecision(Decision.ACCEPTED);
        decisions.enrolled(application, "com", "batch");
        assertThat(commerce.getDecision()).isEqualTo(Decision.ENROLLED);
        assertThat(commerce.getPackageSessionId()).isEqualTo("batch");
        assertThat(science.getDecision()).isEqualTo(Decision.RELEASED);
    }

    @Test
    void anOfferedCourseCannotBeTakenOffButTheOrderCanChange() {
        offer(science, null);
        assertThatThrownBy(() -> decisions.change(application, List.of("arts"))).hasMessageContaining("cannot be taken off");
        decisions.change(application, List.of("arts", "sci"));
        verify(choices).delete(commerce);
        assertThat(arts.getPreference()).isEqualTo(1);
        assertThat(science.getPreference()).isEqualTo(2);
    }

    private ChangedDTO decide(Decision decision) {
        return decisions.decide("i1", new DecideRequest("sci", List.of("app"), decision.name(), null, true), decision, null, "admin");
    }

    private void run(String status) {
        when(runs.findAllById(List.of("run"))).thenReturn(List.of(OnboardingInstance.builder().id("run").status(status).build()));
    }

    private static void offer(ApplicationChoice choice, LocalDate until) {
        choice.setDecision(Decision.OFFERED);
        choice.setOfferExpiresOn(until);
    }

    private static ApplicationChoice choice(String id, String programmeId, int preference) {
        ApplicationChoice c = new ApplicationChoice("app", programmeId, preference);
        c.setId(id);
        return c;
    }
}
