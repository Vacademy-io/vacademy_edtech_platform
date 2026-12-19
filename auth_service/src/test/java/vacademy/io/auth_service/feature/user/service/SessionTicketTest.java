package vacademy.io.auth_service.feature.user.service;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SessionTicketTest {

    private static final Instant NOW = Instant.parse("2026-12-11T06:00:00Z");
    private static final String ID = "0b5b4c1e-53f7-4b1f-9a3a-0d6a3c2b1a00";

    @Test
    void ourTicketOpensUntilItRunsOut() {
        String ticket = SessionTicket.of(ID, NOW);
        assertEquals(Optional.of(ID), SessionTicket.open(ticket, NOW));
        assertEquals(Optional.of(ID), SessionTicket.open(ticket, NOW.plus(SessionTicket.VALID_FOR)));
        assertEquals(Optional.empty(), SessionTicket.open(ticket, NOW.plus(SessionTicket.VALID_FOR).plusSeconds(1)));
    }

    @Test
    void aBareIdOrAChangedTicketDoesNot() {
        String ticket = SessionTicket.of(ID, NOW);
        String other = SessionTicket.of("11111111-53f7-4b1f-9a3a-0d6a3c2b1a00", NOW);
        for (String bad : new String[]{null, "", ID, ID + ".9999999999.", ID + ".x.y", ticket + "0",
                ID + ".9999999999" + ticket.substring(ticket.lastIndexOf('.')),
                ID + other.substring(other.indexOf('.'))}) {
            assertEquals(Optional.empty(), SessionTicket.open(bad, NOW), String.valueOf(bad));
        }
    }
}
