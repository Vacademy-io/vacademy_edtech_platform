package vacademy.io.admin_core_service.features.department.dto;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;

import java.util.List;

/**
 * A department with its academic side: the courses in it and, when it collects its own fees, the centre
 * it does so as. centreId null = it only organises, or follows the department it is part of.
 */
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record AcademicDepartmentDTO(String id, String name, String code, String parentId, List<String> courseIds,
                                    String centreId, String centreName) {

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record Save(String name, String code, String parentId, List<String> courseIds, String centreId) {
    }
}
