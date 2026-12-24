package vacademy.io.assessment_service.features.assessment.notification;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.assessment_service.features.assessment.entity.AssessmentUserRegistration;
import vacademy.io.assessment_service.features.assessment.entity.StudentAttempt;
import vacademy.io.assessment_service.features.assessment.service.aireport.AiReportPdfService;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * A checked-copy release loads the learner's report values (marks, total, percentage) whenever a
 * bound template can name them: the institute's email, a WhatsApp, or a parent template. Without
 * them a parent WhatsApp with marks variables goes out blank and Meta refuses it.
 */
class AssessmentReportNotificationReportValuesTest {

    private static final Map<String, Object> DEFAULT_EMAIL = Map.of("level", "DEFAULT", "content", "<p>Hi</p>");
    private static final Map<String, String> VALUES = Map.of("score", "19", "max_score", "25", "percentage", "76");

    private ResultNotificationService results;
    private AiReportPdfService reports;
    private AssessmentReportNotificationService service;

    @BeforeEach
    void setUp() {
        results = mock(ResultNotificationService.class);
        reports = mock(AiReportPdfService.class);
        when(reports.variables(any(), any(), any(), any(), any(), any(), any())).thenReturn(VALUES);
        service = new AssessmentReportNotificationService();
        ReflectionTestUtils.setField(service, "resultNotificationService", results);
        ReflectionTestUtils.setField(service, "aiReportPdfService", reports);
    }

    private static StudentAttempt attempt() {
        AssessmentUserRegistration r = new AssessmentUserRegistration();
        r.setUserId("u-1");
        r.setSourceId("batch-1");
        r.setUserEmail("learner@school.in");
        r.setParticipantName("Learner One");
        StudentAttempt a = new StudentAttempt();
        a.setId("a1");
        a.setRegistration(r);
        a.setEvaluatedFileId("copy-1");
        return a;
    }

    @SuppressWarnings("unchecked")
    @Test
    void aParentTemplateGetsTheMarksEvenWithTheBuiltInEmail() {
        ResultNotificationService.Templates templates = new ResultNotificationService.Templates(DEFAULT_EMAIL, null,
                new ResultNotificationService.Parents(null, Map.of("name", "result_parent")));
        when(results.resolve("inst", "as1")).thenReturn(templates);

        service.sendAssessmentReportsToLearners(Map.of(attempt(), new byte[]{1}), "as1", "inst");

        verify(reports).variables(eq("u-1"), eq("as1"), eq("a1"), eq("inst"), isNull(), isNull(), isNull());
        ArgumentCaptor<List<ResultNotificationService.Item>> sent = ArgumentCaptor.forClass(List.class);
        verify(results).sendToParents(sent.capture(), eq("as1"), eq("inst"), same(templates));
        assertThat(sent.getValue()).hasSize(1);
        assertThat(sent.getValue().get(0).variables()).containsAllEntriesOf(VALUES);
    }

    @Test
    void aLearnerWhatsAppAlsoGetsTheMarks() {
        when(results.resolve("inst", "as1")).thenReturn(
                new ResultNotificationService.Templates(DEFAULT_EMAIL, Map.of("name", "result_report")));

        service.sendAssessmentReportsToLearners(Map.of(attempt(), new byte[]{1}), "as1", "inst");

        verify(reports).variables(any(), any(), any(), any(), any(), any(), any());
    }

    @SuppressWarnings("unchecked")
    @Test
    void parentsOnlySendsTheParentsCopyAndNoLearnerMessage() {
        ResultNotificationService.Templates templates = new ResultNotificationService.Templates(DEFAULT_EMAIL,
                Map.of("name", "result_report"), new ResultNotificationService.Parents(null, Map.of("name", "result_parent")));
        when(results.resolve("inst", "as1")).thenReturn(templates);
        StudentAttempt noEmail = attempt();
        noEmail.getRegistration().setUserEmail(null); // the parents are still reachable

        service.sendAssessmentReportsToParentsOnly(Map.of(noEmail, new byte[]{1}), "as1", "inst");

        ArgumentCaptor<List<ResultNotificationService.Item>> sent = ArgumentCaptor.forClass(List.class);
        verify(results).sendToParents(sent.capture(), eq("as1"), eq("inst"), same(templates));
        assertThat(sent.getValue()).hasSize(1);
        assertThat(sent.getValue().get(0).documentFileId()).isEqualTo("copy-1");
        assertThat(sent.getValue().get(0).variables()).containsAllEntriesOf(VALUES);
        verify(results, never()).sendEmails(any(), any(), any(), any());
        verify(results, never()).sendWhatsApps(any(), any(), any(), any());
    }

    @Test
    void parentsOnlyWithTheParentsNotToldSendsNothing() {
        when(results.resolve("inst", "as1")).thenReturn(new ResultNotificationService.Templates(DEFAULT_EMAIL, null, null));

        service.sendAssessmentReportsToParentsOnly(Map.of(attempt(), new byte[]{1}), "as1", "inst");

        verifyNoInteractions(reports);
        verify(results, never()).sendToParents(any(), any(), any(), any());
        verify(results, never()).sendEmails(any(), any(), any(), any());
    }

    @Test
    void onlyTheBuiltInEmailSkipsTheReportLoad() {
        when(results.resolve("inst", "as1")).thenReturn(new ResultNotificationService.Templates(DEFAULT_EMAIL, null,
                new ResultNotificationService.Parents(null, null)));

        service.sendAssessmentReportsToLearners(Map.of(attempt(), new byte[]{1}), "as1", "inst");

        verifyNoInteractions(reports);
        verify(results).sendEmails(any(), eq("as1"), eq("inst"), any());
    }
}
