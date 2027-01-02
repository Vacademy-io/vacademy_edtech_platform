package vacademy.io.admin_core_service.features.learner_reports.service;

import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.institute_learner.entity.Student;
import vacademy.io.admin_core_service.features.notification.entity.NotificationSetting;

import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class AutoLearnerReportRecipientsTest {

    private static Student student() {
        Student s = new Student();
        s.setEmail("kid@x.com");
        s.setMobileNumber("9000000001");
        s.setParentsEmail("mum@x.com");
        return s;
    }

    private static NotificationSetting row(String type, String channels, boolean weekly) {
        NotificationSetting n = new NotificationSetting();
        n.setType(type);
        n.setCommaSeparatedCommunicationTypes(channels);
        n.setWeekly(weekly);
        n.setDaily(false);
        n.setMonthly(false);
        return n;
    }

    private static Map<String, NotificationSetting> rows(NotificationSetting... settings) {
        Map<String, NotificationSetting> out = new HashMap<>();
        for (NotificationSetting s : settings) out.put(s.getType(), s);
        return out;
    }

    @Test
    void learnerCopyGoesToTheLearnerAndParentCopyToTheParent() {
        var plan = AutoLearnerReportService.planFor("weekly", rows(
                row(AutoLearnerReportService.LEARNER_REPORT, "EMAIL", true),
                row(AutoLearnerReportService.LEARNER_REPORT_PARENT, "EMAIL", true)), false, student());
        assertThat(plan.toLearner().emails()).containsExactly("kid@x.com");
        assertThat(plan.toParent().emails()).containsExactly("mum@x.com");
    }

    @Test
    void addressesTypedForTheLearnerWinOverTheProfile() {
        NotificationSetting own = row(AutoLearnerReportService.LEARNER_REPORT, "EMAIL", true);
        own.setCommaSeparatedEmailIds("a@x.com, b@x.com");
        var plan = AutoLearnerReportService.planFor("weekly", rows(own), true, student());
        assertThat(plan.toLearner().emails()).containsExactly("a@x.com", "b@x.com");
    }

    @Test
    void onlyTheTickedFrequencyAndChannelsAreSent() {
        var plan = AutoLearnerReportService.planFor("daily", rows(
                row(AutoLearnerReportService.LEARNER_REPORT, "EMAIL,WHATSAPP", true)), false, student());
        assertThat(plan.toLearner().wanted()).isFalse();

        plan = AutoLearnerReportService.planFor("weekly", rows(
                row(AutoLearnerReportService.LEARNER_REPORT, "WHATSAPP", true)), false, student());
        assertThat(plan.toLearner().email()).isFalse();
        assertThat(plan.toLearner().whatsApp()).isTrue();
        assertThat(plan.toLearner().phones()).containsExactly("9000000001");
        assertThat(plan.toParent()).isNull();
    }
}
