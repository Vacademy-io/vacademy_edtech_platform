package vacademy.io.notification_service.config;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import vacademy.io.notification_service.features.notification_log.entity.NotificationLog;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MessageHistoryInstituteFilterTest {

    private static final String PROP = "security.message-history.institute-filter.mode";

    @AfterEach
    void reset() {
        System.clearProperty(PROP);
    }

    private static NotificationLog row(String id, String institute) {
        NotificationLog n = new NotificationLog();
        n.setId(id);
        n.setInstituteId(institute);
        return n;
    }

    private final List<NotificationLog> rows = List.of(row("a", "inst-1"), row("b", "inst-2"), row("c", null));

    @Test
    void logModeKeepsEveryRow() {
        System.setProperty(PROP, "log");
        assertEquals(3, MessageHistoryInstituteFilter.filter("r", rows, "inst-1").size());
        assertFalse(MessageHistoryInstituteFilter.hideSingle("r", row("b", "inst-2"), "inst-1"));
    }

    @Test
    void enforceDropsOtherInstitutesButKeepsUnattributedRows() {
        System.setProperty(PROP, "enforce");
        List<NotificationLog> kept = MessageHistoryInstituteFilter.filter("r", rows, "inst-1");
        assertEquals(List.of("a", "c"), kept.stream().map(NotificationLog::getId).toList());
        assertTrue(MessageHistoryInstituteFilter.hideSingle("r", row("b", "inst-2"), "inst-1"));
        assertFalse(MessageHistoryInstituteFilter.hideSingle("r", row("a", "inst-1"), "inst-1"));
    }

    @Test
    void noRestrictionMeansNoFiltering() {
        System.setProperty(PROP, "enforce");
        assertEquals(3, MessageHistoryInstituteFilter.filter("r", rows, null).size());
    }
}
