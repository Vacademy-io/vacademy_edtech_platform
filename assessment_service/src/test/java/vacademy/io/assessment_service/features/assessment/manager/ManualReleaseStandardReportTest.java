package vacademy.io.assessment_service.features.assessment.manager;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.assessment_service.features.assessment.dto.admin_get_dto.response.StudentReportOverallDetailDto;
import vacademy.io.assessment_service.features.assessment.entity.Assessment;
import vacademy.io.assessment_service.features.assessment.entity.AssessmentUserRegistration;
import vacademy.io.assessment_service.features.assessment.entity.StudentAttempt;
import vacademy.io.assessment_service.features.assessment.notification.AssessmentReportNotificationService;
import vacademy.io.assessment_service.features.assessment.notification.ResultNotificationService;
import vacademy.io.assessment_service.features.assessment.service.AssessmentWorkflowEventPublisher;
import vacademy.io.assessment_service.features.assessment.service.ReleaseStateWriter;
import vacademy.io.assessment_service.features.assessment.service.ReportPdfRenderService;
import vacademy.io.assessment_service.features.assessment.service.aireport.AiReportPdfService;
import vacademy.io.assessment_service.features.client.AdminCoreServiceClient;
import vacademy.io.assessment_service.features.learner_assessment.dto.ReportClassContext;
import vacademy.io.assessment_service.features.learner_assessment.service.LearnerReportService;
import vacademy.io.common.media.service.FileService;

import java.util.HashSet;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * A MANUAL assessment is not only a hand-checked copy: it is also used for objective tests whose
 * result is released days later. Learners with a checked copy keep getting it; learners without
 * one now get the standard result report (they used to get no email at all).
 */
class ManualReleaseStandardReportTest {

    private AssessmentParticipantsManager manager;
    private ReleaseStateWriter writer;
    private AssessmentReportNotificationService checkedCopyMailer;
    private ResultNotificationService resultMailer;
    private AdminCoreServiceClient adminCore;
    private LearnerReportService learnerReports;
    private AiReportPdfService aiReports;
    private FileService files;

    @BeforeEach
    void setUp() throws Exception {
        AssessmentParticipantsManager real = new AssessmentParticipantsManager();
        writer = mock(ReleaseStateWriter.class);
        checkedCopyMailer = mock(AssessmentReportNotificationService.class);
        resultMailer = mock(ResultNotificationService.class);
        adminCore = mock(AdminCoreServiceClient.class);
        learnerReports = mock(LearnerReportService.class);
        aiReports = mock(AiReportPdfService.class);
        files = mock(FileService.class);
        ReflectionTestUtils.setField(real, "releaseStateWriter", writer);
        ReflectionTestUtils.setField(real, "assessmentReportNotificationService", checkedCopyMailer);
        ReflectionTestUtils.setField(real, "assessmentWorkflowEventPublisher", mock(AssessmentWorkflowEventPublisher.class));
        ReflectionTestUtils.setField(real, "adminCoreServiceClient", adminCore);
        ReflectionTestUtils.setField(real, "resultNotificationService", resultMailer);
        ReflectionTestUtils.setField(real, "learnerReportService", learnerReports);
        ReflectionTestUtils.setField(real, "aiReportPdfService", aiReports);
        ReflectionTestUtils.setField(real, "reportPdfRenderService", mock(ReportPdfRenderService.class));
        ReflectionTestUtils.setField(real, "fileService", files);

        when(adminCore.isLearnerResultNotificationEnabled(anyString())).thenReturn(true);
        when(learnerReports.loadClassContext(anyString(), anyString())).thenReturn(mock(ReportClassContext.class));
        when(resultMailer.resolve(anyString(), anyString())).thenReturn(new ResultNotificationService.Templates(null, null));
        when(files.getFileFromFileId("copy-c1")).thenReturn(new byte[] {9});
        when(aiReports.renderWithVariables(any(), anyString(), anyString(), anyString(), any(), any()))
                .thenReturn(new AiReportPdfService.Rendered(new byte[] {1}, Map.of("assessment_name", "Unit Test 3")));

        manager = spy(real);
        doReturn(mock(StudentReportOverallDetailDto.class)).when(manager)
                .createStudentReportDetailResponse(any(ReportClassContext.class), anyString(), anyString());
    }

    private static Assessment manualExam() {
        Assessment a = new Assessment();
        a.setId("asmt-1");
        a.setName("Unit Test 3");
        a.setEvaluationType("MANUAL");
        return a;
    }

    private static StudentAttempt attempt(String id, Assessment exam, String status, String checkedCopyId) {
        AssessmentUserRegistration r = new AssessmentUserRegistration();
        r.setAssessment(exam);
        r.setUserId("user-" + id);
        r.setUserEmail(id + "@example.com");
        r.setStudentAttempts(new HashSet<>());
        StudentAttempt a = new StudentAttempt();
        a.setId(id);
        a.setRegistration(r);
        a.setStatus(status);
        a.setEvaluatedFileId(checkedCopyId);
        return a;
    }

    @Test
    @SuppressWarnings("unchecked")
    void checked_copy_learners_keep_the_copy_and_the_rest_get_the_standard_report() {
        Assessment exam = manualExam();
        StudentAttempt withCopy = attempt("c1", exam, "ENDED", "copy-c1");
        StudentAttempt mcqOnly = attempt("m1", exam, "ENDED", null);

        ReflectionTestUtils.invokeMethod(manager, "createParticipantsReportAndSendEmail",
                List.of(withCopy, mcqOnly), exam, "inst-1");

        verify(writer).release(withCopy);
        verify(writer).release(mcqOnly);

        ArgumentCaptor<Map<StudentAttempt, byte[]>> copies = ArgumentCaptor.forClass(Map.class);
        verify(checkedCopyMailer).sendAssessmentReportsToLearners(copies.capture(), eq("asmt-1"), eq("inst-1"));
        assertEquals(List.of(withCopy), List.copyOf(copies.getValue().keySet()));

        ArgumentCaptor<List<ResultNotificationService.Item>> items = ArgumentCaptor.forClass(List.class);
        verify(resultMailer).sendEmails(items.capture(), eq("asmt-1"), eq("inst-1"), any());
        assertEquals(1, items.getValue().size());
        assertEquals("m1", items.getValue().get(0).attempt().getId());
    }

    @Test
    void an_attempt_that_was_never_submitted_gets_no_report() {
        Assessment exam = manualExam();
        StudentAttempt notSubmitted = attempt("n1", exam, "PREVIEW", null);

        ReflectionTestUtils.invokeMethod(manager, "createParticipantsReportAndSendEmail",
                List.of(notSubmitted), exam, "inst-1");

        verify(writer).release(notSubmitted);
        verify(resultMailer, never()).sendEmails(anyList(), anyString(), anyString(), any());
    }

    @Test
    @SuppressWarnings("unchecked")
    void a_checked_copy_that_cannot_be_fetched_falls_back_to_the_standard_report() throws Exception {
        when(files.getFileFromFileId("copy-x1")).thenThrow(new RuntimeException("storage down"));
        Assessment exam = manualExam();
        StudentAttempt copyMissing = attempt("x1", exam, "ENDED", "copy-x1");

        ReflectionTestUtils.invokeMethod(manager, "createParticipantsReportAndSendEmail",
                List.of(copyMissing), exam, "inst-1");

        verify(writer).release(copyMissing);
        // Not the checked-copy mail (there is no copy to attach) ...
        ArgumentCaptor<Map<StudentAttempt, byte[]>> copies = ArgumentCaptor.forClass(Map.class);
        verify(checkedCopyMailer).sendAssessmentReportsToLearners(copies.capture(), eq("asmt-1"), eq("inst-1"));
        assertEquals(0, copies.getValue().size());
        // ... but the standard result report, so the learner is still told their result is out.
        ArgumentCaptor<List<ResultNotificationService.Item>> items = ArgumentCaptor.forClass(List.class);
        verify(resultMailer).sendEmails(items.capture(), eq("asmt-1"), eq("inst-1"), any());
        assertEquals(1, items.getValue().size());
        assertEquals("x1", items.getValue().get(0).attempt().getId());
    }

    @Test
    void notifications_turned_off_means_no_report_is_even_rendered() throws Exception {
        when(adminCore.isLearnerResultNotificationEnabled(anyString())).thenReturn(false);
        Assessment exam = manualExam();
        StudentAttempt mcqOnly = attempt("m1", exam, "ENDED", null);

        ReflectionTestUtils.invokeMethod(manager, "createParticipantsReportAndSendEmail",
                List.of(mcqOnly), exam, "inst-1");

        verify(writer).release(mcqOnly);
        verify(learnerReports, never()).loadClassContext(anyString(), anyString());
        verify(aiReports, never()).renderWithVariables(any(), anyString(), anyString(), anyString(), any(), any());
        verify(resultMailer, never()).sendEmails(anyList(), anyString(), anyString(), any());
    }

    private static ResultNotificationService.Templates parentWhatsAppOnly() {
        return new ResultNotificationService.Templates(null, null,
                new ResultNotificationService.Parents(null, Map.of("name", "result_parent")));
    }

    @Test
    @SuppressWarnings("unchecked")
    void learners_off_but_parents_told_still_reach_the_parents_and_nobody_else() throws Exception {
        when(adminCore.isLearnerResultNotificationEnabled(anyString())).thenReturn(false);
        when(resultMailer.resolve(anyString(), anyString())).thenReturn(parentWhatsAppOnly());
        Assessment exam = manualExam();
        StudentAttempt withCopy = attempt("c1", exam, "ENDED", "copy-c1");
        StudentAttempt mcqOnly = attempt("m1", exam, "ENDED", null);

        ReflectionTestUtils.invokeMethod(manager, "createParticipantsReportAndSendEmail",
                List.of(withCopy, mcqOnly), exam, "inst-1");

        // The checked copy: the parents' copy only.
        ArgumentCaptor<Map<StudentAttempt, byte[]>> copies = ArgumentCaptor.forClass(Map.class);
        verify(checkedCopyMailer).sendAssessmentReportsToParentsOnly(copies.capture(), eq("asmt-1"), eq("inst-1"));
        assertEquals(List.of(withCopy), List.copyOf(copies.getValue().keySet()));
        verify(checkedCopyMailer, never()).sendAssessmentReportsToLearners(anyMap(), anyString(), anyString());

        // No copy: the standard report is made, for the parents only.
        ArgumentCaptor<List<ResultNotificationService.Item>> items = ArgumentCaptor.forClass(List.class);
        verify(resultMailer).sendToParents(items.capture(), eq("asmt-1"), eq("inst-1"), any());
        assertEquals("m1", items.getValue().get(0).attempt().getId());
        verify(resultMailer, never()).sendEmails(anyList(), anyString(), anyString(), any());
        verify(resultMailer, never()).sendWhatsApps(anyList(), anyString(), anyString(), any());
    }

    @Test
    void learners_on_with_only_a_parent_whatsapp_uploads_nothing_as_before() throws Exception {
        var uploads = mock(vacademy.io.assessment_service.features.assessment.service.ReportPdfUploadService.class);
        ReflectionTestUtils.setField(manager, "reportPdfUploadService", uploads);
        when(resultMailer.resolve(anyString(), anyString())).thenReturn(parentWhatsAppOnly());
        Assessment exam = manualExam();

        ReflectionTestUtils.invokeMethod(manager, "createParticipantsReportAndSendEmail",
                List.of(attempt("m1", exam, "ENDED", null)), exam, "inst-1");

        verify(uploads, never()).upload(any(), anyString(), anyString(), anyString());
        verify(resultMailer).sendEmails(anyList(), eq("asmt-1"), eq("inst-1"), any());
    }

    @Test
    void learners_off_with_a_parent_whatsapp_uploads_the_report_for_its_document() throws Exception {
        var uploads = mock(vacademy.io.assessment_service.features.assessment.service.ReportPdfUploadService.class);
        when(uploads.upload(any(), anyString(), anyString(), anyString())).thenReturn("file-m1");
        ReflectionTestUtils.setField(manager, "reportPdfUploadService", uploads);
        when(adminCore.isLearnerResultNotificationEnabled(anyString())).thenReturn(false);
        when(resultMailer.resolve(anyString(), anyString())).thenReturn(parentWhatsAppOnly());
        Assessment exam = manualExam();

        ReflectionTestUtils.invokeMethod(manager, "createParticipantsReportAndSendEmail",
                List.of(attempt("m1", exam, "ENDED", null)), exam, "inst-1");

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<ResultNotificationService.Item>> items = ArgumentCaptor.forClass(List.class);
        verify(resultMailer).sendToParents(items.capture(), eq("asmt-1"), eq("inst-1"), any());
        assertEquals("file-m1", items.getValue().get(0).documentFileId());
    }

    @Test
    void learners_off_with_parents_told_does_not_start_the_result_workflow_for_attempts_without_a_copy() throws Exception {
        when(adminCore.isLearnerResultNotificationEnabled(anyString())).thenReturn(false);
        when(resultMailer.resolve(anyString(), anyString())).thenReturn(parentWhatsAppOnly());
        AssessmentWorkflowEventPublisher workflow =
                (AssessmentWorkflowEventPublisher) ReflectionTestUtils.getField(manager, "assessmentWorkflowEventPublisher");
        Assessment exam = manualExam();

        ReflectionTestUtils.invokeMethod(manager, "createParticipantsReportAndSendEmail",
                List.of(attempt("m1", exam, "ENDED", null)), exam, "inst-1");

        // The parents are told, but the workflow stays as before: this path used to stop when learners were off.
        verify(resultMailer).sendToParents(anyList(), eq("asmt-1"), eq("inst-1"), any());
        verify(workflow, never()).publishResultReleased(anyList());
    }

    @Test
    void learners_on_still_start_the_result_workflow_for_attempts_without_a_copy() throws Exception {
        AssessmentWorkflowEventPublisher workflow =
                (AssessmentWorkflowEventPublisher) ReflectionTestUtils.getField(manager, "assessmentWorkflowEventPublisher");
        Assessment exam = manualExam();

        ReflectionTestUtils.invokeMethod(manager, "createParticipantsReportAndSendEmail",
                List.of(attempt("m1", exam, "ENDED", null)), exam, "inst-1");

        verify(workflow).publishResultReleased(anyList());
    }

    @Test
    void learners_off_and_parents_not_told_renders_nothing() throws Exception {
        when(adminCore.isLearnerResultNotificationEnabled(anyString())).thenReturn(false);
        // resolve() leaves the parents out when the institute switch is off or the box is unticked.
        when(resultMailer.resolve(anyString(), anyString())).thenReturn(
                new ResultNotificationService.Templates(null, null, null));
        Assessment exam = manualExam();
        StudentAttempt mcqOnly = attempt("m1", exam, "ENDED", null);

        ReflectionTestUtils.invokeMethod(manager, "createParticipantsReportAndSendEmail",
                List.of(mcqOnly), exam, "inst-1");

        verify(aiReports, never()).renderWithVariables(any(), anyString(), anyString(), anyString(), any(), any());
        verify(resultMailer, never()).sendToParents(anyList(), anyString(), anyString(), any());
    }

    @Test
    @SuppressWarnings("unchecked")
    void an_auto_evaluated_batch_with_learners_off_goes_to_the_parents_only() {
        when(adminCore.isLearnerResultNotificationEnabled(anyString())).thenReturn(false);
        Assessment exam = manualExam();
        StudentAttempt a1 = attempt("a1", exam, "ENDED", null);
        Map<StudentAttempt, byte[]> reports = new java.util.HashMap<>(Map.of(a1, new byte[] {1}));

        ReflectionTestUtils.invokeMethod(manager, "sendResultNotifications", reports,
                new java.util.HashMap<String, Map<String, String>>(), "asmt-1", "inst-1", parentWhatsAppOnly());

        ArgumentCaptor<List<ResultNotificationService.Item>> items = ArgumentCaptor.forClass(List.class);
        verify(resultMailer).sendToParents(items.capture(), eq("asmt-1"), eq("inst-1"), any());
        assertEquals("a1", items.getValue().get(0).attempt().getId());
        verify(resultMailer, never()).sendEmails(anyList(), anyString(), anyString(), any());
        verify(resultMailer, never()).sendWhatsApps(anyList(), anyString(), anyString(), any());
    }

    @Test
    void an_auto_evaluated_batch_with_learners_on_still_tells_everyone() {
        Assessment exam = manualExam();
        StudentAttempt a1 = attempt("a1", exam, "ENDED", null);
        Map<StudentAttempt, byte[]> reports = new java.util.HashMap<>(Map.of(a1, new byte[] {1}));

        ReflectionTestUtils.invokeMethod(manager, "sendResultNotifications", reports,
                new java.util.HashMap<String, Map<String, String>>(), "asmt-1", "inst-1", parentWhatsAppOnly());

        verify(resultMailer).sendEmails(anyList(), eq("asmt-1"), eq("inst-1"), any());
        verify(resultMailer).sendWhatsApps(anyList(), eq("asmt-1"), eq("inst-1"), any());
        verify(resultMailer).sendToParents(anyList(), eq("asmt-1"), eq("inst-1"), any());
    }

    @Test
    void one_learner_failing_to_render_does_not_stop_the_others() throws Exception {
        Assessment exam = manualExam();
        StudentAttempt bad = attempt("b1", exam, "ENDED", null);
        StudentAttempt good = attempt("g1", exam, "ENDED", null);
        doReturn(mock(StudentReportOverallDetailDto.class)).when(manager)
                .createStudentReportDetailResponse(any(ReportClassContext.class), eq("g1"), anyString());
        org.mockito.Mockito.doThrow(new RuntimeException("boom")).when(manager)
                .createStudentReportDetailResponse(any(ReportClassContext.class), eq("b1"), anyString());

        ReflectionTestUtils.invokeMethod(manager, "createParticipantsReportAndSendEmail",
                List.of(bad, good), exam, "inst-1");

        verify(writer).release(bad);
        verify(writer).release(good);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<ResultNotificationService.Item>> items = ArgumentCaptor.forClass(List.class);
        verify(resultMailer).sendEmails(items.capture(), eq("asmt-1"), eq("inst-1"), any());
        assertEquals(1, items.getValue().size());
        assertEquals("g1", items.getValue().get(0).attempt().getId());
        verify(checkedCopyMailer).sendAssessmentReportsToLearners(anyMap(), anyString(), anyString());
    }
}
