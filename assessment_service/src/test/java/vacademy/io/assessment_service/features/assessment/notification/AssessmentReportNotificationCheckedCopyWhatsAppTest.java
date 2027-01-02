package vacademy.io.assessment_service.features.assessment.notification;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.assessment_service.features.assessment.entity.AssessmentUserRegistration;
import vacademy.io.assessment_service.features.assessment.entity.StudentAttempt;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** A manual test's release (checked copy attached) also sends the bound result WhatsApp, with the checked copy. */
class AssessmentReportNotificationCheckedCopyWhatsAppTest {

    private ResultNotificationService results;
    private AssessmentReportNotificationService service;

    private static final ResultNotificationService.Templates WITH_WHATSAPP = new ResultNotificationService.Templates(
            Map.of("level", "DEFAULT", "content", "<p>Hi</p>"), Map.of("name", "result_report"));

    @BeforeEach
    void setUp() {
        results = mock(ResultNotificationService.class);
        service = new AssessmentReportNotificationService();
        ReflectionTestUtils.setField(service, "resultNotificationService", results);
    }

    private static StudentAttempt attempt(String id, String checkedCopyFileId) {
        AssessmentUserRegistration r = new AssessmentUserRegistration();
        r.setUserId("u-" + id);
        r.setSourceId("batch-1");
        r.setUserEmail(id + "@school.in");
        r.setParticipantName("Learner " + id);
        StudentAttempt a = new StudentAttempt();
        a.setId(id);
        a.setRegistration(r);
        a.setEvaluatedFileId(checkedCopyFileId);
        return a;
    }

    @SuppressWarnings("unchecked")
    @Test
    void sendsTheCheckedCopyOnWhatsAppForLearnersWhoHaveOne() {
        when(results.resolve("inst", "as1")).thenReturn(WITH_WHATSAPP);
        Map<StudentAttempt, byte[]> copies = new LinkedHashMap<>();
        copies.put(attempt("a1", "copy-1"), new byte[]{1});
        copies.put(attempt("a2", null), new byte[]{2});

        service.sendAssessmentReportsToLearners(copies, "as1", "inst");

        verify(results).sendEmails(argThat(items -> items.size() == 2), eq("as1"), eq("inst"), any());
        ArgumentCaptor<List<ResultNotificationService.Item>> sent = ArgumentCaptor.forClass(List.class);
        verify(results).sendWhatsApps(sent.capture(), eq("as1"), eq("inst"), same(WITH_WHATSAPP));
        assertThat(sent.getValue()).hasSize(1);
        assertThat(sent.getValue().get(0).documentFileId()).isEqualTo("copy-1");
        assertThat(sent.getValue().get(0).attempt().getId()).isEqualTo("a1");
    }

    @Test
    void noWhatsAppWhenNoneIsBound() {
        when(results.resolve("inst", "as1")).thenReturn(new ResultNotificationService.Templates(null, null));
        Map<StudentAttempt, byte[]> copies = Map.of(attempt("a1", "copy-1"), new byte[]{1});

        service.sendAssessmentReportsToLearners(copies, "as1", "inst");

        verify(results).sendEmails(any(), any(), any(), any());
        verify(results, never()).sendWhatsApps(any(), any(), any(), any());
    }

    @Test
    void theWhatsAppStillGoesWhenTheEmailFails() {
        when(results.resolve("inst", "as1")).thenReturn(WITH_WHATSAPP);
        doThrow(new IllegalStateException("mailer down")).when(results).sendEmails(any(), any(), any(), any());
        Map<StudentAttempt, byte[]> copies = Map.of(attempt("a1", "copy-1"), new byte[]{1});

        assertThatThrownBy(() -> service.sendAssessmentReportsToLearners(copies, "as1", "inst"))
                .isInstanceOf(IllegalStateException.class);
        verify(results).sendWhatsApps(any(), eq("as1"), eq("inst"), same(WITH_WHATSAPP));
    }
}
