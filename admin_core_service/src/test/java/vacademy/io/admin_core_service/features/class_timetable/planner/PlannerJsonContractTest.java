package vacademy.io.admin_core_service.features.class_timetable.planner;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.class_timetable.planner.PlannerDtos.PlanInput;
import vacademy.io.admin_core_service.features.class_timetable.planner.PlannerDtos.PlanResult;

import static org.assertj.core.api.Assertions.assertThat;

/** The admin page sends and reads these exact shapes (services/class-planner.ts). */
class PlannerJsonContractTest {

    private final ObjectMapper json = new ObjectMapper().registerModule(new JavaTimeModule());

    /** What the page sends: blank limits as null, a teacher with no subjects, one lock, no rooms. */
    static final String PAGE_INPUT = """
            {"days":["MONDAY","TUESDAY"],
             "periods":[{"start":"09:00","end":"10:00"},{"start":"10:00","end":"11:00"}],
             "batches":[{"batchId":"b1","name":"XI JEE","size":null,"needs":[
                 {"subject":"Physics","perWeek":3,"teacherIds":[]},
                 {"subject":"Maths","perWeek":1,"teacherIds":["t2"]}]}],
             "teachers":[
                 {"userId":"t1","name":"Kuldeep","subjects":["Physics"],"maxPerWeek":null,"maxPerDay":null,
                  "unavailable":[{"day":1,"period":1}]},
                 {"userId":"t2","name":"Asha","subjects":[],"maxPerWeek":4,"maxPerDay":null,"unavailable":[]}],
             "rooms":[],
             "locks":[{"batchId":"b1","subject":"Physics","teacherId":"t1","roomId":null,"day":0,"period":0,
                       "locked":true}],
             "seconds":2}
            """;

    @Test
    void readsWhatThePageSendsAndAnswersInItsShape() throws Exception {
        PlanInput input = json.readValue(PAGE_INPUT, PlanInput.class);
        PlanResult result = new PlannerSolver().solve(input);
        JsonNode out = json.readTree(json.writeValueAsString(result));

        assertThat(out.get("complete").asBoolean()).isTrue();
        assertThat(out.get("placements")).hasSize(4);
        JsonNode first = out.get("placements").get(0);
        assertThat(first.fieldNames()).toIterable()
                .containsExactlyInAnyOrder("batchId", "subject", "teacherId", "roomId", "day", "period", "locked");
        assertThat(out.get("placements")).anySatisfy(p -> {
            assertThat(p.get("locked").asBoolean()).isTrue();
            assertThat(p.get("day").asInt()).isZero();
            assertThat(p.get("period").asInt()).isZero();
        });
        // Kuldeep is not free on Tuesday's second period.
        assertThat(out.get("placements")).noneSatisfy(p -> {
            assertThat(p.get("teacherId").asText()).isEqualTo("t1");
            assertThat(p.get("day").asInt()).isEqualTo(1);
            assertThat(p.get("period").asInt()).isEqualTo(1);
        });
        assertThat(out.fieldNames()).toIterable()
                .contains("complete", "placements", "leftOut", "broken", "quality", "check", "millis");
        assertThat(out.get("check").fieldNames()).toIterable()
                .containsExactlyInAnyOrder("fits", "problems", "subjects", "batches");
        assertThat(out.get("check").get("subjects").get(0).fieldNames()).toIterable()
                .containsExactlyInAnyOrder("subject", "needed", "available", "teachers");
    }

    /** Branches as the page sends them: on a batch, and on a room (null = any batch may use it). */
    @Test
    void readsBranchesAndNamesTheBranchInAProblem() throws Exception {
        String page = """
                {"days":["MONDAY"],"periods":[{"start":"09:00","end":"10:00"}],
                 "batches":[
                     {"batchId":"k","name":"Kota","size":null,"branch":"inst","needs":[
                         {"subject":"Physics","perWeek":1,"teacherIds":[]}]},
                     {"batchId":"j","name":"Jaipur","size":null,"branch":"jaipur","needs":[
                         {"subject":"Maths","perWeek":1,"teacherIds":[]}]}],
                 "teachers":[
                     {"userId":"t1","name":"A","subjects":["Physics"],"maxPerWeek":null,"maxPerDay":null,"unavailable":[]},
                     {"userId":"t2","name":"B","subjects":["Maths"],"maxPerWeek":null,"maxPerDay":null,"unavailable":[]}],
                 "rooms":[{"roomId":"r1","name":"Kota 101","capacity":70,"branch":"inst"},
                          {"roomId":"r2","name":"Old room","capacity":null,"branch":null}],
                 "locks":[],"seconds":2}
                """;
        PlanInput input = json.readValue(page, PlanInput.class);
        assertThat(input.rooms().get(0).branch()).isEqualTo("inst");
        assertThat(input.rooms().get(1).branch()).isNull();
        assertThat(input.batches().get(1).branch()).isEqualTo("jaipur");

        PlanResult result = new PlannerSolver().solve(input);
        assertThat(result.complete()).isTrue();
        assertThat(result.placements()).anySatisfy(p -> {
            assertThat(p.batchId()).isEqualTo("j");
            assertThat(p.roomId()).isEqualTo("r2");
        });

        // Without the shared room, Jaipur has no room: the problem names its branch.
        String noShared = page.replaceAll(",\\s*\\{\"roomId\":\"r2\"[^}]*}", "");
        assertThat(noShared).doesNotContain("Old room");
        JsonNode check = json.readTree(json.writeValueAsString(
                new PlannerSolver().check(json.readValue(noShared, PlanInput.class))));
        assertThat(check.get("problems")).anySatisfy(p -> {
            assertThat(p.get("kind").asText()).isEqualTo("NO_ROOM_AT_BRANCH");
            assertThat(p.get("batchId").asText()).isEqualTo("j");
            assertThat(p.get("branchId").asText()).isEqualTo("jaipur");
        });
    }
}
