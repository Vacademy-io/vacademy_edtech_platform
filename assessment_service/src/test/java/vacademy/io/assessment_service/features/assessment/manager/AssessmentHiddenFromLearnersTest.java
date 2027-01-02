package vacademy.io.assessment_service.features.assessment.manager;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import vacademy.io.assessment_service.features.assessment.dto.AssessmentSaveResponseDto;
import vacademy.io.assessment_service.features.assessment.entity.Assessment;
import vacademy.io.assessment_service.features.assessment.enums.AssessmentStatus;
import vacademy.io.assessment_service.features.assessment.repository.AssessmentRepository;
import vacademy.io.assessment_service.features.assessment.service.AssessmentWorkflowEventPublisher;
import vacademy.io.assessment_service.features.notification.service.LearnerAssessmentNoticeService;
import vacademy.io.common.exceptions.VacademyException;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Hide a published test from learners and show it again, from the Basic Info step. */
class AssessmentHiddenFromLearnersTest {

    private AssessmentBasicDetailsManager manager;
    private AssessmentRepository assessments;
    private AssessmentWorkflowEventPublisher events;
    private LearnerAssessmentNoticeService notices;

    @BeforeEach
    void setUp() {
        manager = new AssessmentBasicDetailsManager();
        assessments = mock(AssessmentRepository.class);
        events = mock(AssessmentWorkflowEventPublisher.class);
        notices = mock(LearnerAssessmentNoticeService.class);
        manager.assessmentRepository = assessments;
        manager.assessmentWorkflowEventPublisher = events;
        manager.learnerAssessmentNoticeService = notices;
        when(assessments.save(any(Assessment.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    private Assessment existing(String status, String source) {
        Assessment a = new Assessment();
        a.setId("a1");
        a.setPlayMode("MOCK");
        a.setStatus(status);
        a.setSource(source);
        when(assessments.findByAssessmentIdAndInstituteId("a1", "inst-1")).thenReturn(Optional.of(a));
        return a;
    }

    @Test
    void hide_moves_a_published_test_to_hidden() {
        existing("PUBLISHED", null);
        when(assessments.updateStatusIfCurrent("a1", "PUBLISHED", "HIDDEN")).thenReturn(1);

        AssessmentSaveResponseDto body = manager.setHiddenFromLearners("a1", "inst-1", true).getBody();

        assertThat(body.getAssessmentStatus()).isEqualTo("HIDDEN");
        verify(assessments).updateStatusIfCurrent("a1", "PUBLISHED", "HIDDEN");
        verify(assessments, never()).save(any());
    }

    @Test
    void show_moves_it_back_without_sending_anything_again() {
        existing("HIDDEN", null);
        when(assessments.updateStatusIfCurrent("a1", "HIDDEN", "PUBLISHED")).thenReturn(1);

        AssessmentSaveResponseDto body = manager.setHiddenFromLearners("a1", "inst-1", false).getBody();

        assertThat(body.getAssessmentStatus()).isEqualTo("PUBLISHED");
        verifyNoInteractions(events, notices);
    }

    @Test
    void asking_for_the_status_it_already_has_changes_nothing() {
        existing("HIDDEN", null);

        assertThat(manager.setHiddenFromLearners("a1", "inst-1", true).getBody().getAssessmentStatus())
                .isEqualTo("HIDDEN");
        verify(assessments, never()).updateStatusIfCurrent(anyString(), anyString(), anyString());
    }

    @Test
    void a_draft_or_deleted_test_cannot_be_hidden_or_shown() {
        for (String status : List.of("DRAFT", "DELETED")) {
            existing(status, null);
            assertThatThrownBy(() -> manager.setHiddenFromLearners("a1", "inst-1", true))
                    .isInstanceOf(VacademyException.class);
            assertThatThrownBy(() -> manager.setHiddenFromLearners("a1", "inst-1", false))
                    .isInstanceOf(VacademyException.class);
        }
        verify(assessments, never()).updateStatusIfCurrent(anyString(), anyString(), anyString());
    }

    @Test
    void an_api_exam_cannot_be_hidden() {
        existing("PUBLISHED", "API");

        assertThatThrownBy(() -> manager.setHiddenFromLearners("a1", "inst-1", true))
                .isInstanceOf(VacademyException.class)
                .hasMessageContaining("API");
        verify(assessments, never()).updateStatusIfCurrent(anyString(), anyString(), anyString());
    }

    @Test
    void a_status_changed_meanwhile_is_reported() {
        existing("PUBLISHED", null);
        when(assessments.updateStatusIfCurrent("a1", "PUBLISHED", "HIDDEN")).thenReturn(0);

        assertThatThrownBy(() -> manager.setHiddenFromLearners("a1", "inst-1", true))
                .isInstanceOf(VacademyException.class);
    }

    @Test
    void publish_after_an_edit_keeps_a_hidden_test_hidden_and_sends_nothing() {
        Assessment a = existing("HIDDEN", null);

        AssessmentSaveResponseDto body = manager.publishAssessment(null, Map.of(), "a1", "inst-1", "MOCK").getBody();

        assertThat(a.getStatus()).isEqualTo("HIDDEN");
        assertThat(body.getAssessmentStatus()).isEqualTo("HIDDEN");
        verifyNoInteractions(events, notices);
    }

    @Test
    void publish_of_a_draft_still_publishes_and_notifies() {
        Assessment a = existing("DRAFT", null);

        AssessmentSaveResponseDto body = manager.publishAssessment(null, Map.of(), "a1", "inst-1", "MOCK").getBody();

        assertThat(a.getStatus()).isEqualTo("PUBLISHED");
        assertThat(body.getAssessmentStatus()).isEqualTo("PUBLISHED");
        verify(events).publishAssessmentPublished(any(Assessment.class), eq("inst-1"), any());
        verify(notices).sendAssignedOnPublish("a1");
    }

    @Test
    void republish_of_a_published_test_sends_nothing() {
        Assessment a = existing("PUBLISHED", null);

        manager.publishAssessment(null, Map.of(), "a1", "inst-1", "MOCK");

        assertThat(a.getStatus()).isEqualTo("PUBLISHED");
        verifyNoInteractions(events, notices);
    }

    @Test
    void admin_filters_asking_for_published_also_get_hidden() {
        assertThat(AssessmentStatus.withHiddenForAdmin(List.of("PUBLISHED")))
                .containsExactlyInAnyOrder("PUBLISHED", "HIDDEN");
        assertThat(AssessmentStatus.withHiddenForAdmin(List.of("PUBLISHED", "DRAFT")))
                .containsExactlyInAnyOrder("PUBLISHED", "DRAFT", "HIDDEN");
        assertThat(AssessmentStatus.withHiddenForAdmin(List.of("DRAFT"))).containsExactly("DRAFT");
        assertThat(AssessmentStatus.withHiddenForAdmin(new ArrayList<>())).isEmpty();
        assertThat(AssessmentStatus.withHiddenForAdmin(null)).isNull();
    }
}
