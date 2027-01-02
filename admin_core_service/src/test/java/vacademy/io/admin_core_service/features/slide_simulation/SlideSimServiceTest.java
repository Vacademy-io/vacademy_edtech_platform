package vacademy.io.admin_core_service.features.slide_simulation;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.NullNode;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SlideSimServiceTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static SlideSimService.EventIn event(Integer n, String block, String action) {
        return new SlideSimService.EventIn(n, 1000L, block, action, null, null, null, null, null);
    }

    @Test
    void eventsNeedANumberAndAnAction() {
        List<SlideSimStore.Event> out = SlideSimService.clean(Arrays.asList(
                event(1, "look", "inspected"),
                event(null, "look", "inspected"),
                event(0, "look", "inspected"),
                event(SlideSimService.MAX_SEQ + 1, "look", "inspected"),
                event(2, "look", "   "),
                null,
                event(3, "say", "asked")));
        assertEquals(List.of(1, 3), out.stream().map(SlideSimStore.Event::seq).toList());
    }

    @Test
    void aNumberRepeatedInOneBatchIsKeptOnce() {
        List<SlideSimStore.Event> out = SlideSimService.clean(List.of(event(5, "look", "first"),
                event(5, "look", "second")));
        assertEquals(1, out.size());
        assertEquals("first", out.get(0).action());
    }

    @Test
    void anUnnamedActionDoesNotUseUpItsNumber() {
        List<SlideSimStore.Event> out = SlideSimService.clean(List.of(event(5, "look", " "),
                event(5, "look", "second")));
        assertEquals(1, out.size());
        assertEquals("second", out.get(0).action());
    }

    @Test
    void unknownBlocksBecomeOtherAndUnknownMarksAreDropped() {
        SlideSimService.EventIn in = new SlideSimService.EventIn(1, 10L, " LOOK ", "a", null, null, null, null,
                "Unsafe");
        SlideSimService.EventIn odd = new SlideSimService.EventIn(2, 10L, "teleport", "a", null, null, null, null,
                "brilliant");
        List<SlideSimStore.Event> out = SlideSimService.clean(List.of(in, odd));
        assertEquals("look", out.get(0).block());
        assertEquals("unsafe", out.get(0).mark());
        assertEquals("other", out.get(1).block());
        assertNull(out.get(1).mark());
    }

    @Test
    void timeIsNeverNegativeAndNeverBeyondADay() {
        List<SlideSimStore.Event> out = SlideSimService.clean(List.of(
                new SlideSimService.EventIn(1, -5L, "look", "a", null, null, null, null, null),
                new SlideSimService.EventIn(2, Long.MAX_VALUE, "look", "a", null, null, null, null, null),
                new SlideSimService.EventIn(3, null, "look", "a", null, null, null, null, null)));
        assertNull(out.get(0).atMs());
        assertEquals(SlideSimService.MAX_AT_MS, out.get(1).atMs());
        assertNull(out.get(2).atMs());
    }

    @Test
    void oneCallKeepsAtMostItsLimit() {
        List<SlideSimService.EventIn> many = new ArrayList<>();
        for (int i = 1; i <= SlideSimService.MAX_EVENTS_PER_CALL + 40; i++) many.add(event(i, "look", "a"));
        assertEquals(SlideSimService.MAX_EVENTS_PER_CALL, SlideSimService.clean(many).size());
        assertTrue(SlideSimService.clean(null).isEmpty());
    }

    @Test
    void textIsTrimmedCappedAndFreeOfControlCharacters() {
        assertNull(SlideSimService.text(null, 10));
        assertNull(SlideSimService.text(" \n\t ", 10));
        assertEquals("a b", SlideSimService.text(" a\u0000\nb ", 10));
        assertEquals("abcde", SlideSimService.text("abcdefgh", 5));
        // A cut never leaves half of a two-unit character.
        assertEquals("abcd", SlideSimService.text("abcd\uD83D\uDE00z", 5));
        assertFalse(SlideSimService.text("x".repeat(500), 300).length() > 300);
    }

    @Test
    void jsonIsKeptWholeOrReplacedNeverCut() throws Exception {
        assertNull(SlideSimService.json(null));
        assertNull(SlideSimService.json(NullNode.getInstance()));
        JsonNode small = MAPPER.readTree("{\"depth\": 4.5, \"unit\": \"mm\"}");
        assertEquals("{\"depth\":4.5,\"unit\":\"mm\"}", SlideSimService.json(small));
        JsonNode big = MAPPER.readTree("{\"t\":\"" + "x".repeat(SlideSimService.MAX_JSON_CHARS) + "\"}");
        assertEquals(SlideSimService.TOO_LONG_JSON, SlideSimService.json(big));
    }

    @Test
    void attemptKeysAreShortPlainTokens() {
        assertTrue(SlideSimService.ATTEMPT_KEY.matcher("a1B2c3D4").matches());
        assertTrue(SlideSimService.ATTEMPT_KEY.matcher("x".repeat(64)).matches());
        assertFalse(SlideSimService.ATTEMPT_KEY.matcher("short").matches());
        assertFalse(SlideSimService.ATTEMPT_KEY.matcher("x".repeat(65)).matches());
        assertFalse(SlideSimService.ATTEMPT_KEY.matcher("has space1").matches());
        assertFalse(SlideSimService.ATTEMPT_KEY.matcher("semi;colon'1").matches());
    }
}
