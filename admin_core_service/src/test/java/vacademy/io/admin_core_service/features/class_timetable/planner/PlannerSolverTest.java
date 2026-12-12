package vacademy.io.admin_core_service.features.class_timetable.planner;

import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.class_timetable.planner.PlannerDtos.*;

import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Trial on a week shaped like Career Point's Kota branch (from their sheet: Physics split between two teachers,
 * XI/XII JEE and NEET). Every answer is checked here directly, not through the solver's own scoring.
 */
class PlannerSolverTest {

    private final PlannerSolver solver = new PlannerSolver();

    static final List<String> DAYS = List.of("MONDAY", "TUESDAY", "WEDNESDAY", "THURSDAY", "FRIDAY", "SATURDAY");
    static final List<Period> PERIODS = IntStream.range(0, 7)
            .mapToObj(i -> new Period(String.format("%02d:00", 9 + i), String.format("%02d:00", 10 + i))).toList();

    static SubjectNeed need(String s, int n, String... teachers) {
        return new SubjectNeed(s, n, List.of(teachers));
    }

    static TeacherInput teacher(String id, String subject, int max, SlotRef... off) {
        return new TeacherInput(id, id, List.of(subject), max, 0, List.of(off));
    }

    static List<SlotRef> wholeDay(int day) {
        return IntStream.range(0, 7).mapToObj(p -> new SlotRef(day, p)).toList();
    }

    static PlanInput kota(int physicsMax, List<Placement> locks, int seconds) {
        List<BatchInput> batches = List.of(
                new BatchInput("xi-jee", "XI JEE", 60, "Kota",
                        List.of(need("Physics", 10), need("Chemistry", 10), need("Maths", 10))),
                new BatchInput("xii-jee", "XII JEE", 60, "Kota",
                        List.of(need("Physics", 10), need("Chemistry", 10), need("Maths", 10))),
                new BatchInput("xi-neet", "XI NEET", 80, "Kota",
                        List.of(need("Physics", 10), need("Chemistry", 10), need("Biology", 12))),
                new BatchInput("xii-neet", "XII NEET", 80, "Kota",
                        List.of(need("Physics", 8), need("Chemistry", 10), need("Biology", 12))));
        List<TeacherInput> teachers = new ArrayList<>(List.of(
                teacher("kuldeep", "Physics", physicsMax),
                new TeacherInput("kamal", "kamal", List.of("Physics"), physicsMax, 4, wholeDay(5)),
                teacher("chem-a", "Chemistry", 22), teacher("chem-b", "Chemistry", 22),
                teacher("maths", "Maths", 22),
                teacher("bio-a", "Biology", 24), teacher("bio-b", "Biology", 24)));
        List<RoomInput> rooms = List.of(new RoomInput("r1", "Room 1", 60), new RoomInput("r2", "Room 2", 60),
                new RoomInput("r3", "Hall 3", 90), new RoomInput("r4", "Hall 4", 90));
        return new PlanInput(DAYS, PERIODS, batches, teachers, rooms, locks, seconds);
    }

    /** Checks every hard rule from the placements alone. */
    static void assertNoRuleBroken(PlanInput in, PlanResult r) {
        Map<String, TeacherInput> teachers = in.teachers().stream()
                .collect(Collectors.toMap(TeacherInput::userId, t -> t));
        Map<String, RoomInput> rooms = in.rooms().stream().collect(Collectors.toMap(RoomInput::roomId, x -> x));
        Map<String, BatchInput> batches = in.batches().stream()
                .collect(Collectors.toMap(BatchInput::batchId, x -> x));
        Set<String> seen = new HashSet<>();
        Map<String, Integer> week = new HashMap<>();
        Map<String, Integer> day = new HashMap<>();
        for (Placement p : r.placements()) {
            String at = p.day() + "/" + p.period();
            assertThat(seen.add("t" + p.teacherId() + at)).as("teacher clash %s", p).isTrue();
            assertThat(seen.add("b" + p.batchId() + at)).as("batch clash %s", p).isTrue();
            assertThat(p.roomId()).as("room set %s", p).isNotNull();
            assertThat(seen.add("r" + p.roomId() + at)).as("room clash %s", p).isTrue();
            assertThat(batches.get(p.batchId()).size()).isLessThanOrEqualTo(rooms.get(p.roomId()).capacity());
            String roomBranch = rooms.get(p.roomId()).branch();
            if (roomBranch != null && batches.get(p.batchId()).branch() != null) {
                assertThat(roomBranch).as("room at the batch's branch %s", p)
                        .isEqualTo(batches.get(p.batchId()).branch());
            }
            TeacherInput t = teachers.get(p.teacherId());
            assertThat(t.subjects()).as("teacher knows subject %s", p).contains(p.subject());
            assertThat(t.unavailable()).as("teacher free %s", p).doesNotContain(new SlotRef(p.day(), p.period()));
            week.merge(t.userId(), 1, Integer::sum);
            day.merge(t.userId() + "/" + p.day(), 1, Integer::sum);
        }
        week.forEach((id, n) -> assertThat(n).isLessThanOrEqualTo(teachers.get(id).maxPerWeek()));
        day.forEach((k, n) -> {
            TeacherInput t = teachers.get(k.split("/")[0]);
            if (t.maxPerDay() != null && t.maxPerDay() > 0) {
                assertThat(n).isLessThanOrEqualTo(t.maxPerDay());
            }
        });
        assertThat(r.broken()).isEmpty();
    }

    @Test
    void careerPointKotaWeekFitsWithNoClash() {
        PlanInput in = kota(20, List.of(), 20);
        PlanResult r = solver.solve(in);
        System.out.printf("kota: complete=%s placed=%d leftOut=%s quality=%s %dms%n", r.complete(),
                r.placements().size(), r.leftOut(), r.quality(), r.millis());
        assertThat(r.check().fits()).isTrue();
        assertThat(r.complete()).isTrue();
        assertThat(r.placements()).hasSize(122);
        assertNoRuleBroken(in, r);
        // Each batch gets exactly what it asked for.
        Map<String, Long> got = r.placements().stream()
                .collect(Collectors.groupingBy(p -> p.batchId() + "/" + p.subject(), Collectors.counting()));
        assertThat(got).containsEntry("xi-neet/Biology", 12L).containsEntry("xii-neet/Physics", 8L);
    }

    @Test
    void tooFewPhysicsTeachersIsSaidUpFrontAndLeftOutNotClashed() {
        PlanInput in = kota(15, List.of(), 6);
        CheckResult check = solver.check(in);
        assertThat(check.fits()).isFalse();
        assertThat(check.problems()).anySatisfy(p -> {
            assertThat(p.kind()).isEqualTo(ProblemKind.SUBJECT_SHORT);
            assertThat(p.subject()).isEqualTo("Physics");
            assertThat(p.needed()).isEqualTo(38);
            assertThat(p.available()).isEqualTo(30);
        });
        PlanResult r = solver.solve(in);
        assertThat(r.complete()).isFalse();
        int physicsLeft = r.leftOut().stream().filter(l -> l.subject().equals("Physics"))
                .mapToInt(LeftOut::count).sum();
        assertThat(physicsLeft).isEqualTo(8);
        assertNoRuleBroken(in, r);
    }

    @Test
    void lockedPeriodsStayWhereStaffPutThem() {
        Placement lock = new Placement("xi-jee", "Physics", "kuldeep", "r1", 0, 0, true);
        Placement lock2 = new Placement("xii-neet", "Biology", "bio-a", "r3", 2, 6, true);
        PlanInput in = kota(20, List.of(lock, lock2), 8);
        PlanResult r = solver.solve(in);
        assertThat(r.placements()).contains(lock, lock2);
        assertNoRuleBroken(in, r);
    }

    @Test
    void aLockThatCannotBeUsedIsReported() {
        Placement wrongTeacher = new Placement("xi-jee", "Physics", "bio-a", null, 0, 0, true);
        PlanResult r = solver.solve(kota(20, List.of(wrongTeacher), 4));
        assertThat(r.complete()).isFalse();
        assertThat(r.check().problems()).anyMatch(p -> p.kind() == ProblemKind.LOCK_UNUSABLE);
    }

    @Test
    void aSubjectNobodyTeachesIsReportedAndLeftOut() {
        PlanInput base = kota(20, List.of(), 4);
        List<BatchInput> batches = new ArrayList<>(base.batches());
        BatchInput xi = batches.get(0);
        List<SubjectNeed> needs = new ArrayList<>(xi.needs());
        needs.add(need("Hindi", 2));
        batches.set(0, new BatchInput(xi.batchId(), xi.name(), xi.size(), xi.branch(), needs));
        PlanInput in = new PlanInput(DAYS, PERIODS, batches, base.teachers(), base.rooms(), List.of(), 4);
        assertThat(solver.check(in).problems()).anyMatch(p -> p.kind() == ProblemKind.NO_TEACHER
                && p.subject().equals("Hindi"));
        PlanResult r = solver.solve(in);
        assertThat(r.leftOut()).contains(new LeftOut("xi-jee", "Hindi", 2));
        assertNoRuleBroken(in, r);
    }

    @Test
    void threeBranchesSharingTeachers() {
        // 12 batches over 3 branches; Physics and Maths teachers travel between branches.
        List<BatchInput> batches = new ArrayList<>();
        for (String branch : List.of("Kota", "Jaipur", "Bhopal")) {
            for (String b : List.of("XI JEE", "XII JEE", "XI NEET", "XII NEET")) {
                boolean jee = b.contains("JEE");
                batches.add(new BatchInput(branch + "-" + b, branch + " " + b, 50, branch, List.of(
                        need("Physics", 8), need("Chemistry", 8), need(jee ? "Maths" : "Biology", 10))));
            }
        }
        List<TeacherInput> teachers = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            teachers.add(teacher("phy" + i, "Physics", 22));
            teachers.add(teacher("chem" + i, "Chemistry", 22));
        }
        for (int i = 0; i < 3; i++) {
            teachers.add(teacher("maths" + i, "Maths", 22));
            teachers.add(teacher("bio" + i, "Biology", 22));
        }
        List<RoomInput> rooms = new ArrayList<>();
        for (String branch : List.of("Kota", "Jaipur", "Bhopal")) {
            for (int i = 0; i < 4; i++) {
                rooms.add(new RoomInput(branch + "-room" + i, branch + " room " + i, 60, branch));
            }
        }
        PlanInput in = new PlanInput(DAYS, PERIODS, batches, teachers, rooms, List.of(), 25);
        PlanResult r = solver.solve(in);
        System.out.printf("3 branches: complete=%s placed=%d leftOut=%s quality=%s %dms%n", r.complete(),
                r.placements().size(), r.leftOut(), r.quality(), r.millis());
        assertThat(r.complete()).isTrue();
        assertThat(r.placements()).hasSize(12 * 26);
        assertNoRuleBroken(in, r);
    }

    static PlanInput twoBranches(List<RoomInput> rooms, List<Placement> locks) {
        List<BatchInput> batches = List.of(
                new BatchInput("kota-xi", "Kota XI", 50, "kota", List.of(need("Physics", 6), need("Maths", 6))),
                new BatchInput("jaipur-xi", "Jaipur XI", 50, "jaipur", List.of(need("Physics", 6), need("Maths", 6))));
        List<TeacherInput> teachers = List.of(teacher("phy", "Physics", 20), teacher("maths", "Maths", 20));
        return new PlanInput(DAYS, PERIODS, batches, teachers, rooms, locks, 4);
    }

    @Test
    void aBatchIsOnlyGivenRoomsAtItsBranchOrSharedOnes() {
        List<RoomInput> rooms = List.of(new RoomInput("k1", "Kota 1", 60, "kota"),
                new RoomInput("j1", "Jaipur 1", 60, "jaipur"), new RoomInput("any", "Shared", 60, null));
        PlanInput in = twoBranches(rooms, List.of());
        PlanResult r = solver.solve(in);
        assertThat(r.complete()).isTrue();
        assertNoRuleBroken(in, r);
        assertThat(r.placements()).noneMatch(p -> p.batchId().equals("kota-xi") && p.roomId().equals("j1"));
        assertThat(r.placements()).noneMatch(p -> p.batchId().equals("jaipur-xi") && p.roomId().equals("k1"));
    }

    @Test
    void aBranchWithNoRoomIsSaidUpFront() {
        CheckResult check = solver.check(twoBranches(List.of(new RoomInput("k1", "Kota 1", 60, "kota"),
                new RoomInput("k2", "Kota 2", 60, "kota")), List.of()));
        assertThat(check.problems()).anyMatch(p -> p.kind() == ProblemKind.NO_ROOM_AT_BRANCH
                && p.batchId().equals("jaipur-xi") && "jaipur".equals(p.branchId()));
        assertThat(check.problems()).noneMatch(p -> "kota-xi".equals(p.batchId()));
    }

    @Test
    void tooFewRoomsAtOneBranchIsSaidUpFront() {
        // Jaipur needs 12 periods; its one room is free only 2 periods a day for 6 days... so give it 1 room and
        // ask for more than a week holds.
        List<BatchInput> batches = List.of(
                new BatchInput("j-a", "Jaipur A", 50, "jaipur", List.of(need("Physics", 22), need("Maths", 22))),
                new BatchInput("j-b", "Jaipur B", 50, "jaipur", List.of(need("Physics", 2))));
        PlanInput in = new PlanInput(DAYS, PERIODS, batches,
                List.of(teacher("phy", "Physics", 42), teacher("maths", "Maths", 42)),
                List.of(new RoomInput("j1", "Jaipur 1", 60, "jaipur"), new RoomInput("k1", "Kota 1", 60, "kota")),
                List.of(), 4);
        assertThat(solver.check(in).problems()).anyMatch(p -> p.kind() == ProblemKind.ROOMS_SHORT_AT_BRANCH
                && "jaipur".equals(p.branchId()) && p.needed() == 46 && p.available() == 42);
    }

    @Test
    void aLockInAnotherBranchsRoomIsReportedNotKept() {
        List<RoomInput> rooms = List.of(new RoomInput("k1", "Kota 1", 60, "kota"),
                new RoomInput("j1", "Jaipur 1", 60, "jaipur"));
        Placement wrongRoom = new Placement("kota-xi", "Physics", "phy", "j1", 0, 0, true);
        PlanInput in = twoBranches(rooms, List.of(wrongRoom));
        PlanResult r = solver.solve(in);
        assertThat(r.check().problems()).anyMatch(p -> p.kind() == ProblemKind.LOCK_UNUSABLE);
        // A dropped lock keeps the plan from counting as complete, so staff see it; every period is still placed.
        assertThat(r.complete()).isFalse();
        assertThat(r.leftOut()).isEmpty();
        assertThat(r.placements()).hasSize(24);
        assertNoRuleBroken(in, r);
    }

    @Test
    void roomsWithoutBranchesBehaveAsBefore() {
        PlanInput in = twoBranches(List.of(new RoomInput("a", "A", 60), new RoomInput("b", "B", 60)), List.of());
        assertThat(solver.check(in).problems()).isEmpty();
        PlanResult r = solver.solve(in);
        assertThat(r.complete()).isTrue();
        assertNoRuleBroken(in, r);
    }
}
