package vacademy.io.admin_core_service.features.live_session.autoextend;

import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.live_session.autoextend.WeeklyClassPlanner.ClassDate;
import vacademy.io.admin_core_service.features.live_session.autoextend.WeeklyClassPlanner.NewDate;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class WeeklyClassPlannerTest {

    private static final LocalDate TODAY = LocalDate.parse("2027-01-01");
    private static final LocalTime SEVEN = LocalTime.of(19, 0);

    private static ClassDate date(String day, LocalTime start, String date, boolean live, boolean moved) {
        return new ClassDate(day + date, day, start, LocalDate.parse(date), live, moved);
    }

    private static ClassDate live(String day, String date) {
        return date(day, SEVEN, date, true, false);
    }

    private static ClassDate deleted(String day, String date) {
        return date(day, SEVEN, date, false, false);
    }

    private static List<String> plan(String until, Set<LocalDate> holidays, ClassDate... dates) {
        return WeeklyClassPlanner.plan(List.of(dates), TODAY, LocalDate.parse(until), holidays).stream()
                .map(NewDate::date).map(LocalDate::toString).toList();
    }

    private static List<String> plan(String until, ClassDate... dates) {
        return plan(until, Set.of(), dates);
    }

    @Test
    void addsEachWeekUpToTheHorizonAsACopyOfTheLastDate() {
        List<NewDate> out = WeeklyClassPlanner.plan(
                List.of(live("monday", "2027-01-04"), live("monday", "2027-01-11")),
                TODAY, LocalDate.parse("2027-01-25"), Set.of());
        assertThat(out).containsExactly(
                new NewDate("monday2027-01-11", LocalDate.parse("2027-01-18"), 7),
                new NewDate("monday2027-01-11", LocalDate.parse("2027-01-25"), 14));
    }

    @Test
    void leavesAClassAloneWhenItAlreadyReachesTheHorizonOrHasEnded() {
        assertThat(plan("2027-01-14", live("monday", "2027-01-04"), live("monday", "2027-01-11"))).isEmpty();
        assertThat(plan("2027-07-01", live("monday", "2026-12-21"), live("monday", "2026-12-28"))).isEmpty();
    }

    @Test
    void skipsHolidaysWithoutStoppingThere() {
        assertThat(plan("2027-01-25", Set.of(LocalDate.parse("2027-01-18")),
                live("monday", "2027-01-04"), live("monday", "2027-01-11"))).containsExactly("2027-01-25");
    }

    @Test
    void neverBringsBackDeletedClasses() {
        // One cancelled date stays cancelled and the class goes on.
        assertThat(plan("2027-01-25", live("monday", "2027-01-04"), live("monday", "2027-01-11"),
                deleted("monday", "2027-01-18"))).containsExactly("2027-01-25");
        // "This and following" deleted: the slot has ended.
        assertThat(plan("2027-02-28", live("monday", "2027-01-04"), live("monday", "2027-01-11"),
                deleted("monday", "2027-01-18"), deleted("monday", "2027-01-25"))).isEmpty();
        // A gap in the middle is not filled.
        assertThat(plan("2027-01-25", live("monday", "2027-01-04"), deleted("monday", "2027-01-11"),
                live("monday", "2027-01-18"))).containsExactly("2027-01-25");
    }

    @Test
    void followsOnlyTheSlotsThatAreStillRunning() {
        List<ClassDate> dates = new ArrayList<>(List.of(
                live("monday", "2027-01-04"), live("monday", "2027-01-11"),
                live("friday", "2027-02-05"), live("friday", "2027-02-12"),
                // An extra class on a Wednesday.
                live("wednesday", "2027-02-10")));
        assertThat(WeeklyClassPlanner.plan(dates, TODAY, LocalDate.parse("2027-02-20"), Set.of()))
                .extracting(d -> d.date().toString()).containsExactly("2027-02-19");
    }

    @Test
    void keepsBothSlotsOfATwiceAWeekClassAndTwoTimesOnOneDay() {
        assertThat(plan("2027-01-15", live("monday", "2027-01-04"), live("monday", "2026-12-28"),
                live("wednesday", "2027-01-06"), live("wednesday", "2026-12-30"),
                date("monday", LocalTime.of(21, 0), "2026-12-28", true, false),
                date("monday", LocalTime.of(21, 0), "2027-01-04", true, false)))
                .containsExactlyInAnyOrder("2027-01-11", "2027-01-11", "2027-01-13");
    }

    @Test
    void doesNotRepeatAClassThatWasMovedToAnotherDay() {
        assertThat(plan("2027-01-25", live("monday", "2027-01-04"), live("monday", "2027-01-11"),
                date("thursday", SEVEN, "2027-01-21", true, true))).containsExactly("2027-01-25");
    }
}
