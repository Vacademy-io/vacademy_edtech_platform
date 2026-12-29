package vacademy.io.admin_core_service.features.live_session.util;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.live_session.entity.LiveSession;
import vacademy.io.admin_core_service.features.live_session.entity.SessionSchedule;
import vacademy.io.admin_core_service.features.live_session.repository.LiveSessionRepository;
import vacademy.io.admin_core_service.features.live_session.repository.SessionScheduleRepository;

import java.sql.Time;
import java.time.LocalDate;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class SharedClassRoomTest {

    private static final LocalDate DAY = LocalDate.of(2026, 12, 30);

    private final SessionScheduleRepository schedules = mock(SessionScheduleRepository.class);
    private final LiveSessionRepository sessions = mock(LiveSessionRepository.class);
    private SessionSchedule host;
    private LiveSession hostClass;

    @BeforeEach
    void setUp() {
        host = date("host", DAY, "20:30", "21:30");
        host.setSessionId("host-class");
        host.setProviderMeetingId("room-of-host");
        hostClass = new LiveSession();
        hostClass.setId("host-class");
        hostClass.setStatus("LIVE");
        hostClass.setLinkType("bbb");
        when(schedules.findById("host")).thenReturn(Optional.of(host));
        when(sessions.findById("host-class")).thenReturn(Optional.of(hostClass));
    }

    private static SessionSchedule date(String id, LocalDate day, String start, String end) {
        SessionSchedule s = new SessionSchedule();
        s.setId(id);
        s.setSessionId("own-class");
        s.setStatus("LIVE");
        s.setMeetingDate(java.sql.Date.valueOf(day));
        s.setStartTime(Time.valueOf(start + ":00"));
        s.setLastEntryTime(end == null ? null : Time.valueOf(end + ":00"));
        return s;
    }

    private SessionSchedule moved() {
        SessionSchedule s = date("moved", DAY, "20:30", "21:30");
        s.setSharedRoomScheduleId("host");
        return s;
    }

    @Test
    @DisplayName("a date without a link keeps its own room and nothing is looked up")
    void noLinkNoLookup() {
        SessionSchedule own = date("own", DAY, "20:30", "21:30");
        assertThat(SharedClassRoom.roomOf(own, schedules, sessions)).isSameAs(own);
        verifyNoInteractions(schedules, sessions);
    }

    @Test
    @DisplayName("a moved date uses the room of the class at the same time")
    void usesTheHostRoom() {
        assertThat(SharedClassRoom.roomOf(moved(), schedules, sessions)).isSameAs(host);
    }

    @Test
    @DisplayName("an overlapping time is enough; a different time or day is not")
    void needsTheSameSlot() {
        SessionSchedule overlapping = moved();
        overlapping.setStartTime(Time.valueOf("21:00:00"));
        overlapping.setLastEntryTime(Time.valueOf("22:00:00"));
        assertThat(SharedClassRoom.roomOf(overlapping, schedules, sessions)).isSameAs(host);

        SessionSchedule later = moved();
        later.setStartTime(Time.valueOf("21:30:00"));
        later.setLastEntryTime(Time.valueOf("22:30:00"));
        assertThat(SharedClassRoom.roomOf(later, schedules, sessions)).isSameAs(later);

        SessionSchedule nextDay = moved();
        nextDay.setMeetingDate(java.sql.Date.valueOf(DAY.plusDays(1)));
        assertThat(SharedClassRoom.roomOf(nextDay, schedules, sessions)).isSameAs(nextDay);
    }

    @Test
    @DisplayName("falls back to its own room when the other date was cancelled or its class deleted")
    void fallsBackWhenTheHostIsGone() {
        host.setStatus("DELETED");
        SessionSchedule a = moved();
        assertThat(SharedClassRoom.roomOf(a, schedules, sessions)).isSameAs(a);

        host.setStatus("LIVE");
        hostClass.setStatus("DELETED");
        SessionSchedule b = moved();
        assertThat(SharedClassRoom.roomOf(b, schedules, sessions)).isSameAs(b);

        when(schedules.findById("host")).thenReturn(Optional.empty());
        SessionSchedule c = moved();
        assertThat(SharedClassRoom.roomOf(c, schedules, sessions)).isSameAs(c);
    }

    @Test
    @DisplayName("only a Vacademy Meet class shares its room, and never one that itself uses another room")
    void onlyAPlainMeetRoom() {
        hostClass.setLinkType("zoom");
        SessionSchedule a = moved();
        assertThat(SharedClassRoom.roomOf(a, schedules, sessions)).isSameAs(a);

        hostClass.setLinkType("bbb");
        host.setSharedRoomScheduleId("third");
        SessionSchedule b = moved();
        assertThat(SharedClassRoom.roomOf(b, schedules, sessions)).isSameAs(b);
    }

    @Test
    @DisplayName("a failing lookup never stops the join: own room")
    void lookupErrorMeansOwnRoom() {
        when(schedules.findById(any())).thenThrow(new RuntimeException("db down"));
        SessionSchedule a = moved();
        assertThat(SharedClassRoom.roomOf(a, schedules, sessions)).isSameAs(a);
    }

    @Test
    @DisplayName("link types: the date's own first, else its class's")
    void bbbLinkTypes() {
        assertThat(SharedClassRoom.isBbb("bbb", null)).isTrue();
        assertThat(SharedClassRoom.isBbb(null, "BBB_MEETING")).isTrue();
        assertThat(SharedClassRoom.isBbb("zoom", "bbb")).isFalse();
        assertThat(SharedClassRoom.isBbb(null, null)).isFalse();
    }
}
