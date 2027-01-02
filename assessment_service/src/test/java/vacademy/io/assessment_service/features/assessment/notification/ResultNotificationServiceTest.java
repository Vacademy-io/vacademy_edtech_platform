package vacademy.io.assessment_service.features.assessment.notification;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import vacademy.io.assessment_service.features.assessment.entity.Assessment;
import vacademy.io.assessment_service.features.assessment.entity.AssessmentUserRegistration;
import vacademy.io.assessment_service.features.assessment.entity.StudentAttempt;
import vacademy.io.assessment_service.features.assessment.repository.AssessmentNotificationMetadataRepository;
import vacademy.io.assessment_service.features.auth_service.service.AuthService;
import vacademy.io.assessment_service.features.client.AdminCoreServiceClient;
import vacademy.io.assessment_service.features.notification.dto.unified.UnifiedSendRequest;
import vacademy.io.assessment_service.features.notification.service.NotificationService;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.media.service.FileService;
import vacademy.io.common.notification.dto.AttachmentNotificationDTO;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ResultNotificationServiceTest {

    private final AdminCoreServiceClient adminCore = mock(AdminCoreServiceClient.class);
    private final NotificationService notifications = mock(NotificationService.class);
    private final FileService files = mock(FileService.class);
    private final ResultNotificationService service = new ResultNotificationService(adminCore, notifications, files);

    private static StudentAttempt attempt(String id, String email, String phone, String fileId) {
        AssessmentUserRegistration reg = new AssessmentUserRegistration();
        reg.setUserId("u-" + id);
        reg.setUserEmail(email);
        reg.setPhoneNumber(phone);
        reg.setParticipantName("Riya Verma");
        StudentAttempt a = new StudentAttempt();
        a.setId(id);
        a.setRegistration(reg);
        a.setReportPdfFileId(fileId);
        return a;
    }

    private static final Map<String, String> VARS = Map.of("student_name", "Riya Verma", "score", "70",
            "max_score", "100", "scholarship_percent", "70", "assessment_name", "UnlockX - Class 10");

    @Test
    void emailUsesTheBoundTemplateAndCarriesEveryReportValue() {
        var templates = new ResultNotificationService.Templates(
                Map.of("name", "UnlockX result", "subject", "Result: {{assessment_name}}", "content", "<p>Hi {{student_name}}, {{scholarship_percent}}%</p>"),
                null);
        service.sendEmails(List.of(new ResultNotificationService.Item(attempt("a1", "r@x.com", null, null), new byte[]{1, 2}, VARS)),
                "as1", "inst", templates);
        ArgumentCaptor<AttachmentNotificationDTO> dto = ArgumentCaptor.forClass(AttachmentNotificationDTO.class);
        verify(notifications).sendAttachmentEmailToUsers(dto.capture(), eq("inst"));
        assertThat(dto.getValue().getSubject()).isEqualTo("Result: {{assessment_name}}");
        assertThat(dto.getValue().getBody()).contains("{{scholarship_percent}}");
        var user = dto.getValue().getUsers().get(0);
        assertThat(user.getPlaceholders()).containsEntry("scholarship_percent", "70").containsEntry("learner_name", "Riya Verma");
        assertThat(user.getAttachments().get(0).getAttachmentName()).isEqualTo("UnlockX - Class 10.pdf");
    }

    @Test
    void emailFallsBackToTheBuiltInBodyWhenNothingIsBound() {
        service.sendEmails(List.of(new ResultNotificationService.Item(attempt("a1", "r@x.com", null, null), new byte[]{1}, VARS)),
                "as1", "inst", new ResultNotificationService.Templates(null, null));
        ArgumentCaptor<AttachmentNotificationDTO> dto = ArgumentCaptor.forClass(AttachmentNotificationDTO.class);
        verify(notifications).sendAttachmentEmailToUsers(dto.capture(), eq("inst"));
        assertThat(dto.getValue().getBody()).isNotBlank();
    }

    @Test
    void whatsAppSendsTheReportAsADocumentAndSkipsLearnersItCannotReach() {
        when(files.getPublicUrlForFileId("f1")).thenReturn("https://cdn/report_a1.pdf");
        when(notifications.sendWhatsAppTemplate(any(), any(), any(), any(), any(), any(), any(), any())).thenReturn(true);
        var templates = new ResultNotificationService.Templates(null,
                Map.of("name", "unlockx_result_letter", "setting_json", "{\"language_code\":\"en\"}"));
        int sent = service.sendWhatsApps(List.of(
                new ResultNotificationService.Item(attempt("a1", null, "919999999999", "f1"), null, VARS),
                new ResultNotificationService.Item(attempt("a2", null, null, "f2"), null, VARS),          // no phone
                new ResultNotificationService.Item(attempt("a3", null, "918888888888", null), null, VARS)), // no stored report
                "as1", "inst", templates);
        assertThat(sent).isEqualTo(1);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<UnifiedSendRequest.Recipient>> rs = ArgumentCaptor.forClass(List.class);
        verify(notifications).sendWhatsAppTemplate(eq("inst"), eq("unlockx_result_letter"), eq("en"), rs.capture(),
                eq("document"), eq("ASSESSMENT_REPORT"), eq("as1"), any());
        assertThat(rs.getValue()).hasSize(1);
        assertThat(rs.getValue().get(0).getVariables()).containsEntry("_headerUrl", "https://cdn/report_a1.pdf");
    }

    @Test
    void whatsAppFallsBackToTheProfilePhoneWhenTheRegistrationHasNone() {
        AuthService auth = mock(AuthService.class);
        ResultNotificationService withProfiles = new ResultNotificationService(adminCore, notifications, files, auth);
        when(files.getPublicUrlForFileId(any())).thenAnswer(inv -> "https://cdn/" + inv.getArgument(0) + ".pdf");
        when(notifications.sendWhatsAppTemplate(any(), any(), any(), any(), any(), any(), any(), any())).thenReturn(true);
        UserDTO profile = new UserDTO();
        profile.setId("u-a2");
        profile.setMobileNumber("917777777777");
        when(auth.getUsersByIds(List.of("u-a2", "u-a3"))).thenReturn(List.of(profile));
        var templates = new ResultNotificationService.Templates(null, Map.of("name", "result_report"));

        int sent = withProfiles.sendWhatsApps(List.of(
                new ResultNotificationService.Item(attempt("a1", null, "919999999999", "f1"), null, VARS), // own phone
                new ResultNotificationService.Item(attempt("a2", null, null, "f2"), null, VARS),           // profile phone
                new ResultNotificationService.Item(attempt("a3", null, "", "f3"), null, VARS)),            // no phone anywhere
                "as1", "inst", templates);

        assertThat(sent).isEqualTo(2);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<UnifiedSendRequest.Recipient>> rs = ArgumentCaptor.forClass(List.class);
        verify(notifications).sendWhatsAppTemplate(eq("inst"), eq("result_report"), eq("en"), rs.capture(),
                eq("document"), eq("ASSESSMENT_REPORT"), eq("as1"), any());
        assertThat(rs.getValue()).extracting(UnifiedSendRequest.Recipient::getPhone)
                .containsExactly("919999999999", "917777777777");
        verify(auth, times(1)).getUsersByIds(any());
    }

    @Test
    void noProfileLookupWhenEveryRegistrationHasAPhone() {
        AuthService auth = mock(AuthService.class);
        ResultNotificationService withProfiles = new ResultNotificationService(adminCore, notifications, files, auth);
        when(files.getPublicUrlForFileId("f1")).thenReturn("https://cdn/f1.pdf");
        when(notifications.sendWhatsAppTemplate(any(), any(), any(), any(), any(), any(), any(), any())).thenReturn(true);
        withProfiles.sendWhatsApps(List.of(new ResultNotificationService.Item(attempt("a1", null, "919999999999", "f1"), null, VARS)),
                "as1", "inst", new ResultNotificationService.Templates(null, Map.of("name", "result_report")));
        verifyNoInteractions(auth);
    }

    @Test
    void whatsAppSendsTheGivenDocumentAndFillsTheLearnerBasics() {
        when(files.getPublicUrlForFileId("checked-1")).thenReturn("https://cdn/checked-1.pdf");
        when(notifications.sendWhatsAppTemplate(any(), any(), any(), any(), any(), any(), any(), any())).thenReturn(true);
        StudentAttempt a = attempt("a1", null, "919999999999", null); // manual test: no stored report
        Assessment test = new Assessment();
        test.setName("ACC 12 | Chapter Test 08A");
        a.getRegistration().setAssessment(test);

        int sent = service.sendWhatsApps(List.of(new ResultNotificationService.Item(a, null, Map.of(), "checked-1")),
                "as1", "inst", new ResultNotificationService.Templates(null, Map.of("name", "result_report")));

        assertThat(sent).isEqualTo(1);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<UnifiedSendRequest.Recipient>> rs = ArgumentCaptor.forClass(List.class);
        verify(notifications).sendWhatsAppTemplate(any(), any(), any(), rs.capture(), any(), any(), any(), any());
        assertThat(rs.getValue().get(0).getVariables())
                .containsEntry("_headerUrl", "https://cdn/checked-1.pdf")
                .containsEntry("first_name", "Riya")
                .containsEntry("student_name", "Riya Verma")
                .containsEntry("assessment_name", "ACC 12 | Chapter Test 08A");
    }

    @Test
    void reportValuesAreNotOverwrittenByTheBasics() {
        when(files.getPublicUrlForFileId("f1")).thenReturn("https://cdn/f1.pdf");
        when(notifications.sendWhatsAppTemplate(any(), any(), any(), any(), any(), any(), any(), any())).thenReturn(true);
        service.sendWhatsApps(List.of(new ResultNotificationService.Item(attempt("a1", null, "919999999999", "f1"), null,
                        Map.of("first_name", "Riya V.", "assessment_name", "UnlockX - Class 10"))),
                "as1", "inst", new ResultNotificationService.Templates(null, Map.of("name", "result_report")));
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<UnifiedSendRequest.Recipient>> rs = ArgumentCaptor.forClass(List.class);
        verify(notifications).sendWhatsAppTemplate(any(), any(), any(), rs.capture(), any(), any(), any(), any());
        assertThat(rs.getValue().get(0).getVariables())
                .containsEntry("first_name", "Riya V.")
                .containsEntry("assessment_name", "UnlockX - Class 10");
    }

    // ── Parents ──

    private static Map<String, Object> parentRow(String userId, Map<String, Object>... contacts) {
        return Map.of("user_id", userId, "contacts", List.of(contacts));
    }

    private static Map<String, Object> contact(String relation, String name, String mobile, String email) {
        Map<String, Object> c = new java.util.HashMap<>();
        c.put("relation", relation);
        c.put("name", name);
        c.put("mobile", mobile);
        c.put("email", email);
        return c;
    }

    @SuppressWarnings("unchecked")
    @Test
    void parentsGetATextOnlyWhatsAppWithTheMarksUnderTheirOwnNames() {
        when(adminCore.getParentContacts(List.of("u-a1"))).thenReturn(List.of(parentRow("u-a1",
                contact("FATHER", "Rakesh", "919414000001", null),
                contact("MOTHER", "Sunita", "919999999999", null)))); // = learner's own number: skipped
        when(notifications.sendWhatsAppTemplate(any(), any(), any(), any(), any(), any(), any(), any())).thenReturn(true);
        var parents = new ResultNotificationService.Parents(null, Map.of("name", "result_parent",
                "setting_json", "{\"language_code\":\"en\",\"header_type\":\"NONE\"}"));

        int sent = service.sendToParents(List.of(new ResultNotificationService.Item(attempt("a1", null, "919999999999", null), null, VARS)),
                "as1", "inst", new ResultNotificationService.Templates(null, null, parents));

        assertThat(sent).isEqualTo(1);
        ArgumentCaptor<List<UnifiedSendRequest.Recipient>> rs = ArgumentCaptor.forClass(List.class);
        verify(notifications).sendWhatsAppTemplate(eq("inst"), eq("result_parent"), eq("en"), rs.capture(),
                isNull(), eq("ASSESSMENT_REPORT_PARENT"), eq("as1"), any());
        var vars = rs.getValue().get(0).getVariables();
        assertThat(rs.getValue().get(0).getPhone()).isEqualTo("919414000001");
        assertThat(vars).containsEntry("parent_name", "Rakesh").containsEntry("relation", "father")
                .containsEntry("student_name", "Riya Verma").containsEntry("test_name", "UnlockX - Class 10")
                .containsEntry("marks", "70").containsEntry("total_marks", "100").doesNotContainKey("_headerUrl");
    }

    @SuppressWarnings("unchecked")
    @Test
    void aDocumentParentTemplateCarriesTheSamePdfAndSkipsLearnersWithout() {
        when(adminCore.getParentContacts(any())).thenReturn(List.of(
                parentRow("u-a1", contact("FATHER", null, "919414000001", null)),
                parentRow("u-a2", contact("FATHER", null, "919414000002", null))));
        when(files.getPublicUrlForFileId("checked-1")).thenReturn("https://cdn/checked-1.pdf");
        when(notifications.sendWhatsAppTemplate(any(), any(), any(), any(), any(), any(), any(), any())).thenReturn(true);
        var parents = new ResultNotificationService.Parents(null, Map.of("name", "result_parent_doc",
                "setting_json", "{\"language_code\":\"en\",\"header_type\":\"DOCUMENT\"}"));

        int sent = service.sendToParents(List.of(
                        new ResultNotificationService.Item(attempt("a1", null, null, null), null, VARS, "checked-1"),
                        new ResultNotificationService.Item(attempt("a2", null, null, null), null, VARS)), // no PDF
                "as1", "inst", new ResultNotificationService.Templates(null, null, parents));

        assertThat(sent).isEqualTo(1);
        ArgumentCaptor<List<UnifiedSendRequest.Recipient>> rs = ArgumentCaptor.forClass(List.class);
        verify(notifications).sendWhatsAppTemplate(any(), any(), any(), rs.capture(), eq("document"), any(), any(), any());
        assertThat(rs.getValue()).hasSize(1);
        assertThat(rs.getValue().get(0).getVariables()).containsEntry("_headerUrl", "https://cdn/checked-1.pdf")
                .containsEntry("parent_name", "Parent");
    }

    @Test
    void parentsGetTheEmailWithThePdfButNotAtTheLearnersOwnAddress() {
        when(adminCore.getParentContacts(any())).thenReturn(List.of(parentRow("u-a1",
                contact("FATHER", "Rakesh", null, "rakesh@x.com"),
                contact("MOTHER", "Sunita", null, "R@X.COM"))));            // the learner's own address
        var parents = new ResultNotificationService.Parents(
                Map.of("content", "<p>Dear {{parent_name}}, {{student_name}} scored {{score}}</p>"), null);

        int sent = service.sendToParents(List.of(new ResultNotificationService.Item(attempt("a1", "r@x.com", null, null), new byte[]{1}, VARS)),
                "as1", "inst", new ResultNotificationService.Templates(null, null, parents));

        assertThat(sent).isEqualTo(1);
        ArgumentCaptor<AttachmentNotificationDTO> dto = ArgumentCaptor.forClass(AttachmentNotificationDTO.class);
        verify(notifications).sendAttachmentEmailToUsers(dto.capture(), eq("inst"));
        assertThat(dto.getValue().getSource()).isEqualTo("ASSESSMENT_REPORT_PARENT");
        assertThat(dto.getValue().getUsers()).hasSize(1);
        var user = dto.getValue().getUsers().get(0);
        assertThat(user.getChannelId()).isEqualTo("rakesh@x.com");
        assertThat(user.getPlaceholders()).containsEntry("parent_name", "Rakesh").containsEntry("score", "70");
        assertThat(user.getAttachments()).hasSize(1);
    }

    @Test
    void noParentTemplateMeansNoLookupAndNothingSent() {
        int sent = service.sendToParents(List.of(new ResultNotificationService.Item(attempt("a1", "r@x.com", "919999999999", "f1"), new byte[]{1}, VARS)),
                "as1", "inst", new ResultNotificationService.Templates(Map.of("content", "x"), Map.of("name", "learner")));
        assertThat(sent).isZero();
        verify(adminCore, never()).getParentContacts(any());
        verifyNoInteractions(notifications);
    }

    @Test
    void resolveLooksUpTheParentTemplatesToo() {
        when(adminCore.isParentResultNotificationEnabled("inst")).thenReturn(true);
        when(adminCore.resolveResultTemplate("inst", "as1", "WHATSAPP", "PARENT")).thenReturn(Map.of("name", "result_parent"));
        var t = service.resolve("inst", "as1");
        assertThat(t.parents()).isNotNull();
        assertThat(t.parents().hasAny()).isTrue();
        assertThat(ResultNotificationService.updated("Unit Test").parents()).isNull();
    }

    @Test
    void theInstitutesParentsSwitchOffLeavesTheParentsOut() {
        when(adminCore.isParentResultNotificationEnabled("inst")).thenReturn(false);
        when(adminCore.resolveResultTemplate("inst", "as1", "WHATSAPP", "PARENT")).thenReturn(Map.of("name", "result_parent"));
        var t = service.resolve("inst", "as1");
        assertThat(t.parents()).isNull();
        verify(adminCore, never()).resolveResultTemplate(anyString(), anyString(), anyString(), eq("PARENT"));
    }

    @Test
    void anAssessmentWithNotifyParentsUntickedLeavesTheParentsOut() {
        AssessmentNotificationMetadataRepository choices = mock(AssessmentNotificationMetadataRepository.class);
        when(choices.findParentReportOnRelease("as1")).thenReturn(java.util.Arrays.asList(Boolean.FALSE));
        service.setNotificationMetadata(choices);
        when(adminCore.isParentResultNotificationEnabled("inst")).thenReturn(true);
        when(adminCore.resolveResultTemplate("inst", "as1", "WHATSAPP", "PARENT")).thenReturn(Map.of("name", "result_parent"));

        assertThat(service.resolve("inst", "as1").parents()).isNull();
        verify(adminCore, never()).resolveResultTemplate(anyString(), anyString(), anyString(), eq("PARENT"));
    }

    @Test
    void anAssessmentThatNeverChoseFollowsTheInstitute() {
        AssessmentNotificationMetadataRepository choices = mock(AssessmentNotificationMetadataRepository.class);
        when(choices.findParentReportOnRelease("as1")).thenReturn(java.util.Arrays.asList((Boolean) null));
        service.setNotificationMetadata(choices);
        when(adminCore.isParentResultNotificationEnabled("inst")).thenReturn(true);
        when(adminCore.resolveResultTemplate("inst", "as1", "WHATSAPP", "PARENT")).thenReturn(Map.of("name", "result_parent"));

        assertThat(service.resolve("inst", "as1").parents().hasAny()).isTrue();
    }

    @Test
    void aTickedAssessmentStillNeedsTheInstitutesSwitch() {
        AssessmentNotificationMetadataRepository choices = mock(AssessmentNotificationMetadataRepository.class);
        when(choices.findParentReportOnRelease("as1")).thenReturn(List.of(Boolean.TRUE));
        service.setNotificationMetadata(choices);
        when(adminCore.isParentResultNotificationEnabled("inst")).thenReturn(false);

        assertThat(service.resolve("inst", "as1").parents()).isNull();
    }

    @Test
    void aFailedChoiceReadFollowsTheInstitute() {
        AssessmentNotificationMetadataRepository choices = mock(AssessmentNotificationMetadataRepository.class);
        when(choices.findParentReportOnRelease("as1")).thenThrow(new RuntimeException("db down"));
        service.setNotificationMetadata(choices);
        when(adminCore.isParentResultNotificationEnabled("inst")).thenReturn(true);
        when(adminCore.resolveResultTemplate("inst", "as1", "EMAIL", "PARENT")).thenReturn(Map.of("content", "Hi"));

        assertThat(service.resolve("inst", "as1").parents().hasAny()).isTrue();
    }

    @Test
    void noWhatsAppTemplateMeansNoWhatsApp() {
        int sent = service.sendWhatsApps(List.of(new ResultNotificationService.Item(attempt("a1", null, "919999999999", "f1"), null, VARS)),
                "as1", "inst", new ResultNotificationService.Templates(null, null));
        assertThat(sent).isZero();
        verifyNoInteractions(notifications);
    }
}
