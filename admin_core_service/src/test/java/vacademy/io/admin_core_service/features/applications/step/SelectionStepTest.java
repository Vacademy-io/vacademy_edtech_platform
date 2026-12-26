package vacademy.io.admin_core_service.features.applications.step;

import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.applications.dto.ChoiceDTO;
import vacademy.io.admin_core_service.features.applications.entity.AdmissionApplication;
import vacademy.io.admin_core_service.features.applications.entity.ApplicationChoice;
import vacademy.io.admin_core_service.features.applications.entity.Decision;
import vacademy.io.admin_core_service.features.applications.service.ApplicationDecisions;
import vacademy.io.admin_core_service.features.applications.service.ApplicationReader;
import vacademy.io.admin_core_service.features.intake.repository.IntakeRepository;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingStep;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingStepInstance;
import vacademy.io.admin_core_service.features.onboarding.enums.OnboardingStepInstanceStatus;
import vacademy.io.common.exceptions.ForbiddenException;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class SelectionStepTest {

    private final ApplicationDecisions decisions = mock(ApplicationDecisions.class);
    private final SelectionStepTypeHandler handler =
            new SelectionStepTypeHandler(decisions, mock(ApplicationReader.class), mock(IntakeRepository.class));
    private final OnboardingStepInstance step = OnboardingStepInstance.builder().onboardingInstanceId("run").build();
    private final AdmissionApplication application = new AdmissionApplication();

    @Test
    void withoutAnApplicationOnlyStaffFinishTheStep() {
        when(decisions.ofRun("run")).thenReturn(Optional.empty());
        assertThat(submit("ADMIN", Map.of())).isEqualTo(OnboardingStepInstanceStatus.COMPLETED);
        assertThatThrownBy(() -> submit("STUDENT", Map.of())).isInstanceOf(ForbiddenException.class);
        assertThat(handler.awaitsLearner(step, null)).isFalse();
    }

    @Test
    void decliningKeepsTheStepOpenAndAcceptingFinishesIt() {
        withChoice(Decision.OFFERED);
        assertThat(handler.awaitsLearner(step, null)).isTrue();
        assertThat(submit("PARENT", Map.of("choice_id", "c", "accept", false))).isEqualTo(OnboardingStepInstanceStatus.IN_PROGRESS);
        verify(decisions).decline(application, "c");
        assertThat(submit("PARENT", Map.of("choice_id", "c", "accept", true))).isEqualTo(OnboardingStepInstanceStatus.COMPLETED);
        verify(decisions).accept(application, "c", true);
    }

    @Test
    void staffMustSayWhichCourseUnlessOneIsTaken() {
        withChoice(Decision.PENDING);
        assertThatThrownBy(() -> submit("ADMIN", Map.of())).hasMessageContaining("Choose the course");
        withChoice(Decision.ACCEPTED);
        assertThat(submit("ADMIN", null)).isEqualTo(OnboardingStepInstanceStatus.COMPLETED);
    }

    @Test
    void aFamilyIsNotToldHereThatTheyWereNotSelected() {
        assertThat(SelectionStepTypeHandler.forFamily(choice("NOT_SELECTED")).decision()).isEqualTo("PENDING");
        assertThat(SelectionStepTypeHandler.forFamily(choice("WAITLISTED")).decision()).isEqualTo("WAITLISTED");
    }

    @Test
    void offersStayOpenForASensibleTime() {
        SelectionStepConfig.requireValid(null);
        SelectionStepConfig.requireValid(Map.of("offer_valid_days", 7));
        assertThatThrownBy(() -> SelectionStepConfig.requireValid(Map.of("offer_valid_days", 0))).hasMessageContaining("between 1 and 365");
    }

    private static ChoiceDTO choice(String decision) {
        return new ChoiceDTO("c", "p", "Class XI", "Science", 1, decision, null, false);
    }

    private OnboardingStepInstanceStatus submit(String role, Map<String, Object> payload) {
        return handler.onSubmit(step, OnboardingStep.builder().build(), payload, role, "u", true);
    }

    private void withChoice(Decision decision) {
        application.setId("app");
        ApplicationChoice choice = new ApplicationChoice("app", "p", 1);
        choice.setDecision(decision);
        when(decisions.ofRun("run")).thenReturn(Optional.of(application));
        when(decisions.choicesOf("app")).thenReturn(List.of(choice));
    }
}
