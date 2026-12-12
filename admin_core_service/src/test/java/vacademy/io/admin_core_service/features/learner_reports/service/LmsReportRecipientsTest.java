package vacademy.io.admin_core_service.features.learner_reports.service;

import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.learner_reports.dto.report_notification.LmsReportNotificationDetailsDTO.InstituteData.NotificationSetting;
import vacademy.io.admin_core_service.features.learner_reports.dto.report_notification.LmsReportNotificationDetailsDTO.InstituteData.PackageSessionData.StudentData;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class LmsReportRecipientsTest {

    private static final String LEARNER = "LEARNER_PROGRESS_REPORT";
    private static final String PARENT = "LEARNER_PROGRESS_REPORT_FOR_PARENT";

    private static StudentData student(String email, String parentEmail, NotificationSetting... settings) {
        StudentData s = new StudentData();
        s.setEmail(email);
        s.setParentEmail(parentEmail);
        s.setNotificationSettings(List.of(settings));
        return s;
    }

    private static NotificationSetting setting(String type, String emails) {
        NotificationSetting n = new NotificationSetting();
        n.setType(type);
        n.setCommaSeparatedEmailIds(emails);
        return n;
    }

    @Test
    void learnerCopyGoesToTheLearnerAndParentCopyToTheParent() {
        StudentData s = student("kid@x.com", "mum@x.com");
        assertThat(LmsReportNotificationSchedulerService.recipientEmails(s, false)).containsExactly("kid@x.com");
        assertThat(LmsReportNotificationSchedulerService.recipientEmails(s, true)).containsExactly("mum@x.com");
    }

    @Test
    void addressesTypedInTheReportSettingsWinOverTheProfile() {
        StudentData s = student("kid@x.com", "mum@x.com", setting(LEARNER, "a@x.com, b@x.com"));
        assertThat(LmsReportNotificationSchedulerService.recipientEmails(s, false)).containsExactly("a@x.com", "b@x.com");
        assertThat(LmsReportNotificationSchedulerService.recipientEmails(s, true)).containsExactly("mum@x.com");
    }

    @Test
    void aLearnerWithNoParentEmailStillGetsTheirOwnReport() {
        StudentData s = student("kid@x.com", null);
        assertThat(LmsReportNotificationSchedulerService.hasRecipient(Set.of(LEARNER), s)).isTrue();
        assertThat(LmsReportNotificationSchedulerService.hasRecipient(Set.of(PARENT), s)).isFalse();
    }
}
