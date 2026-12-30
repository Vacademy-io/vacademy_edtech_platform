package vacademy.io.admin_core_service.features.live_session.provider.manager;

import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.live_session.provider.manager.BbbMeetingManager.RoomState;

import static org.junit.jupiter.api.Assertions.assertEquals;

class BbbRoomStateTest {

    private final BbbMeetingManager manager = new BbbMeetingManager(null, null, null, null, null, null, null, null, null);

    private RoomState read(String inner) {
        return manager.roomStateOf("<response>" + inner + "</response>");
    }

    @Test
    void onlyAClearAnswerCountsAsEnded() {
        assertEquals(RoomState.OPEN, read("<returncode>SUCCESS</returncode><running>false</running>"
                + "<endTime>0</endTime><hasBeenForciblyEnded>false</hasBeenForciblyEnded>"));
        assertEquals(RoomState.ENDED, read("<returncode>SUCCESS</returncode><endTime>1798641374000</endTime>"));
        assertEquals(RoomState.ENDED, read("<returncode>SUCCESS</returncode><endTime>0</endTime>"
                + "<hasBeenForciblyEnded>true</hasBeenForciblyEnded>"));
        assertEquals(RoomState.ENDED, read("<returncode>FAILED</returncode><messageKey>notFound</messageKey>"));
        assertEquals(RoomState.UNKNOWN, read("<returncode>FAILED</returncode><messageKey>checksumError</messageKey>"));
        assertEquals(RoomState.UNKNOWN, manager.roomStateOf("<html>502"));
        assertEquals(RoomState.UNKNOWN, manager.roomStateOf(null));
    }
}
