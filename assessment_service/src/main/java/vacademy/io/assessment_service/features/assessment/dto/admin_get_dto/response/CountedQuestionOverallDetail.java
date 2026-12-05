package vacademy.io.assessment_service.features.assessment.dto.admin_get_dto.response;

import lombok.Builder;
import lombok.Value;

import java.util.Date;

/** The per-status breakdown of an attempt with the extra answers of "any N of M" taken out. */
@Value
@Builder
public class CountedQuestionOverallDetail implements ParticipantsQuestionOverallDetailDto {
    String attemptId;
    String userId;
    Long completionTimeInSeconds;
    Double achievedMarks;
    Date startTime;
    Date submitTime;
    String subjectId;
    Double percentile;
    Integer correctAttempt;
    Integer wrongAttempt;
    Integer partialCorrectAttempt;
    Integer skippedCount;
    Double totalCorrectMarks;
    Double totalIncorrectMarks;
    Double totalPartialMarks;
    Integer rank;
}
