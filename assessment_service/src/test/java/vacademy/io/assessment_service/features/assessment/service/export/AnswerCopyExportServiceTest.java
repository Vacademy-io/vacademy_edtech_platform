package vacademy.io.assessment_service.features.assessment.service.export;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.assessment_service.features.assessment.dto.AssessmentUserFilter;
import vacademy.io.assessment_service.features.assessment.dto.ClosedAssessmentParticipantsResponse;
import vacademy.io.assessment_service.features.assessment.dto.ParticipantsDetailsDto;
import vacademy.io.assessment_service.features.assessment.dto.export.copies.AnswerCopiesRequest;
import vacademy.io.assessment_service.features.assessment.dto.export.copies.AnswerCopiesResponse;
import vacademy.io.assessment_service.features.assessment.dto.export.copies.AnswerCopyRow;
import vacademy.io.assessment_service.features.assessment.manager.AssessmentParticipantsManager;
import vacademy.io.assessment_service.features.assessment.repository.StudentAttemptRepository;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.VacademyException;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AnswerCopyExportServiceTest {

    private AssessmentParticipantsManager participants;
    private StudentAttemptRepository attempts;
    private AnswerCopyExportService service;
    private final CustomUserDetails user = mock(CustomUserDetails.class);

    @BeforeEach
    void setUp() {
        participants = mock(AssessmentParticipantsManager.class);
        attempts = mock(StudentAttemptRepository.class);
        service = new AnswerCopyExportService();
        ReflectionTestUtils.setField(service, "assessmentParticipantsManager", participants);
        ReflectionTestUtils.setField(service, "studentAttemptRepository", attempts);
    }

    private record Row(String getAttemptId, String getStudentName, String getUsername, String getEmail,
                       String getAttemptData, String getEvaluatedFileId) implements AnswerCopyRow {
    }

    private static ParticipantsDetailsDto listed(String attemptId) {
        ParticipantsDetailsDto p = mock(ParticipantsDetailsDto.class);
        when(p.getAttemptId()).thenReturn(attemptId);
        return p;
    }

    private void listOnTab(List<ParticipantsDetailsDto> rows) {
        ClosedAssessmentParticipantsResponse body = new ClosedAssessmentParticipantsResponse();
        body.setContent(rows);
        when(participants.getAllParticipantsForAssessment(any(), eq("inst"), eq("asmt"), any(), eq(0), anyInt()))
                .thenReturn(ResponseEntity.ok(body));
    }

    private static AnswerCopiesRequest filterRequest() {
        return new AnswerCopiesRequest("asmt", "inst", null, new AssessmentUserFilter());
    }

    @Test
    void listsCopiesInTabOrderWithOriginalFromAttemptDataAndCheckedFromAttempt() {
        listOnTab(List.of(listed("a2"), listed("a1"), listed(null)));
        when(attempts.findAnswerCopyRows(eq("asmt"), eq("inst"), any())).thenReturn(List.of(
                new Row("a1", "Asha", "asha1", "asha@x.in", "{\"fileId\":\"orig-1\",\"x\":1}", "chk-1"),
                new Row("a2", "Ravi", "ravi2", "ravi@x.in", null, "")));

        List<AnswerCopiesResponse.Item> items = service.listAnswerCopies(user, filterRequest()).getItems();

        assertThat(items).extracting(AnswerCopiesResponse.Item::getAttemptId).containsExactly("a2", "a1");
        assertThat(items.get(0).getOriginalFileId()).isNull();
        assertThat(items.get(0).getCheckedFileId()).isNull();
        assertThat(items.get(1).getOriginalFileId()).isEqualTo("orig-1");
        assertThat(items.get(1).getCheckedFileId()).isEqualTo("chk-1");
        assertThat(items.get(1).getStudentName()).isEqualTo("Asha");
    }

    @Test
    void explicitIdsSkipTheListQueryAndDropIdsFromOtherAssessments() {
        when(attempts.findAnswerCopyRows(eq("asmt"), eq("inst"), any())).thenReturn(List.of(
                new Row("a1", "Asha", "asha1", "asha@x.in", null, "chk-1")));

        List<AnswerCopiesResponse.Item> items = service.listAnswerCopies(user,
                new AnswerCopiesRequest("asmt", "inst", List.of("a1", "a1", "foreign"), null)).getItems();

        assertThat(items).extracting(AnswerCopiesResponse.Item::getAttemptId).containsExactly("a1");
        verify(participants, never()).getAllParticipantsForAssessment(any(), any(), any(), any(), any(), any());
    }

    @Test
    void rejectsASelectionOverTheLimit() {
        List<ParticipantsDetailsDto> many = new ArrayList<>();
        IntStream.range(0, AnswerCopyExportService.MAX_ATTEMPTS + 1).forEach(i -> many.add(listed("a" + i)));
        listOnTab(many);

        assertThatThrownBy(() -> service.listAnswerCopies(user, filterRequest()))
                .isInstanceOf(VacademyException.class)
                .hasMessageContaining("exceeds the limit");
        verify(attempts, never()).findAnswerCopyRows(any(), any(), any());
    }

    @Test
    void rejectsAnEmptySelection() {
        listOnTab(List.of());

        assertThatThrownBy(() -> service.listAnswerCopies(user, filterRequest()))
                .isInstanceOf(VacademyException.class)
                .hasMessageContaining("No submissions");
    }

    @Test
    void originalFileIdIgnoresBadJsonBlankAndNestedKeys() {
        assertThat(AnswerCopyExportService.extractOriginalFileId("{not json")).isNull();
        assertThat(AnswerCopyExportService.extractOriginalFileId("{\"fileId\":\"  \"}")).isNull();
        assertThat(AnswerCopyExportService.extractOriginalFileId("{\"q\":{\"fileId\":\"inner\"}}")).isNull();
        assertThat(AnswerCopyExportService.extractOriginalFileId("{\"fileId\":\"f-9\"}")).isEqualTo("f-9");
    }
}
