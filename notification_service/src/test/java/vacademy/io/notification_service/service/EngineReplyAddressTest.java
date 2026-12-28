package vacademy.io.notification_service.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** D1: the Reply-To of engine emails names its institute. */
class EngineReplyAddressTest {

    private static final String INST = "0f3c2a9e-1b7d-4c8e-9a51-6d2b3e4f5a60";

    @Test
    @DisplayName("off until a reply domain is set")
    void offByDefault() {
        EngineReplyAddress off = new EngineReplyAddress("", "replies");
        assertFalse(off.enabled());
        assertNull(off.forInstitute(INST));
        assertNull(off.instituteOf(List.of("replies+" + INST + "@reply.example.com")));
    }

    @Test
    @DisplayName("the address carries the institute, and reads back from To or CC, in any case or display form")
    void roundTrip() {
        EngineReplyAddress on = new EngineReplyAddress("Reply.Example.com", "replies");
        String address = on.forInstitute(INST);
        assertEquals("replies+" + INST + "@reply.example.com", address);
        assertEquals(INST, on.instituteOf(List.of("office@school.in", "Admissions <" + address.toUpperCase() + ">")));
        assertTrue(on.isReplyAddress(address));
        assertFalse(on.isReplyAddress("office@school.in"));
        assertNull(on.instituteOf(List.of("replies+" + INST + "@other.com")), "another domain is not ours");
        assertNull(on.forInstitute("bad id with spaces"));
    }
}
