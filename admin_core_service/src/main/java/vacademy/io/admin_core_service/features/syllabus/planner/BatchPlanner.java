package vacademy.io.admin_core_service.features.syllabus.planner;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.*;

/**
 * Lays a syllabus on one batch's calendar. Pure: no database, no clock. Every date is
 * calculated from the inputs, so the same inputs always give the same plan.
 *
 * <p>Pacing by WEEKS: week 1 starts on the start date and each later week starts 7 days after the
 * one before. A week is skipped when every class day the batch has that week is a holiday or a
 * break. Lowest units take their length in teaching weeks, in order. Portion k of n is due at the
 * end of teaching week ceil(k × length ÷ n) of its unit.
 *
 * <p>Pacing by CLASSES: the batch's scheduled classes from the start date, minus holidays and
 * breaks, are the slots. Units take their length in classes. When the classes run out, the rest
 * stays unplanned and {@link Result#missingClasses()} says how many are missing.
 *
 * <p>Pins: a unit's start can be fixed; it starts at the first slot on or after the pin (never
 * earlier than where the plan already is), and later units flow from it.
 */
public final class BatchPlanner {

    /** Safety cap: a calendar where every day is off must not loop forever. */
    static final int MAX_WEEKS = 1500;

    public enum Pacing { WEEKS, CLASSES }

    /**
     * A lowest unit, in syllabus order. {@code ancestorIds} runs from the top-level unit down to the
     * parent (empty for a top-level lowest unit).
     */
    public record Leaf(String unitId, int length, List<String> portionIds, List<String> ancestorIds) {
        public Leaf {
            length = Math.max(1, length);
            portionIds = portionIds == null ? List.of() : List.copyOf(portionIds);
            ancestorIds = ancestorIds == null ? List.of() : List.copyOf(ancestorIds);
        }
    }

    /**
     * @param offDays    holidays and batch-break days
     * @param classDays  week days the batch has classes (WEEKS); empty means every day
     * @param classDates the batch's scheduled class dates, one entry per class (CLASSES)
     * @param pins       unit id → pinned start date
     */
    public record Input(Pacing pacing, LocalDate start, LocalDate end, List<Leaf> leaves, Set<LocalDate> offDays,
                        Set<DayOfWeek> classDays, List<LocalDate> classDates, Map<String, LocalDate> pins) {
        public Input {
            Objects.requireNonNull(pacing, "pacing");
            Objects.requireNonNull(start, "start");
            leaves = leaves == null ? List.of() : leaves;
            offDays = offDays == null ? Set.of() : offDays;
            classDays = classDays == null ? Set.of() : classDays;
            classDates = classDates == null ? List.of() : classDates;
            pins = pins == null ? Map.of() : pins;
        }
    }

    /**
     * A planned stretch. {@code first}/{@code last} are 1-based teaching-week numbers (WEEKS) or class
     * numbers (CLASSES); null dates mean the stretch could not be planned (not enough classes).
     */
    public record Span(LocalDate start, LocalDate end, Integer first, Integer last) {}

    public record Result(Map<String, Span> units, Map<String, LocalDate> portionDue, Map<String, Integer> portionSlot,
                         LocalDate lastDate, int spareWeeks, int missingClasses, boolean pastEnd, int slotsUsed) {}

    private BatchPlanner() {}

    public static Result plan(Input in) {
        Slots slots = in.pacing() == Pacing.WEEKS ? new WeekSlots(in) : new ClassSlots(in);
        Map<String, Span> units = new LinkedHashMap<>();
        Map<String, LocalDate> due = new LinkedHashMap<>();
        Map<String, Integer> dueSlot = new LinkedHashMap<>();
        Set<String> started = new HashSet<>();
        int cursor = 0;      // index of the next free slot
        int missing = 0;
        LocalDate last = null;

        for (Leaf leaf : in.leaves()) {
            LocalDate pin = pinFor(leaf, in.pins(), started);
            started.add(leaf.unitId());
            started.addAll(leaf.ancestorIds());
            if (pin != null) {
                cursor = Math.max(cursor, slots.firstOnOrAfter(pin));
            }
            int first = cursor;
            int lastIdx = cursor + leaf.length() - 1;
            cursor += leaf.length();
            Span span;
            if (!slots.has(first)) {
                missing += leaf.length();
                span = new Span(null, null, null, null);
            } else {
                int planned = Math.min(lastIdx, slots.size(lastIdx) - 1);
                missing += lastIdx - planned;
                span = new Span(slots.start(first), slots.end(planned), first + 1, planned + 1);
                if (last == null || slots.end(planned).isAfter(last)) last = slots.end(planned);
            }
            units.put(leaf.unitId(), span);

            int n = leaf.portionIds().size();
            for (int k = 1; k <= n; k++) {
                int idx = first + (int) Math.ceil((double) k * leaf.length() / n) - 1;
                String portion = leaf.portionIds().get(k - 1);
                if (slots.has(idx)) {
                    due.put(portion, slots.end(idx));
                    dueSlot.put(portion, idx + 1);
                } else {
                    due.put(portion, null);
                    dueSlot.put(portion, null);
                }
            }
            for (String ancestor : leaf.ancestorIds()) {
                units.merge(ancestor, span, BatchPlanner::widen);
            }
        }

        int spare = 0;
        boolean pastEnd = false;
        if (in.end() != null) {
            pastEnd = last != null && last.isAfter(in.end());
            if (in.pacing() == Pacing.WEEKS && !pastEnd) {
                for (int i = cursor; slots.has(i) && !slots.end(i).isAfter(in.end()); i++) spare++;
            }
        }
        if (in.pacing() == Pacing.WEEKS) missing = 0; // weeks never run out
        return new Result(units, due, dueSlot, last, spare, missing, pastEnd, cursor);
    }

    /** A pin on the leaf itself, or on an ancestor the leaf is the first lowest unit of. */
    private static LocalDate pinFor(Leaf leaf, Map<String, LocalDate> pins, Set<String> started) {
        LocalDate pin = pins.get(leaf.unitId());
        for (String ancestor : leaf.ancestorIds()) {
            if (!started.contains(ancestor)) {
                LocalDate p = pins.get(ancestor);
                if (p != null && (pin == null || p.isAfter(pin))) pin = p;
            }
        }
        return pin;
    }

    private static Span widen(Span a, Span b) {
        if (a.start() == null) return b.start() == null ? a : new Span(b.start(), b.end(), b.first(), b.last());
        if (b.start() == null) return a;
        return new Span(a.start().isBefore(b.start()) ? a.start() : b.start(),
                a.end().isAfter(b.end()) ? a.end() : b.end(),
                Math.min(a.first(), b.first()), Math.max(a.last(), b.last()));
    }

    /** The teaching week a date falls in (1-based), or the next teaching week if it falls in a skipped one. */
    public static Integer teachingWeekOf(Input in, LocalDate date) {
        if (in.pacing() != Pacing.WEEKS || date.isBefore(in.start())) return null;
        WeekSlots weeks = new WeekSlots(in);
        int idx = weeks.firstOnOrAfter(date);
        return weeks.has(idx) ? idx + 1 : null;
    }

    private interface Slots {
        boolean has(int i);

        /** How many slots exist, looking at least as far as {@code i}. */
        int size(int i);

        LocalDate start(int i);

        LocalDate end(int i);

        /** The first slot whose end is on or after {@code date}. */
        int firstOnOrAfter(LocalDate date);
    }

    /** Teaching weeks, generated as far as asked. */
    private static final class WeekSlots implements Slots {
        private final Input in;
        private final List<LocalDate> starts = new ArrayList<>();
        private int calendarWeek = 0;

        WeekSlots(Input in) {
            this.in = in;
        }

        private boolean fill(int i) {
            while (starts.size() <= i && calendarWeek < MAX_WEEKS) {
                LocalDate ws = in.start().plusWeeks(calendarWeek++);
                if (teaches(ws)) starts.add(ws);
            }
            return starts.size() > i;
        }

        private boolean teaches(LocalDate ws) {
            for (int d = 0; d < 7; d++) {
                LocalDate day = ws.plusDays(d);
                boolean classDay = in.classDays().isEmpty() || in.classDays().contains(day.getDayOfWeek());
                if (classDay && !in.offDays().contains(day)) return true;
            }
            return false;
        }

        public boolean has(int i) {
            return i >= 0 && fill(i);
        }

        public int size(int i) {
            fill(i);
            return starts.size();
        }

        public LocalDate start(int i) {
            fill(i);
            return starts.get(i);
        }

        public LocalDate end(int i) {
            return start(i).plusDays(6);
        }

        public int firstOnOrAfter(LocalDate date) {
            int i = 0;
            while (has(i) && end(i).isBefore(date)) i++;
            return i;
        }
    }

    /** Scheduled classes from the start date, minus off days. */
    private static final class ClassSlots implements Slots {
        private final List<LocalDate> dates;

        ClassSlots(Input in) {
            dates = in.classDates().stream()
                    .filter(d -> !d.isBefore(in.start()) && !in.offDays().contains(d))
                    .sorted().toList();
        }

        public boolean has(int i) {
            return i >= 0 && i < dates.size();
        }

        public int size(int i) {
            return dates.size();
        }

        public LocalDate start(int i) {
            return dates.get(i);
        }

        public LocalDate end(int i) {
            return dates.get(i);
        }

        public int firstOnOrAfter(LocalDate date) {
            int i = 0;
            while (i < dates.size() && dates.get(i).isBefore(date)) i++;
            return i;
        }
    }
}
