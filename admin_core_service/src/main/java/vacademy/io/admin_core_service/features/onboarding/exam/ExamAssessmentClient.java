package vacademy.io.admin_core_service.features.onboarding.exam;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.core.internal_api_wrapper.InternalClientUtils;

import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** assessment_service's internal routes an exam step needs. Every failure is thrown to the caller. */
@Component
@RequiredArgsConstructor
public class ExamAssessmentClient {

    private static final String REGISTRATION = "/assessment-service/internal/assessment-registration";

    private final InternalClientUtils internalClientUtils;
    private final ObjectMapper objectMapper;

    @Value("${assessment.server.baseurl:http://localhost:8074}")
    private String baseUrl;

    @Value("${spring.application.name:admin_core_service}")
    private String clientName;

    record Registered(String name, Date opensAt, Date closesAt) {
    }

    /** Best marks over finished, released attempts; held = finished but not released or still being marked. */
    record Score(Double marks, Double max, Double percent, long finals, long held) {
        static final Score NONE = new Score(null, null, null, 0, 0);
    }

    Registered register(String instituteId, String assessmentId, UserDTO person, String stepInstanceId) throws Exception {
        JsonNode node = post(REGISTRATION + "/register-learner", body(instituteId, assessmentId, person.getId(), person, stepInstanceId));
        return new Registered(node.path("assessmentName").asText(null), date(node.path("opensAt")), date(node.path("closesAt")));
    }

    void grantAttempt(String instituteId, String assessmentId, String userId) {
        internalClientUtils.makeHmacRequest(clientName, "POST", baseUrl, REGISTRATION + "/grant-attempt",
                body(instituteId, assessmentId, userId, null, null));
    }

    /** By user id; somebody who has not finished an attempt is missing from the answer. */
    Map<String, Score> scores(String assessmentId, List<String> userIds) throws Exception {
        JsonNode rows = post("/assessment-service/internal/certificate/v1/learner-scores",
                Map.of("user_ids", userIds, "assessment_ids", List.of(assessmentId)));
        Map<String, Score> out = new HashMap<>();
        rows.forEach(r -> out.put(r.path("user_id").asText(), new Score(number(r.path("best_marks")), number(r.path("max_marks")),
                number(r.path("best_percent")), r.path("final_attempts").asLong(), r.path("held_attempts").asLong())));
        return out;
    }

    private JsonNode post(String route, Object body) throws Exception {
        String answer = internalClientUtils.makeHmacRequest(clientName, "POST", baseUrl, route, body).getBody();
        return objectMapper.readTree(answer == null ? "{}" : answer);
    }

    private static Map<String, Object> body(String instituteId, String assessmentId, String userId, UserDTO person, String sourceId) {
        Map<String, Object> body = new HashMap<>();
        body.put("instituteId", instituteId);
        body.put("assessmentId", assessmentId);
        body.put("userId", userId);
        body.put("sourceId", sourceId);
        if (person != null) {
            body.put("username", person.getUsername());
            body.put("fullName", person.getFullName());
            body.put("email", person.getEmail());
            body.put("phone", person.getMobileNumber());
        }
        return body;
    }

    private static Double number(JsonNode node) {
        return node.isNumber() ? node.doubleValue() : null;
    }

    private Date date(JsonNode node) {
        return node.isMissingNode() || node.isNull() ? null : objectMapper.convertValue(node, Date.class);
    }
}
