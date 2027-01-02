package vacademy.io.admin_core_service.features.learner_tracking.entity;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.NoArgsConstructor;
import vacademy.io.admin_core_service.features.learner_tracking.dto.AssignmentQuestionAnswerDTO;
import vacademy.io.admin_core_service.features.learner_tracking.dto.AssignmentSlideActivityLogDTO;

import java.sql.Timestamp;
import java.util.List;

@Entity
@AllArgsConstructor
@NoArgsConstructor
public class AssignmentSlideTracked {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Id
    private String id;

    private String commaSeparatedFileIds;

    private Double marks;

    private String feedback;

    @Column(name = "checked_file_id")
    private String checkedFileId;

    @Column(name = "late_submission", nullable = false)
    private Boolean lateSubmission;

    /** The learner's typed answers to the assignment's questions, as a JSON list. */
    @Column(name = "answers_json", columnDefinition = "TEXT")
    private String answersJson;

    @ManyToOne
    @JoinColumn(name = "activity_id", nullable = false)
    private ActivityLog activityLog;

    @Column(name = "created_at", insertable = false, updatable = false)
    private Timestamp createdAt;

    @Column(name = "updated_at", insertable = false, updatable = false)
    private Timestamp updatedAt;

    public AssignmentSlideTracked(AssignmentSlideActivityLogDTO assignmentSlideActivityLogDTO, ActivityLog activityLog) {
        this.id = assignmentSlideActivityLogDTO.getId();
        this.commaSeparatedFileIds = assignmentSlideActivityLogDTO.getCommaSeparatedFileIds();
        this.marks = assignmentSlideActivityLogDTO.getMarks();
        this.lateSubmission = Boolean.TRUE.equals(assignmentSlideActivityLogDTO.getLateSubmission());
        this.answersJson = writeAnswers(assignmentSlideActivityLogDTO.getAnswers());
        this.activityLog = activityLog;
    }

    public AssignmentSlideActivityLogDTO toAssignmentSlideActivityLog() {
        AssignmentSlideActivityLogDTO activityLogDTO = new AssignmentSlideActivityLogDTO();
        activityLogDTO.setId(id);
        activityLogDTO.setCommaSeparatedFileIds(commaSeparatedFileIds);
        activityLogDTO.setDateSubmitted(activityLog.getCreatedAt());
        activityLogDTO.setMarks(marks);
        activityLogDTO.setFeedback(feedback);
        activityLogDTO.setCheckedFileId(checkedFileId);
        activityLogDTO.setLateSubmission(lateSubmission);
        activityLogDTO.setAnswers(readAnswers(answersJson));
        return activityLogDTO;
    }

    /** The typed answers, or an empty list when there are none. */
    public List<AssignmentQuestionAnswerDTO> getAnswers() {
        List<AssignmentQuestionAnswerDTO> answers = readAnswers(answersJson);
        return answers == null ? List.of() : answers;
    }

    static String writeAnswers(List<AssignmentQuestionAnswerDTO> answers) {
        if (answers == null || answers.isEmpty()) {
            return null;
        }
        try {
            return JSON.writeValueAsString(answers);
        } catch (Exception e) {
            throw new IllegalStateException("Could not store the assignment answers", e);
        }
    }

    static List<AssignmentQuestionAnswerDTO> readAnswers(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return JSON.readValue(json, new TypeReference<List<AssignmentQuestionAnswerDTO>>() {
            });
        } catch (Exception e) {
            // A row that cannot be read shows no answers rather than failing the whole list.
            return null;
        }
    }

    public String getId() { return id; }
    public ActivityLog getActivityLog() { return activityLog; }
    public Timestamp getCreatedAt() { return createdAt; }
    public void setMarks(Double marks) { this.marks = marks; }
    public void setFeedback(String feedback) { this.feedback = feedback; }
    public void setCheckedFileId(String checkedFileId) { this.checkedFileId = checkedFileId; }

}
