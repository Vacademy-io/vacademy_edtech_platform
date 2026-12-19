package vacademy.io.admin_core_service.features.class_start.service;

import org.junit.jupiter.api.Test;
import vacademy.io.common.exceptions.VacademyException;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ClassStartServiceTest {

    private static final LocalDate WED = LocalDate.of(2026, 12, 16);
    private static final LocalDate NEXT_THU = LocalDate.of(2026, 12, 24);

    private static Object[] batchRow(String userId, String batch) {
        return new Object[] {"map-" + userId, userId, null, "Name", null, null, null, batch};
    }

    @Test
    void dateMustBeTodayOrLaterWithinAYear() {
        assertDoesNotThrow(() -> ClassStartService.validateDate(WED, WED));
        assertDoesNotThrow(() -> ClassStartService.validateDate(NEXT_THU, WED));
        assertThrows(VacademyException.class, () -> ClassStartService.validateDate(null, WED));
        assertThrows(VacademyException.class, () -> ClassStartService.validateDate(WED.minusDays(1), WED));
        assertThrows(VacademyException.class, () -> ClassStartService.validateDate(WED.plusDays(366), WED));
    }

    @Test
    void remindersSkipClassesBeforeTheFirstDayOnly() {
        Map<String, LocalDate> starts = Map.of(ClassStartService.key("new", "thu-fri"), NEXT_THU);
        List<Object[]> rows = new ArrayList<>(List.of(batchRow("new", "thu-fri"), batchRow("old", "thu-fri"),
                batchRow("new", "other"), new Object[] {"new", "Name", null, null, null}));

        List<Object[]> thisWeek = new ArrayList<>(rows);
        ClassStartService.removeNotStarted(thisWeek, starts, LocalDate.of(2026, 12, 17));
        assertEquals(3, thisWeek.size(), "only the new learner's own batch row goes");

        List<Object[]> firstDay = new ArrayList<>(rows);
        ClassStartService.removeNotStarted(firstDay, starts, NEXT_THU);
        assertEquals(4, firstDay.size(), "the first day itself counts");
    }
}
