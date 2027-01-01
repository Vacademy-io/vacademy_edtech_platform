package vacademy.io.admin_core_service.features.live_session.autoextend;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Works out which dates a running weekly class still needs. Only adds after the last date of a slot
 * (one weekday at one time); it never fills a gap, because a gap is a class somebody cancelled.
 */
final class WeeklyClassPlanner {

    /** A slot that stops this long before the class's last date was changed or ended on purpose. */
    private static final int SLOT_STILL_RUNNING_DAYS = 14;
    /** One deleted date after the end is a cancelled class; more mean "this and following" was deleted. */
    private static final int DELETED_DATES_THAT_END_A_SLOT = 2;

    private WeeklyClassPlanner() {
    }

    /** One date of the class. {@code moved}: this date alone was rescheduled. */
    record ClassDate(String id, String day, LocalTime start, LocalDate date, boolean live, boolean moved) {
    }

    /** A date to create, as a copy of {@code templateId}, {@code daysAfter} days later. */
    record NewDate(String templateId, LocalDate date, int daysAfter) {
    }

    private record Slot(String day, LocalTime start) {
    }

    static List<NewDate> plan(Collection<ClassDate> dates, LocalDate today, LocalDate until, Set<LocalDate> holidays) {
        LocalDate lastOfClass = null;
        Set<LocalDate> weeksWithMovedClass = new TreeSet<>();
        Map<Slot, List<ClassDate>> slots = new LinkedHashMap<>();
        for (ClassDate d : dates) {
            if (d.live() && (lastOfClass == null || d.date().isAfter(lastOfClass))) {
                lastOfClass = d.date();
            }
            if (d.moved()) {
                if (d.live()) weeksWithMovedClass.add(weekOf(d.date()));
            } else if (d.day() != null && d.start() != null) {
                slots.computeIfAbsent(new Slot(d.day().toLowerCase(), d.start()), k -> new ArrayList<>()).add(d);
            }
        }
        List<NewDate> out = new ArrayList<>();
        if (lastOfClass == null || lastOfClass.isBefore(today)) {
            return out;
        }
        for (List<ClassDate> slot : slots.values()) {
            List<ClassDate> live = slot.stream().filter(ClassDate::live)
                    .sorted(Comparator.comparing(ClassDate::date)).toList();
            // A single date is an extra class, not a weekly one.
            if (live.size() < 2) continue;
            ClassDate last = live.get(live.size() - 1);
            if (last.date().isBefore(today)
                    || last.date().isBefore(lastOfClass.minusDays(SLOT_STILL_RUNNING_DAYS))) {
                continue;
            }
            Set<LocalDate> deletedAfter = new TreeSet<>();
            for (ClassDate d : slot) {
                if (!d.live() && d.date().isAfter(last.date())) deletedAfter.add(d.date());
            }
            if (deletedAfter.size() >= DELETED_DATES_THAT_END_A_SLOT) continue;

            for (LocalDate next = last.date().plusWeeks(1); !next.isAfter(until); next = next.plusWeeks(1)) {
                if (holidays.contains(next) || deletedAfter.contains(next)
                        || weeksWithMovedClass.contains(weekOf(next))) {
                    continue;
                }
                out.add(new NewDate(last.id(), next, (int) (next.toEpochDay() - last.date().toEpochDay())));
            }
        }
        return out;
    }

    private static LocalDate weekOf(LocalDate date) {
        return date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
    }
}
