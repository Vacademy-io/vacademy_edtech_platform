package vacademy.io.common.tracing;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;
import vacademy.io.common.health.service.SlowQueryRegistry;

import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * What a person wrote (a chat reply, a mail body, a caption, a note) is not part of the slow-call line: the
 * argument shows its length, an object is cut at the field that holds the text, and a sentence that states a
 * password is cut at that word under any argument name. Ids, types and error texts print as before.
 * Runs the real aspect over a proxied bean with a 0 ms threshold, so every call is logged.
 */
class SlowQueryLoggerWrittenTextTest {

    private static final String WORDS = "Dear Amy, see you at five";

    private ListAppender<ILoggingEvent> appender;
    private Logger logbackLogger;
    private SampleChatService service;

    @BeforeEach
    void setUp() {
        logbackLogger = (Logger) LoggerFactory.getLogger(SlowQueryLogger.class);
        appender = new ListAppender<>();
        appender.start();
        logbackLogger.addAppender(appender);

        TracingProperties props = new TracingProperties();
        props.setSlowQueryThresholdMs(0);
        props.setCriticalQueryThresholdMs(Long.MAX_VALUE);
        SlowQueryLogger aspect = new SlowQueryLogger();
        setField(aspect, "tracingProperties", props);
        setField(aspect, "slowQueryRegistry", new SlowQueryRegistry());
        AspectJProxyFactory factory = new AspectJProxyFactory(new SampleChatService());
        factory.setProxyTargetClass(true);
        factory.addAspect(aspect);
        service = factory.getProxy();
    }

    private static void setField(Object target, String name, Object value) {
        try {
            java.lang.reflect.Field field = target.getClass().getDeclaredField(name);
            field.setAccessible(true);
            field.set(target, value);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    @AfterEach
    void releaseLog() {
        logbackLogger.detachAppender(appender);
    }

    private String logged() {
        assertEquals(1, appender.list.size(), "one line per call");
        return appender.list.stream().map(ILoggingEvent::getFormattedMessage).collect(Collectors.joining("\n"));
    }

    @Test
    void aReplyShowsItsLengthAndTheOtherArgumentsPrint() {
        service.sendReply("100200", WORDS, "inst-1", "user-1");

        String out = logged();
        assertTrue(out.endsWith("Args: [\"100200\", (25 characters), \"inst-1\", \"user-1\"]"), out);
    }

    @Test
    void aReplyThatFailsHidesTheTextToo() {
        assertThrows(IllegalStateException.class, () -> service.fail("100200", WORDS));

        String out = logged();
        assertTrue(out.contains("FAILED") && out.contains("(25 characters)"), out);
        assertFalse(out.contains("Amy"), out);
    }

    @Test
    void bodiesCaptionsAndNotesShowTheirLength() {
        service.write(WORDS, WORDS, WORDS, WORDS, WORDS, null);

        String out = logged();
        assertFalse(out.contains("Dear"), out);
        assertTrue(out.endsWith("Args: [(25 characters), (25 characters), (25 characters), (25 characters), (25 characters), null]"), out);
    }

    @Test
    void idsTypesAndErrorTextsPrintAsBefore() {
        service.names("msg-1", "image/png", "chat", "note-1", "Timed out");

        String out = logged();
        assertTrue(out.endsWith("Args: [\"msg-1\", \"image/png\", \"chat\", \"note-1\", \"Timed out\"]"), out);
    }

    @Test
    void anObjectIsCutAtTheFieldThatHoldsTheText() {
        service.store(new SampleMessage("msg-1", "chat", WORDS));

        String out = logged();
        assertTrue(out.contains("messageId=msg-1, context=chat, messageBody=***"), out);
        assertFalse(out.contains("Dear"), out);
    }

    @ParameterizedTest
    @ValueSource(strings = {"Your password is Zebra#42", "password for amy is Zebra#42", "Password: Zebra#42", "*Password*: Zebra#42",
            "_Password_ - Zebra#42", "PWD Zebra#42", "pass word = Zebra#42", "passwd\nZebra#42", "the password Zebra#42 is new"})
    void aSentenceIsCutAtThePasswordUnderAnyName(String sentence) {
        service.title(sentence);

        String out = logged();
        assertFalse(out.contains("Zebra") || out.contains("#42"), out);
        assertTrue(out.toLowerCase().contains("pass") || out.toLowerCase().contains("pwd"), "the start still prints: " + out);
    }

    @Test
    void aFieldThatIsAlreadyHiddenIsNotCutAgain() {
        assertEquals("Row(userName=amy, password=***", new SlowQueryLogger().formatArg("Row(userName=amy, password=Zebra)").substring(1));
    }

    @ParameterizedTest
    @ValueSource(strings = {"PASSWORD_CHANGED", "password-reset-mail", "reset-password", "forgot_password_link", "Compass word list", "passwords"})
    void aLabelThatOnlyHoldsTheWordPrintsWhole(String label) {
        service.title(label);

        assertTrue(logged().endsWith("Args: [\"" + label + "\"]"), logged());
    }

    static class SampleChatService {
        public void sendReply(String phone, String text, String instituteId, String repliedBy) {
        }

        public void fail(String phone, String text) {
            throw new IllegalStateException("not sent");
        }

        public void write(String body, String htmlBody, String caption, String customerNote, String reply_text, String message) {
        }

        public void names(String messageId, String contentType, String context, String noteId, String errorMessage) {
        }

        public void store(SampleMessage row) {
        }

        public void title(String title) {
        }
    }

    record SampleMessage(String messageId, String context, String messageBody) {
        @Override
        public String toString() {
            return "Row(messageId=" + messageId + ", context=" + context + ", messageBody=" + messageBody + ")";
        }
    }
}
