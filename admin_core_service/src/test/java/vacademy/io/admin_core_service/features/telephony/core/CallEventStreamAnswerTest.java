package vacademy.io.admin_core_service.features.telephony.core;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import vacademy.io.admin_core_service.core.security.OpenExtraFieldsAnswer;
import vacademy.io.admin_core_service.core.security.OpenExtraFieldsReaders;
import vacademy.io.admin_core_service.features.telephony.controller.SseCallEventController;
import vacademy.io.admin_core_service.features.telephony.enums.CallStatus;
import vacademy.io.admin_core_service.features.telephony.persistence.entity.TelephonyCallLog;
import vacademy.io.admin_core_service.features.telephony.persistence.repository.TelephonyCallLogRepository;
import vacademy.io.admin_core_service.features.telephony.spi.dto.NormalizedCallEvent;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * What the event stream of one call sends, for each value of {@code open.extra-fields.answer}.
 * The stream is opened the way the calling screen opens it, and events are published the way the
 * call's callbacks publish them.
 */
class CallEventStreamAnswerTest {

    private static final String CALL = "call-1";
    private static final String STREAM = "/admin-core-service/v1/telephony/calls/" + CALL + "/events";

    /** The two fields the calling screen reads, and the one the event class derives from the status. */
    private static final Set<String> KEPT = Set.of("status", "durationSeconds", "terminal");
    private static final Set<String> NOT_READ = Set.of("correlationId", "providerCallId", "terminationReason",
            "startTime", "answerTime", "endTime", "price", "recordingUrl", "rawPayload");

    /** A mapper set up like the service's own, which is what the bus writes events with: dates as text. */
    private final ObjectMapper mapper = Jackson2ObjectMapperBuilder.json()
            .featuresToDisable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS).build();

    /** The switch the bus is given; a test sets its value. */
    private final OpenExtraFieldsAnswer extraFields = new OpenExtraFieldsAnswer();

    private final List<CallEventBus> buses = new ArrayList<>();
    private TelephonyCallLogRepository calls;
    private CallEventBus bus;
    private MockMvc screen;

    @BeforeEach
    void setUp() {
        calls = mock(TelephonyCallLogRepository.class);
        when(calls.findById(CALL)).thenReturn(Optional.of(TelephonyCallLog.builder()
                .id(CALL).instituteId("inst-1").counsellorUserId("staff-1").build()));
        when(calls.findById("no-such")).thenReturn(Optional.empty());

        bus = OpenExtraFieldsReaders.built(CallEventBus.class, extraFields, mapper);
        buses.add(bus);
        screen = screenOn(bus);
    }

    @AfterEach
    void tearDown() {
        buses.forEach(CallEventBus::shutdown);
    }

    /** The calling screen's side of the stream: the stream route, reading from {@code events}. */
    private MockMvc screenOn(CallEventBus events) {
        SseCallEventController controller = new SseCallEventController();
        ReflectionTestUtils.setField(controller, "eventBus", events);
        ReflectionTestUtils.setField(controller, "callLogRepo", calls);
        return MockMvcBuilders.standaloneSetup(controller).build();
    }

    private void value(String value) {
        OpenExtraFieldsReaders.set(extraFields, value);
    }

    /** An event with every field filled, as a callback of the telephony provider gives it. */
    private static NormalizedCallEvent event(CallStatus status, Integer durationSeconds) {
        return NormalizedCallEvent.builder()
                .correlationId(CALL)
                .providerCallId("provider-call-1")
                .status(status)
                .terminationReason("caller-hung-up")
                .startTime(Timestamp.from(Instant.parse("2026-01-05T10:00:00Z")))
                .answerTime(Timestamp.from(Instant.parse("2026-01-05T10:00:05Z")))
                .endTime(Timestamp.from(Instant.parse("2026-01-05T10:00:47Z")))
                .durationSeconds(durationSeconds)
                .price(1.25)
                .recordingUrl("https://files.example.com/recordings/call-1.mp3")
                .rawPayload("{\"CallUUID\":\"provider-call-1\",\"Event\":\"Hangup\"}")
                .build();
    }

    /** The same moment of a call on an event that never had anything but its status and duration. */
    private static NormalizedCallEvent statusAndDurationOnly(CallStatus status, Integer durationSeconds) {
        return NormalizedCallEvent.builder().status(status).durationSeconds(durationSeconds).build();
    }

    /** Opens the stream the way the calling screen does: one GET, no login. */
    private MvcResult open() throws Exception {
        return open(screen);
    }

    private static MvcResult open(MockMvc screen) throws Exception {
        return screen.perform(get(STREAM))
                .andExpect(request().asyncStarted())
                .andExpect(status().isOk())
                .andReturn();
    }

    /** The JSON text of each event written to a stream so far; every one is a {@code status} event. */
    private static List<String> events(MvcResult stream) throws Exception {
        List<String> events = new ArrayList<>();
        for (String written : stream.getResponse().getContentAsString().split("\n\n")) {
            if (written.isBlank()) {
                continue;
            }
            String[] lines = written.split("\n");
            assertEquals(2, lines.length, written);
            assertEquals("event:status", lines[0], written);
            assertTrue(lines[1].startsWith("data:"), written);
            events.add(lines[1].substring("data:".length()));
        }
        return events;
    }

    private Set<String> fieldNames(String eventJson) throws Exception {
        Set<String> names = new TreeSet<>();
        mapper.readTree(eventJson).fieldNames().forEachRemaining(names::add);
        return names;
    }

    private static Set<String> union(Set<String> a, Set<String> b) {
        Set<String> all = new TreeSet<>(a);
        all.addAll(b);
        return all;
    }

    /** The event a stream got last. */
    private static String last(MvcResult stream) throws Exception {
        List<String> events = events(stream);
        return events.get(events.size() - 1);
    }

    @Test
    @DisplayName("with no value set, an event is sent with every field, as the mapper writes the whole event")
    void eventIsUnchangedWithNoValueSet() throws Exception {
        MvcResult stream = open();
        NormalizedCallEvent ringing = event(CallStatus.COUNSELLOR_RINGING, null);

        bus.publish(CALL, ringing);

        assertEquals(List.of(mapper.writeValueAsString(ringing)), events(stream));

        // The same for a bus that is built with nothing handed to it but its mapper.
        CallEventBus direct = new CallEventBus();
        buses.add(direct);
        ReflectionTestUtils.setField(direct, "objectMapper", mapper);
        ReflectionTestUtils.setField(direct, "keepaliveSeconds", 15);
        ReflectionTestUtils.setField(direct, "maxStreamSeconds", 600L);
        MvcResult directStream = open(screenOn(direct));
        direct.publish(CALL, ringing);
        assertEquals(List.of(mapper.writeValueAsString(ringing)), events(directStream));
    }

    @Test
    @DisplayName("full: every event is sent with every field, as the mapper writes the whole event")
    void fullEvents() throws Exception {
        value("full");
        MvcResult stream = open();
        NormalizedCallEvent inProgress = event(CallStatus.IN_PROGRESS, null);
        NormalizedCallEvent completed = event(CallStatus.COMPLETED, 42);

        bus.publish(CALL, inProgress);
        bus.publish(CALL, completed);

        List<String> sent = events(stream);
        assertEquals(List.of(mapper.writeValueAsString(inProgress), mapper.writeValueAsString(completed)), sent);
        assertEquals(union(KEPT, NOT_READ), fieldNames(sent.get(1)));
        JsonNode last = mapper.readTree(sent.get(1));
        assertEquals(CALL, last.get("correlationId").asText());
        assertEquals("provider-call-1", last.get("providerCallId").asText());
        assertEquals("caller-hung-up", last.get("terminationReason").asText());
        assertFalse(last.get("startTime").isNull());
        assertFalse(last.get("answerTime").isNull());
        assertFalse(last.get("endTime").isNull());
        assertEquals(1.25, last.get("price").asDouble());
        assertEquals("https://files.example.com/recordings/call-1.mp3", last.get("recordingUrl").asText());
        assertTrue(last.get("rawPayload").asText().contains("Hangup"));
        assertEquals("COMPLETED", last.get("status").asText());
        assertEquals(42, last.get("durationSeconds").asInt());
        assertTrue(last.get("terminal").asBoolean());
    }

    @Test
    @DisplayName("minimal: an event keeps its keys; status, duration and terminal are as with full, the other nine are empty")
    void minimalEvents() throws Exception {
        NormalizedCallEvent inProgress = event(CallStatus.IN_PROGRESS, null);
        NormalizedCallEvent completed = event(CallStatus.COMPLETED, 42);
        // The same two events carry every field when the value is full.
        value("full");
        MvcResult fullStream = open();
        bus.publish(CALL, inProgress);
        bus.publish(CALL, completed);
        List<String> full = events(fullStream);
        assertEquals(2, full.size());

        value("minimal");
        MvcResult stream = open();
        bus.publish(CALL, inProgress);
        bus.publish(CALL, completed);

        List<String> sent = events(stream);
        assertEquals(2, sent.size());
        for (int i = 0; i < 2; i++) {
            JsonNode whole = mapper.readTree(full.get(i));
            JsonNode reduced = mapper.readTree(sent.get(i));
            assertEquals(fieldNames(full.get(i)), fieldNames(sent.get(i)));
            for (String kept : KEPT) {
                assertEquals(whole.get(kept), reduced.get(kept), kept);
            }
            for (String field : NOT_READ) {
                assertFalse(whole.get(field).isNull(), field);
                assertTrue(reduced.has(field), field);
                assertTrue(reduced.get(field).isNull(), field);
            }
        }
        assertEquals("IN_PROGRESS", mapper.readTree(sent.get(0)).get("status").asText());
        assertTrue(mapper.readTree(sent.get(0)).get("durationSeconds").isNull());
        assertFalse(mapper.readTree(sent.get(0)).get("terminal").asBoolean());
        assertEquals("COMPLETED", mapper.readTree(sent.get(1)).get("status").asText());
        assertEquals(42, mapper.readTree(sent.get(1)).get("durationSeconds").asInt());
        assertTrue(mapper.readTree(sent.get(1)).get("terminal").asBoolean());
        String writtenWithFull = fullStream.getResponse().getContentAsString();
        String written = stream.getResponse().getContentAsString();
        for (String value : List.of(CALL, "provider-call-1", "caller-hung-up", "2026-01-05", "1.25",
                "files.example.com", "Hangup")) {
            assertTrue(writtenWithFull.contains(value), value);
            assertFalse(written.contains(value), written);
        }
    }

    @Test
    @DisplayName("minimal: an event is, character for character, one that never had anything but its status and duration")
    void minimalLooksLikeAnEventThatNeverHadTheOtherFields() throws Exception {
        value("minimal");
        MvcResult stream = open();

        bus.publish(CALL, event(CallStatus.IN_PROGRESS, null));
        bus.publish(CALL, event(CallStatus.COMPLETED, 42));

        assertEquals(List.of(
                mapper.writeValueAsString(statusAndDurationOnly(CallStatus.IN_PROGRESS, null)),
                mapper.writeValueAsString(statusAndDurationOnly(CallStatus.COMPLETED, 42))), events(stream));

        // Such an event is sent the same way with either value.
        for (String value : List.of("full", "minimal")) {
            value(value);
            MvcResult other = open();
            bus.publish(CALL, statusAndDurationOnly(CallStatus.NO_ANSWER, 0));
            assertEquals(List.of(mapper.writeValueAsString(statusAndDurationOnly(CallStatus.NO_ANSWER, 0))),
                    events(other), value);
        }
    }

    @Test
    @DisplayName("a stream opened after an event gets that event first, in the form of the value in use")
    void eventReplayedToALateStream() throws Exception {
        NormalizedCallEvent queued = event(CallStatus.QUEUED, null);

        value("full");
        bus.publish(CALL, queued);
        assertEquals(List.of(mapper.writeValueAsString(queued)), events(open()));

        value("minimal");
        bus.publish(CALL, queued);
        assertEquals(List.of(mapper.writeValueAsString(statusAndDurationOnly(CallStatus.QUEUED, null))),
                events(open()));
    }

    @Test
    @DisplayName("the event kept for a late stream stays whole: it is reduced only when it is written")
    void keptEventStaysWhole() throws Exception {
        NormalizedCallEvent queued = event(CallStatus.QUEUED, null);
        value("minimal");
        bus.publish(CALL, queued);
        assertEquals(List.of(mapper.writeValueAsString(statusAndDurationOnly(CallStatus.QUEUED, null))),
                events(open()));

        // The same bus on full, with no new event: the event it kept is sent whole.
        value("full");
        assertEquals(List.of(mapper.writeValueAsString(queued)), events(open()));
    }

    @Test
    @DisplayName("the last event of a call ends the stream and is not kept, with either value")
    void lastEventEndsTheStream() throws Exception {
        for (String value : List.of("full", "minimal")) {
            value(value);
            MvcResult stream = open();

            bus.publish(CALL, event(CallStatus.COMPLETED, 42));

            assertEquals(1, events(stream).size(), value);
            // The stream was ended: its result is there, and holds nothing.
            assertNull(stream.getAsyncResult(1000), value);
            // Nothing is replayed to a stream opened after the call ended.
            assertEquals(List.of(), events(open()), value);
        }
    }

    @Test
    @DisplayName("the stream has the same status, content type and event framing with either value")
    void streamItselfIsTheSame() throws Exception {
        NormalizedCallEvent inProgress = event(CallStatus.IN_PROGRESS, null);
        value("full");
        MvcResult full = open();
        bus.publish(CALL, inProgress);
        // Opened after the event, so it is replayed here in the form of the value now in use.
        value("minimal");
        MvcResult minimal = open();

        assertEquals(200, full.getResponse().getStatus());
        assertEquals(200, minimal.getResponse().getStatus());
        assertTrue(full.getResponse().getContentType().startsWith("text/event-stream"),
                full.getResponse().getContentType());
        assertEquals(full.getResponse().getContentType(), minimal.getResponse().getContentType());
        assertEquals("event:status\ndata:" + mapper.writeValueAsString(inProgress) + "\n\n",
                full.getResponse().getContentAsString());
        assertEquals("event:status\ndata:"
                        + mapper.writeValueAsString(statusAndDurationOnly(CallStatus.IN_PROGRESS, null)) + "\n\n",
                minimal.getResponse().getContentAsString());
    }

    @Test
    @DisplayName("who may open a stream is the same with either value")
    void openingAStream() throws Exception {
        CustomUserDetails otherStaff = mock(CustomUserDetails.class);
        when(otherStaff.getUserId()).thenReturn("staff-2");
        CustomUserDetails caller = mock(CustomUserDetails.class);
        when(caller.getUserId()).thenReturn("staff-1");

        for (String value : List.of("full", "minimal")) {
            value(value);
            screen.perform(get("/admin-core-service/v1/telephony/calls/no-such/events"))
                    .andExpect(status().isNotFound());
            screen.perform(get(STREAM).requestAttr("user", otherStaff)).andExpect(status().isForbidden());
            screen.perform(get(STREAM).requestAttr("user", caller)).andExpect(request().asyncStarted());
            screen.perform(get(STREAM)).andExpect(request().asyncStarted());
        }
    }

    @Test
    @DisplayName("only the value minimal changes an event; any other value is read as full")
    void otherValuesAreReadAsFull() throws Exception {
        NormalizedCallEvent inProgress = event(CallStatus.IN_PROGRESS, 7);
        String full = mapper.writeValueAsString(inProgress);
        String minimal = mapper.writeValueAsString(statusAndDurationOnly(CallStatus.IN_PROGRESS, 7));
        assertFalse(full.equals(minimal));

        for (String value : Arrays.asList(null, "", " ", "FULL", "min", "log", "enforce", "true")) {
            value(value);
            MvcResult stream = open();
            bus.publish(CALL, inProgress);
            assertEquals(full, last(stream), "value: " + value);
        }
        for (String value : List.of("minimal", "MINIMAL", " minimal ")) {
            value(value);
            MvcResult stream = open();
            bus.publish(CALL, inProgress);
            assertEquals(minimal, last(stream), "value: " + value);
        }
    }
}
