package vacademy.io.admin_core_service.features.syllabus.service;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.LocalDate;
import java.util.List;

/** Request and response shapes of the syllabus API (snake_case on the wire). */
public final class SyllabusDtos {

    private SyllabusDtos() {}

    // ---- syllabus

    public record PortionNode(String id, String text, @JsonProperty("taught_batches") int taughtBatches) {}

    public record UnitNode(String id, String title, Integer length, List<UnitNode> children, List<PortionNode> portions) {}

    public record SyllabusView(String id, @JsonProperty("package_id") String packageId,
                               @JsonProperty("level_id") String levelId, String name, String pacing,
                               @JsonProperty("coverage_mode") String coverageMode, List<String> labels,
                               @JsonProperty("alert_depth") String alertDepth, List<UnitNode> units) {}

    public record CreateRequest(@JsonProperty("package_id") String packageId, @JsonProperty("level_id") String levelId,
                                String name, String pacing, @JsonProperty("coverage_mode") String coverageMode,
                                List<String> labels, @JsonProperty("alert_depth") String alertDepth) {}

    public record PortionInput(String id, String text) {}

    public record UnitInput(String id, String title, Integer length, List<UnitInput> children,
                            List<PortionInput> portions) {}

    public record SaveRequest(String name, String pacing, @JsonProperty("coverage_mode") String coverageMode,
                              List<String> labels, @JsonProperty("alert_depth") String alertDepth,
                              List<UnitInput> units) {}

    public record ImportRow(String level, String path, String length, String portion) {}

    public record ImportRequest(String name, String pacing, @JsonProperty("coverage_mode") String coverageMode,
                                List<String> labels, List<ImportRow> rows) {}

    /** {@code row} is the sheet row number (header is row 1); 0 for a problem that is not one row's. */
    public record RowError(int row, String message) {}

    public record LevelSummary(@JsonProperty("level_id") String levelId, @JsonProperty("level_name") String levelName,
                               int units, @JsonProperty("lowest_units") int lowestUnits, int portions,
                               @JsonProperty("total_length") int totalLength,
                               @JsonProperty("replaces_existing") boolean replacesExisting) {}

    public record ImportResult(@JsonProperty("dry_run") boolean dryRun, List<LevelSummary> levels,
                               List<RowError> errors, @JsonProperty("created_ids") List<String> createdIds) {}

    // ---- batch plan

    public record PlanRequest(@JsonProperty("package_session_id") String packageSessionId,
                              @JsonProperty("start_date") LocalDate startDate, @JsonProperty("end_date") LocalDate endDate,
                              @JsonProperty("week_offset") Integer weekOffset) {}

    public record PinRequest(@JsonProperty("package_session_id") String packageSessionId,
                             @JsonProperty("unit_id") String unitId, LocalDate date) {}

    public record BreakRequest(@JsonProperty("package_session_id") String packageSessionId,
                               @JsonProperty("from_date") LocalDate fromDate, @JsonProperty("to_date") LocalDate toDate,
                               String reason) {}

    public record StartDateRow(String batch, @JsonProperty("start_date") String startDate,
                               @JsonProperty("end_date") String endDate, @JsonProperty("week_offset") String weekOffset) {}

    public record StartDatesRequest(@JsonProperty("package_id") String packageId, List<StartDateRow> rows) {}

    public record StartDatesResult(@JsonProperty("dry_run") boolean dryRun, int creates, int updates,
                                   List<RowError> errors,
                                   List<StartDatePreview> rows) {}

    public record StartDatePreview(int row, @JsonProperty("package_session_id") String packageSessionId,
                                   @JsonProperty("batch_name") String batchName,
                                   @JsonProperty("start_date") LocalDate startDate,
                                   @JsonProperty("end_date") LocalDate endDate, @JsonProperty("week_offset") int weekOffset,
                                   String action) {}

    public record TaughtRequest(@JsonProperty("package_session_id") String packageSessionId,
                                @JsonProperty("session_schedule_id") String sessionScheduleId,
                                @JsonProperty("taught_on") LocalDate taughtOn,
                                @JsonProperty("portion_ids") List<String> portionIds, String note) {}

    public record UntaughtRequest(@JsonProperty("package_session_id") String packageSessionId,
                                  @JsonProperty("portion_ids") List<String> portionIds) {}

    // ---------------------------------------------------------------- phase 2: students

    public record LearnerMarksRequest(@JsonProperty("package_session_id") String packageSessionId,
                                      @JsonProperty("session_schedule_id") String sessionScheduleId,
                                      @JsonProperty("portion_ids") List<String> portionIds,
                                      @JsonProperty("done_user_ids") List<String> doneUserIds,
                                      @JsonProperty("not_done_user_ids") List<String> notDoneUserIds) {}

    public record ClearMarksRequest(@JsonProperty("package_session_id") String packageSessionId,
                                    @JsonProperty("user_ids") List<String> userIds,
                                    @JsonProperty("portion_ids") List<String> portionIds) {}

    public record ClassBatchSave(@JsonProperty("package_session_id") String packageSessionId,
                                 @JsonProperty("portion_ids") List<String> portionIds,
                                 @JsonProperty("done_user_ids") List<String> doneUserIds,
                                 @JsonProperty("not_done_user_ids") List<String> notDoneUserIds) {}

    public record ClassSaveRequest(@JsonProperty("session_schedule_id") String sessionScheduleId, String note,
                                   List<ClassBatchSave> batches) {}

    public record ReturnCheckRequest(@JsonProperty("package_session_id") String packageSessionId, String id,
                                     String outcome, String note) {}
}
