package vacademy.io.admin_core_service.features.institute_learner.dto.student_list_dto;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * "Select all", step two: the list's rows for some of the ids step one returned. The filter is the
 * one the list used: its institute and batches scope which learners may come back, and its batches
 * pick the batch shown on each row.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class StudentsByUserIdsRequest {
    private StudentListFilter filter;
    private List<String> userIds;
}
