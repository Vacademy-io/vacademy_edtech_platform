package vacademy.io.notification_service.features.combot.controller;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PreDestroy;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.client.RestTemplate;
import vacademy.io.common.auth.service.ClientAuthenticationService;
import vacademy.io.common.core.exception.GlobalExceptionHandler;
import vacademy.io.notification_service.features.announcements.security.InternalClientGuard;
import vacademy.io.notification_service.features.announcements.service.UserAnnouncementPreferenceService;
import vacademy.io.notification_service.features.combot.entity.ChannelToInstituteMapping;
import vacademy.io.notification_service.features.combot.repository.ChannelToInstituteMappingRepository;
import vacademy.io.notification_service.features.combot.service.CombotMessagingService;
import vacademy.io.notification_service.features.combot.service.CombotWebhookService;
import vacademy.io.notification_service.features.combot.service.MessageFilterChannelGuard;
import vacademy.io.notification_service.features.notification_log.repository.NotificationLogRepository;
import vacademy.io.notification_service.institute.InstituteInternalService;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Whose message history the user filters answer from, for each value of {@code message-filters.own-channel.mode}. */
class MessageFilterOwnChannelTest {

    private static final String BASE = "/notification-service/v1/combot/";
    private static final String INACTIVE = "filter-inactive-users";
    private static final String BY_MESSAGES = "filter-users-by-messages";
    private static final String SEQUENCE = "filter-adjacent-sequence";
    private static final String SENTENCE = "Access denied: this sender channel is not one of the institute's channels";

    private final NotificationLogRepository messages = mock(NotificationLogRepository.class);
    private final ChannelToInstituteMappingRepository channels = mock(ChannelToInstituteMappingRepository.class);
    private final ClientAuthenticationService clients = mock(ClientAuthenticationService.class);
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
    private Logger logger;

    @BeforeEach
    void setUp() {
        logger = (Logger) LoggerFactory.getLogger(MessageFilterChannelGuard.class);
        logger.setLevel(Level.INFO);
        logs.start();
        logger.addAppender(logs);
        when(clients.validateClient("admin_core_service", "right")).thenReturn(true);
        channel("ch-1", "inst-1", true);
        channel("ch-1-old", "inst-1", false);
        channel("ch-2", "inst-2", true);
        when(messages.findInactiveUsers(any(), any(), any(), any())).thenReturn(List.of("u-inactive"));
        when(messages.findUsersByAllMessages(any(), any(), any(), any())).thenReturn(List.of("u-wrote"));
    }

    @AfterEach
    void release() {
        logger.detachAppender(logs);
        logger.setLevel(null);
    }

    private void channel(String channelId, String instituteId, boolean active) {
        ChannelToInstituteMapping mapping = new ChannelToInstituteMapping();
        mapping.setChannelId(channelId);
        mapping.setInstituteId(instituteId);
        mapping.setActive(active);
        when(channels.findById(channelId)).thenReturn(Optional.of(mapping));
    }

    /** The filters in this mode. What log mode reads after the answer is read at once, on the thread of the test. */
    private MockMvc filtersIn(String mode) {
        return filtersWith(guardThatReadsOn(mode, Runnable::run));
    }

    private MessageFilterChannelGuard guardThatReadsOn(String mode, Executor afterTheAnswer) {
        MessageFilterChannelGuard guard = new MessageFilterChannelGuard(channels, mode);
        ReflectionTestUtils.setField(guard, "afterTheAnswer", afterTheAnswer);
        return guard;
    }

    private MockMvc filtersWith(MessageFilterChannelGuard guard) {
        CombotMessagingService service = new CombotMessagingService(mock(RestTemplate.class),
                mock(CombotWebhookService.class), mock(InstituteInternalService.class), new ObjectMapper(),
                mock(UserAnnouncementPreferenceService.class), messages);
        CombotMessagingController controller = new CombotMessagingController(service, new InternalClientGuard(clients), guard);
        return MockMvcBuilders.standaloneSetup(controller).setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    private static String body(String route, String channelId) {
        String channel = channelId == null ? "" : ",\"senderBusinessChannelId\":\"" + channelId + "\"";
        return switch (route) {
            case INACTIVE -> "{\"messageType\":\"WHATSAPP_MESSAGE_OUTGOING\",\"days\":2,\"templateName\":\"day_0\"" + channel + "}";
            case BY_MESSAGES -> "{\"messageType\":\"WHATSAPP_MESSAGE_INCOMING\",\"messageList\":[\"YES\"]" + channel + "}";
            default -> "{\"anchorMessageType\":\"WHATSAPP_MESSAGE_OUTGOING\",\"anchorMessageBody\":\"Challenge\","
                    + "\"reactionMessageType\":\"WHATSAPP_MESSAGE_INCOMING\",\"reactionMessageBody\":\"I'm in\"}";
        };
    }

    private static MockHttpServletRequestBuilder call(String route, String instituteId, String channelId) {
        MockHttpServletRequestBuilder call = post(BASE + route).contentType(MediaType.APPLICATION_JSON)
                .content(body(route, channelId))
                .header("clientName", "admin_core_service").header("Signature", "right");
        return instituteId == null ? call : call.param("instituteId", instituteId);
    }

    private static final Map<String, String> ANSWERS = answers();

    private static Map<String, String> answers() {
        Map<String, String> answers = new LinkedHashMap<>();
        answers.put(INACTIVE, "[\"u-inactive\"]");
        answers.put(BY_MESSAGES, "[\"u-wrote\"]");
        return answers;
    }

    private List<String> lines() {
        // The guard's own thread writes lines too; an appender takes one at a time.
        synchronized (logs) {
            return logs.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
        }
    }

    private void verifyNoMessagesRead() {
        verify(messages, never()).findInactiveUsers(any(), any(), any(), any());
        verify(messages, never()).findUsersByAllMessages(any(), any(), any(), any());
    }

    // ── a filter whose body names the sender channel ──────────────────────────

    @Test
    void inLogModeAnotherChannelIsAnsweredAndTheLineIsWritten() throws Exception {
        MockMvc filters = filtersIn("log");
        for (Map.Entry<String, String> route : ANSWERS.entrySet()) {
            filters.perform(call(route.getKey(), "inst-1", "ch-2"))
                    .andExpect(status().isOk()).andExpect(content().json(route.getValue(), true));
        }
        assertEquals(List.of(
                "MESSAGE_FILTER_OTHER_CHANNEL instituteId=inst-1 route=filter-inactive-users mode=log",
                "MESSAGE_FILTER_OTHER_CHANNEL instituteId=inst-1 route=filter-users-by-messages mode=log"), lines());
    }

    @Test
    void whenEnforcedAnotherChannelIsRefusedBeforeAnyMessageIsRead() throws Exception {
        MockMvc filters = filtersIn("enforce");
        for (String route : ANSWERS.keySet()) {
            for (String channelId : List.of("ch-2", "ch-of-nobody", "someone@example.com")) {
                filters.perform(call(route, "inst-1", channelId)).andExpect(status().isForbidden())
                        .andExpect(jsonPath("$.message").value(SENTENCE));
            }
        }
        verifyNoMessagesRead();
        assertEquals(6, lines().size(), lines().toString());
        assertEquals("MESSAGE_FILTER_OTHER_CHANNEL instituteId=inst-1 route=filter-inactive-users mode=enforce",
                lines().get(0));
        assertTrue(lines().stream().noneMatch(line -> line.contains("ch-") || line.contains("@")), lines().toString());
    }

    @Test
    void whenOffAnotherChannelIsAnsweredWithoutALine() throws Exception {
        MockMvc filters = filtersIn("off");
        for (Map.Entry<String, String> route : ANSWERS.entrySet()) {
            filters.perform(call(route.getKey(), "inst-1", "ch-2"))
                    .andExpect(status().isOk()).andExpect(content().json(route.getValue(), true));
        }
        assertEquals(List.of(), lines());
        verifyNoInteractions(channels);
    }

    @Test
    void anOwnChannelIsAnsweredWithoutALineInEveryMode() throws Exception {
        for (String mode : List.of("off", "log", "enforce")) {
            MockMvc filters = filtersIn(mode);
            for (Map.Entry<String, String> route : ANSWERS.entrySet()) {
                for (String channelId : List.of("ch-1", "ch-1-old")) {
                    filters.perform(call(route.getKey(), "inst-1", channelId))
                            .andExpect(status().isOk()).andExpect(content().json(route.getValue(), true));
                }
            }
        }
        assertEquals(List.of(), lines());
    }

    @Test
    void withoutTheParameterNothingIsLookedAt() throws Exception {
        MockMvc filters = filtersIn("enforce");
        for (Map.Entry<String, String> route : ANSWERS.entrySet()) {
            for (String none : new String[] {null, "", " "}) {
                filters.perform(call(route.getKey(), none, "ch-2"))
                        .andExpect(status().isOk()).andExpect(content().json(route.getValue(), true));
            }
        }
        assertEquals(List.of(), lines());
        verifyNoInteractions(channels);
    }

    @Test
    void aBodyWithoutAChannelIsAnsweredWithAnEmptyListAsEver() throws Exception {
        MockMvc filters = filtersIn("enforce");
        for (String route : ANSWERS.keySet()) {
            filters.perform(call(route, "inst-1", null)).andExpect(status().isOk()).andExpect(content().json("[]", true));
        }
        assertEquals(List.of(), lines());
        verifyNoMessagesRead();
    }

    @Test
    void theCallersSignatureIsAskedForFirst() throws Exception {
        MockMvc filters = filtersIn("enforce");
        for (String route : List.of(INACTIVE, BY_MESSAGES, SEQUENCE)) {
            filters.perform(post(BASE + route).contentType(MediaType.APPLICATION_JSON).content(body(route, "ch-2"))
                    .param("instituteId", "inst-1")).andExpect(status().isUnauthorized());
        }
        assertEquals(List.of(), lines());
        verifyNoInteractions(channels, messages);
    }

    @Test
    void aChannelThatCannotBeReadStopsTheRequestOnlyWhenEnforced() throws Exception {
        when(channels.findById(anyString())).thenThrow(new IllegalStateException("no connection"));
        filtersIn("log").perform(call(INACTIVE, "inst-1", "ch-2"))
                .andExpect(status().isOk()).andExpect(content().json("[\"u-inactive\"]", true));
        clearInvocations(messages);
        ResultActions enforced = filtersIn("enforce").perform(call(INACTIVE, "inst-1", "ch-2"));
        enforced.andExpect(status().is5xxServerError());
        verifyNoMessagesRead();
        // One line each, with the kind of the failure and nothing of what it says.
        assertEquals(List.of(
                "MESSAGE_FILTER_LOOKUP_FAILED instituteId=inst-1 route=filter-inactive-users error=IllegalStateException mode=log",
                "MESSAGE_FILTER_LOOKUP_FAILED instituteId=inst-1 route=filter-inactive-users error=IllegalStateException mode=enforce"),
                lines());
        assertTrue(logs.list.stream().allMatch(line -> line.getLevel() == Level.WARN && line.getThrowableProxy() == null));
    }

    @Test
    void theLineShowsAnIdOnlyWhenItLooksLikeOne() throws Exception {
        MockMvc filters = filtersIn("log");
        filters.perform(call(INACTIVE, "inst-1\nsomeone@example.com", "ch-2")).andExpect(status().isOk());
        filters.perform(call(INACTIVE, "inst-1", "ch-2").param("instituteId", "inst-2")).andExpect(status().isOk());
        assertEquals(List.of(
                "MESSAGE_FILTER_OTHER_CHANNEL instituteId=invalid route=filter-inactive-users mode=log",
                "MESSAGE_FILTER_OTHER_CHANNEL instituteId=invalid route=filter-inactive-users mode=log"), lines());
    }

    // ── when and where log mode reads ─────────────────────────────────────────

    @Test
    void inLogModeTheChannelIsReadWhenTheRequestHasItsAnswer() throws Exception {
        List<Runnable> leftForLater = new ArrayList<>();
        MockMvc filters = filtersWith(guardThatReadsOn("log", leftForLater::add));
        for (Map.Entry<String, String> route : ANSWERS.entrySet()) {
            filters.perform(call(route.getKey(), "inst-1", "ch-2"))
                    .andExpect(status().isOk()).andExpect(content().json(route.getValue(), true));
        }
        // Both requests have their answer, and no channel has been read.
        verifyNoInteractions(channels);
        assertEquals(List.of(), lines());
        assertEquals(2, leftForLater.size());

        leftForLater.forEach(Runnable::run);
        verify(channels, times(2)).findById("ch-2");
        assertEquals(List.of(
                "MESSAGE_FILTER_OTHER_CHANNEL instituteId=inst-1 route=filter-inactive-users mode=log",
                "MESSAGE_FILTER_OTHER_CHANNEL instituteId=inst-1 route=filter-users-by-messages mode=log"), lines());
    }

    @Test
    void inLogModeTheChannelOfAFilterThatFailsIsReadToo() throws Exception {
        when(messages.findInactiveUsers(any(), any(), any(), any()))
                .thenThrow(new IllegalStateException("no connection"));
        for (String mode : List.of("off", "log")) {
            filtersIn(mode).perform(call(INACTIVE, "inst-1", "ch-2")).andExpect(status().is5xxServerError());
        }
        assertEquals(List.of("MESSAGE_FILTER_OTHER_CHANNEL instituteId=inst-1 route=filter-inactive-users mode=log"),
                lines());
    }

    @Test
    void onlyLogModeLeavesTheChannelForAfterTheAnswer() throws Exception {
        List<Runnable> leftForLater = new ArrayList<>();
        for (String mode : List.of("off", "enforce", "log")) {
            MockMvc filters = filtersWith(guardThatReadsOn(mode, leftForLater::add));
            for (Map.Entry<String, String> route : ANSWERS.entrySet()) {
                filters.perform(call(route.getKey(), "inst-1", "ch-1"))
                        .andExpect(status().isOk()).andExpect(content().json(route.getValue(), true));
            }
            // Enforce has read the channel before it answered.
            verify(channels, times("enforce".equals(mode) ? 2 : 0)).findById("ch-1");
            assertEquals("log".equals(mode) ? 2 : 0, leftForLater.size(), mode);
            clearInvocations(channels);
        }
    }

    /** Something the guard reads, which waits until the test lets it end. */
    private static final class SlowRead {
        private final CountDownLatch started = new CountDownLatch(1);
        private final CountDownLatch mayEnd = new CountDownLatch(1);
        private final AtomicReference<Thread> thread = new AtomicReference<>();
        private final AtomicBoolean letGo = new AtomicBoolean();

        <T> T answer(T value) throws InterruptedException {
            thread.set(Thread.currentThread());
            started.countDown();
            letGo.set(mayEnd.await(20, TimeUnit.SECONDS));
            return value;
        }
    }

    private static String notLookedAt(String route) {
        return "MESSAGE_FILTER_LOOKUP_FAILED instituteId=inst-1 route=" + route
                + " error=RejectedExecutionException mode=log";
    }

    /** Waits for a line that the guard's own thread writes. */
    private void awaitLines(int count) throws InterruptedException {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (lines().size() < count && System.nanoTime() < end) {
            Thread.sleep(10);
        }
    }

    /**
     * A guard in log mode with its own thread.
     *
     * @param first a request for which the guard reads {@code slow}
     * @param line  what that reading makes the guard write
     */
    private void assertReadOnItsOwnThreadForOneRequestAtATime(MockHttpServletRequestBuilder first, String answer,
                                                              SlowRead slow, String line) throws Exception {
        MessageFilterChannelGuard guard = new MessageFilterChannelGuard(channels, "log");
        MockMvc filters = filtersWith(guard);
        try {
            // The request has its answer while what is read for it waits.
            filters.perform(first).andExpect(status().isOk()).andExpect(content().json(answer, true));
            assertTrue(slow.started.await(20, TimeUnit.SECONDS));
            assertNotSame(Thread.currentThread(), slow.thread.get());
            assertTrue(slow.thread.get().isDaemon());
            assertEquals(List.of(), lines());

            // The thread is taken: the next requests are answered, and nothing is read for them, now or later.
            for (Map.Entry<String, String> route : ANSWERS.entrySet()) {
                filters.perform(call(route.getKey(), "inst-1", "ch-1"))
                        .andExpect(status().isOk()).andExpect(content().json(route.getValue(), true));
            }
            assertEquals(List.of(notLookedAt(INACTIVE), notLookedAt(BY_MESSAGES)), lines());
        } finally {
            slow.mayEnd.countDown();
        }
        awaitLines(3);
        assertEquals(List.of(notLookedAt(INACTIVE), notLookedAt(BY_MESSAGES), line), lines());
        assertTrue(slow.letGo.get());

        // The thread ends with the application. A request is answered all the same.
        assertNotNull(MessageFilterChannelGuard.class.getDeclaredMethod("close").getAnnotation(PreDestroy.class));
        ReflectionTestUtils.invokeMethod(guard, "close");
        slow.thread.get().join(20_000);
        assertFalse(slow.thread.get().isAlive());
        filters.perform(call(INACTIVE, "inst-1", "ch-1"))
                .andExpect(status().isOk()).andExpect(content().json("[\"u-inactive\"]", true));
        assertEquals(List.of(notLookedAt(INACTIVE), notLookedAt(BY_MESSAGES), line, notLookedAt(INACTIVE)), lines());
        verify(channels, never()).findById("ch-1");
    }

    @Test
    void inLogModeAChannelThatIsSlowToReadHoldsNoRequest() throws Exception {
        SlowRead slow = new SlowRead();
        when(channels.findById("ch-2")).thenAnswer(read -> slow.answer(Optional.empty()));
        assertReadOnItsOwnThreadForOneRequestAtATime(call(INACTIVE, "inst-1", "ch-2"), "[\"u-inactive\"]", slow,
                "MESSAGE_FILTER_OTHER_CHANNEL instituteId=inst-1 route=filter-inactive-users mode=log");
    }

    // ── the filter whose body names none ──────────────────────────────────────

    private static final String OUT = "WHATSAPP_MESSAGE_OUTGOING";
    private static final String IN = "WHATSAPP_MESSAGE_INCOMING";

    /** Whom the messages of every channel name, and whom those stored for inst-1. */
    private void answered(List<String> all, List<String> own) {
        when(messages.findUserIdsByAdjacentMessagePair(OUT, "Challenge", IN, "I'm in")).thenReturn(all);
        when(messages.findUserIdsByAdjacentMessagePairOfInstitute("inst-1", OUT, "Challenge", IN, "I'm in")).thenReturn(own);
    }

    private void verifyOnlyAllMessagesRead() {
        verify(messages, never()).findUserIdsByAdjacentMessagePairOfInstitute(any(), any(), any(), any(), any());
    }

    private void verifyOnlyTheInstitutesMessagesRead() {
        verify(messages, never()).findUserIdsByAdjacentMessagePair(any(), any(), any(), any());
    }

    private static final String OTHERS_IN_THE_SEQUENCE =
            "MESSAGE_FILTER_OTHER_CHANNEL instituteId=inst-1 route=filter-adjacent-sequence mode=log";

    @Test
    void whenEnforcedTheSequenceFilterAnswersFromTheMessagesOfTheInstitute() throws Exception {
        answered(List.of("u-other", "u-own"), List.of("u-own"));
        for (String instituteId : List.of("inst-1", " inst-1 ")) {
            filtersIn("enforce").perform(call(SEQUENCE, instituteId, null))
                    .andExpect(status().isOk()).andExpect(content().string("[\"u-own\"]"));
        }
        verifyOnlyTheInstitutesMessagesRead();
        assertEquals(List.of(), lines());
        verifyNoInteractions(channels);
    }

    @Test
    void inLogModeTheSequenceFilterAnswersFromAllMessagesAndTheLineSaysThatTheInstitutesNameOthers() throws Exception {
        // Somebody of another institute, somebody another institute's message hides, and nobody of its own.
        for (List<String> own : List.of(List.of("u-own"), List.of("u-other", "u-own", "u-hidden"), List.<String>of())) {
            answered(List.of("u-other", "u-own"), own);
            filtersIn("log").perform(call(SEQUENCE, "inst-1", null))
                    .andExpect(status().isOk()).andExpect(content().string("[\"u-other\",\"u-own\"]"));
            assertEquals(List.of(OTHERS_IN_THE_SEQUENCE), lines(), own.toString());
            logs.list.clear();
        }
        verifyNoInteractions(channels);
    }

    @Test
    void inLogModeTheSameSequenceAnswerInAnyOrderWritesNoLine() throws Exception {
        for (List<String> own : List.of(List.of("u-own", "u-2"), List.of("u-2", "u-own"))) {
            answered(List.of("u-2", "u-own"), own);
            filtersIn("log").perform(call(SEQUENCE, "inst-1", null))
                    .andExpect(status().isOk()).andExpect(content().string("[\"u-2\",\"u-own\"]"));
        }
        assertEquals(List.of(), lines());
        verify(messages, times(2)).findUserIdsByAdjacentMessagePairOfInstitute(any(), any(), any(), any(), any());
    }

    /** The messages are stored with the id as it is, so the comparison asks for it without the blanks around it. */
    @Test
    void inLogModeTheSequenceIsComparedForTheInstituteWithoutTheBlanksAroundItsId() throws Exception {
        answered(List.of("u-2", "u-own"), List.of("u-own", "u-2"));
        filtersIn("log").perform(call(SEQUENCE, " inst-1 ", null))
                .andExpect(status().isOk()).andExpect(content().string("[\"u-2\",\"u-own\"]"));
        assertEquals(List.of(), lines());
        verify(messages).findUserIdsByAdjacentMessagePairOfInstitute("inst-1", OUT, "Challenge", IN, "I'm in");
    }

    @Test
    void whenOffAndWithoutAnInstituteTheSequenceFilterReadsAllMessages() throws Exception {
        answered(List.of("u-other", "u-own"), List.of("u-own"));
        filtersIn("off").perform(call(SEQUENCE, "inst-1", null))
                .andExpect(status().isOk()).andExpect(content().string("[\"u-other\",\"u-own\"]"));
        for (String mode : List.of("off", "log", "enforce")) {
            for (String none : new String[] {null, "", " "}) {
                filtersIn(mode).perform(call(SEQUENCE, none, null))
                        .andExpect(status().isOk()).andExpect(content().string("[\"u-other\",\"u-own\"]"));
            }
        }
        verifyOnlyAllMessagesRead();
        assertEquals(List.of(), lines());
    }

    @Test
    void theInstitutesMessagesThatCannotBeReadStopTheSequenceFilterOnlyWhenEnforced() throws Exception {
        answered(List.of("u-other", "u-own"), List.of());
        when(messages.findUserIdsByAdjacentMessagePairOfInstitute(any(), any(), any(), any(), any()))
                .thenThrow(new IllegalStateException("cancelled for u-own"));
        filtersIn("log").perform(call(SEQUENCE, "inst-1", null))
                .andExpect(status().isOk()).andExpect(content().string("[\"u-other\",\"u-own\"]"));
        assertEquals(List.of("MESSAGE_FILTER_LOOKUP_FAILED instituteId=inst-1 route=filter-adjacent-sequence "
                + "error=IllegalStateException mode=log"), lines());
        clearInvocations(messages);
        filtersIn("enforce").perform(call(SEQUENCE, "inst-1", null)).andExpect(status().is5xxServerError());
        verifyOnlyTheInstitutesMessagesRead();
    }

    @Test
    void inLogModeTheSequenceFilterAnswersBeforeItsComparisonStarts() throws Exception {
        answered(List.of("u-other", "u-own"), List.of("u-own"));
        List<Runnable> leftForLater = new ArrayList<>();
        // Off reads the messages of every channel and enforce those of the institute: neither compares.
        for (String mode : List.of("off", "enforce")) {
            filtersWith(guardThatReadsOn(mode, leftForLater::add)).perform(call(SEQUENCE, "inst-1", null))
                    .andExpect(status().isOk());
        }
        assertEquals(0, leftForLater.size());
        clearInvocations(messages);

        filtersWith(guardThatReadsOn("log", leftForLater::add)).perform(call(SEQUENCE, "inst-1", null))
                .andExpect(status().isOk()).andExpect(content().string("[\"u-other\",\"u-own\"]"));
        // The request has its answer, and the messages stored for the institute have not been read.
        verifyOnlyAllMessagesRead();
        assertEquals(List.of(), lines());
        assertEquals(1, leftForLater.size());

        leftForLater.get(0).run();
        verify(messages).findUserIdsByAdjacentMessagePairOfInstitute("inst-1", OUT, "Challenge", IN, "I'm in");
        assertEquals(List.of(OTHERS_IN_THE_SEQUENCE), lines());
    }

    @Test
    void inLogModeAComparisonThatWaitsHoldsNoRequest() throws Exception {
        SlowRead slow = new SlowRead();
        answered(List.of("u-other", "u-own"), List.of("u-own"));
        when(messages.findUserIdsByAdjacentMessagePairOfInstitute("inst-1", OUT, "Challenge", IN, "I'm in"))
                .thenAnswer(read -> slow.answer(List.of("u-own")));
        assertReadOnItsOwnThreadForOneRequestAtATime(call(SEQUENCE, "inst-1", null), "[\"u-other\",\"u-own\"]", slow,
                OTHERS_IN_THE_SEQUENCE);
        verify(messages, times(1)).findUserIdsByAdjacentMessagePairOfInstitute(any(), any(), any(), any(), any());
    }

    @Test
    void whenNoMessageCanBeReadTheSequenceFilterFailsAsWithoutAnInstitute() throws Exception {
        when(messages.findUserIdsByAdjacentMessagePair(any(), any(), any(), any()))
                .thenThrow(new IllegalStateException("no connection"));
        for (String instituteId : new String[] {null, "inst-1"}) {
            filtersIn("log").perform(call(SEQUENCE, instituteId, null)).andExpect(status().is5xxServerError());
        }
        verifyOnlyAllMessagesRead();
        assertEquals(List.of(), lines());
    }

    @Test
    void aSequenceWithoutItsTextsIsAnsweredWithAnEmptyListInEveryMode() throws Exception {
        for (String mode : List.of("off", "log", "enforce")) {
            for (String missing : List.of("\"anchorMessageBody\":\"Challenge\"", "\"reactionMessageBody\":\"I'm in\"")) {
                filtersIn(mode).perform(call(SEQUENCE, "inst-1", null).content("{" + missing + "}"))
                        .andExpect(status().isOk()).andExpect(content().string("[]"));
            }
        }
        verifyNoInteractions(messages);
        assertEquals(List.of(), lines());
    }

    @Test
    void readingTheInstitutesMessagesWritesNoLineOfItsOwn() throws Exception {
        answered(List.of("u-own"), List.of("u-own"));
        Logger service = (Logger) LoggerFactory.getLogger(CombotMessagingService.class);
        ListAppender<ILoggingEvent> written = new ListAppender<>();
        service.setLevel(Level.ALL);
        written.start();
        service.addAppender(written);
        try {
            for (String request : List.of(body(SEQUENCE, null), "{}")) {
                filtersIn("log").perform(call(SEQUENCE, null, null).content(request)).andExpect(status().isOk());
                List<String> withoutAnInstitute = written.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
                assertFalse(withoutAnInstitute.isEmpty());
                written.list.clear();
                filtersIn("log").perform(call(SEQUENCE, "inst-1", null).content(request)).andExpect(status().isOk());
                assertEquals(withoutAnInstitute, written.list.stream().map(ILoggingEvent::getFormattedMessage).toList());
                written.list.clear();
                filtersIn("enforce").perform(call(SEQUENCE, "inst-1", null).content(request)).andExpect(status().isOk());
                assertEquals(0, written.list.size());
            }
        } finally {
            service.detachAppender(written);
            service.setLevel(null);
        }
    }

    // ── the setting ───────────────────────────────────────────────────────────

    @Test
    void anyOtherValueIsReadAsLogAndTheValueInForceIsWrittenAtStartup() throws Exception {
        List<String> expected = new ArrayList<>();
        Map<String, String> read = new LinkedHashMap<>();
        read.put("off", "off");
        read.put(" ENFORCE ", "enforce");
        read.put("Log", "log");
        read.put("", "log");
        read.put("true", "log");
        read.put(null, "log");
        for (Map.Entry<String, String> value : read.entrySet()) {
            ReflectionTestUtils.invokeMethod(new MessageFilterChannelGuard(channels, value.getKey()), "logSetting");
            expected.add("Message filters asked for one institute: message-filters.own-channel.mode=" + value.getValue() + ".");
        }
        assertEquals(expected, lines());
        assertTrue(logs.list.stream().allMatch(event -> event.getLevel() == Level.INFO));
    }

    @Test
    void theDeploymentStartsInLogMode() throws Exception {
        Properties declared = new Properties();
        try (InputStream in = getClass().getResourceAsStream("/application.properties")) {
            declared.load(in);
        }
        assertEquals("${MESSAGE_FILTERS_OWN_CHANNEL_MODE:log}", declared.getProperty("message-filters.own-channel.mode"));
        Value injected = (Value) MessageFilterChannelGuard.class.getConstructors()[0].getParameterAnnotations()[1][0];
        assertEquals("${message-filters.own-channel.mode:log}", injected.value());
    }
}
