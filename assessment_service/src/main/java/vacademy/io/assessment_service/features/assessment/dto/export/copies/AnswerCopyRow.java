package vacademy.io.assessment_service.features.assessment.dto.export.copies;

/** Native-query projection behind the answer-copies list. */
public interface AnswerCopyRow {
    String getAttemptId();

    String getStudentName();

    String getUsername();

    String getEmail();

    /** The attempt JSON, only when it mentions a fileId; null otherwise (keeps big online attempts off the wire). */
    String getAttemptData();

    String getEvaluatedFileId();
}
