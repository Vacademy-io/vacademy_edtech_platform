package vacademy.io.admin_core_service.features.elective.dto;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;

import java.util.List;
import java.util.Map;

public final class ElectiveDTOs {

    private ElectiveDTOs() {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record Subject(String id, String name) {
    }

    /** takers: how many students chose each subject of the group. */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record Group(String id, String name, int chooseCount, List<String> subjectIds, Map<String, Long> takers) {
    }

    /** A batch's subjects and the elective groups made from them. */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record Batch(String batchId, String batchName, List<Subject> subjects, List<Group> groups) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record SaveGroup(String id, String batchId, String name, Integer chooseCount, List<String> subjectIds) {
    }

    /** One student in one batch: the groups to choose from, and what they chose (subject ids). */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record Choice(String batchId, String batchName, List<Subject> subjects, List<Group> groups, List<String> chosen) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record SaveChoice(String batchId, String userId, List<String> subjectIds) {
    }
}
