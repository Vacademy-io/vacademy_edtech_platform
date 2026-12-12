package vacademy.io.notification_service.features.send.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import vacademy.io.notification_service.features.send.dto.UnifiedSendRequest;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Each learner's variables match what the admin app's bulk email puts on a recipient
 * (bulkEmailService.createStudentPlaceholders over the enrichment record).
 */
class LearnerEmailVariablesTest {

    private final ObjectMapper mapper = new ObjectMapper();

    private JsonNode row(String json) throws Exception {
        return mapper.readTree(json);
    }

    private static UnifiedSendRequest.LearnerRecipients learners(Map<String, String> shared) {
        return UnifiedSendRequest.LearnerRecipients.builder()
                .sharedVariables(shared)
                .studentLinkBase("https://admin.example.com")
                .datePattern("dd/MM/yyyy")
                .timeZone("Asia/Kolkata")
                .build();
    }

    @Test
    void fillsTheLearnersOwnFieldsOverTheSharedOnes() throws Exception {
        Map<String, String> shared = Map.of(
                "institute_name", "Test Institute",
                "current_date", "30/11/2026",
                "attendance_percentage", "0",
                // Blank-learner values the app computed: the learner's own must replace them.
                "name", "", "email", "", "username", "", "enrollment_number", "",
                "student_unique_link", "https://admin.example.com/student/login?ref=undefined");

        Map<String, String> vars = LearnerEmailVariables.variables(row("""
                {"user_id":"u-1","full_name":"Asha Rani Verma","email":"asha@example.com",
                 "mobile_number":"919800000000","username":"asha.v",
                 "created_at":"2025-01-04T20:00:00.000+00:00","institute_enrollment_number":"EN-7"}
                """), learners(shared));

        assertThat(vars)
                .containsEntry("institute_name", "Test Institute")
                .containsEntry("current_date", "30/11/2026")
                .containsEntry("attendance_percentage", "0")
                .containsEntry("user_id", "u-1")
                .containsEntry("full_name", "Asha Rani Verma")
                .containsEntry("name", "Asha Rani Verma")
                .containsEntry("student_name", "Asha Rani Verma")
                .containsEntry("first_name", "Asha")
                .containsEntry("last_name", "Rani Verma")
                .containsEntry("email", "asha@example.com")
                .containsEntry("student_email", "asha@example.com")
                .containsEntry("mobile_number", "919800000000")
                .containsEntry("student_phone", "919800000000")
                .containsEntry("student_id", "u-1")
                .containsEntry("username", "asha.v")
                .containsEntry("created_at", "2025-01-04T20:00:00.000+00:00")
                // The app reads institute_enrollment_id, which learner-list rows do not have.
                .containsEntry("enrollment_number", "u-1")
                // 20:00 UTC is already the 5th in India.
                .containsEntry("registration_date", "05/01/2025")
                .containsEntry("student_unique_link", "https://admin.example.com/student/login?ref=u-1");
    }

    @Test
    void usernameFallsBackToEmailAndMissingFieldsStayOut() throws Exception {
        Map<String, String> vars = LearnerEmailVariables.variables(row("""
                {"user_id":"u-2","full_name":null,"email":"b@example.com","username":null,"created_at":null}
                """), learners(Map.of()));

        assertThat(vars)
                .containsEntry("username", "b@example.com")
                .containsEntry("name", "")
                .containsEntry("first_name", "")
                .containsEntry("last_name", "")
                .containsEntry("mobile_number", "")
                .containsEntry("registration_date", "")
                .doesNotContainKeys("full_name", "created_at");
    }

    @Test
    void aMessageWithoutVariablesGetsOnlyNameAndEmail() throws Exception {
        UnifiedSendRequest.LearnerRecipients minimal = learners(Map.of("institute_name", "X"));
        minimal.setMinimalVariables(true);

        assertThat(LearnerEmailVariables.variables(row("""
                {"user_id":"u-3","full_name":"","email":"c@example.com"}
                """), minimal)).containsExactlyInAnyOrderEntriesOf(Map.of(
                "name", "Student", "student_name", "Student",
                "email", "c@example.com", "student_email", "c@example.com"));
    }

    @Test
    void registrationDateFallsBackLikeTheBrowser() {
        assertThat(LearnerEmailVariables.localDate("2025-03-09T10:00:00.000+00:00", null, null)).isEqualTo("9/3/2025");
        assertThat(LearnerEmailVariables.localDate("2025-03-09T10:00:00Z", "M/d/yyyy", "America/New_York"))
                .isEqualTo("3/9/2025");
        assertThat(LearnerEmailVariables.localDate("not a date", "d/M/yyyy", "UTC")).isEqualTo("Invalid Date");
    }

    @Test
    void aLearnerWithNoRowGetsNoAddressSoTheSendCountsThemFailed() {
        UnifiedSendRequest.Recipient recipient = LearnerEmailVariables.recipient("gone", null, learners(Map.of()));
        assertThat(recipient.getEmail()).isNull();
        assertThat(recipient.getUserId()).isEqualTo("gone");
    }
}
