package vacademy.io.common.tracing;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;
import vacademy.io.common.health.service.SlowQueryRegistry;

import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The slow-call line keeps sensitive arguments out of logs: an argument is masked by its parameter
 * name (pin, rawPin, pan, panEncrypted, panHash, code, or a name holding secret / password / token /
 * otp / challenge / key and the like), an object is cut at its first field with such a name, and a
 * commerce field-cipher value ({@code cfc1:}) is masked by its shape. Other arguments print as before.
 * Runs the real aspect over a proxied bean with a 0 ms threshold, so every call is logged.
 */
class SlowQueryLoggerSensitiveArgsTest {

    private static final String PIN = "246810";
    private static final String CIPHER_VALUE = "cfc1:k1:AAAAsyntheticCipherValueForTestsOnlyBBBB";
    private static final String HASH = "ab".repeat(32);

    private ListAppender<ILoggingEvent> appender;
    private Logger logbackLogger;

    @BeforeEach
    void captureLog() {
        logbackLogger = (Logger) LoggerFactory.getLogger(SlowQueryLogger.class);
        appender = new ListAppender<>();
        appender.start();
        logbackLogger.addAppender(appender);
    }

    @AfterEach
    void releaseLog() {
        logbackLogger.detachAppender(appender);
    }

    private final SlowQueryRegistry registry = new SlowQueryRegistry();

    private <T> T proxied(T target) {
        TracingProperties props = new TracingProperties();
        props.setSlowQueryThresholdMs(0);
        props.setCriticalQueryThresholdMs(Long.MAX_VALUE);
        SlowQueryLogger aspect = new SlowQueryLogger();
        setField(aspect, "tracingProperties", props);
        setField(aspect, "slowQueryRegistry", registry);
        AspectJProxyFactory factory = new AspectJProxyFactory(target);
        factory.setProxyTargetClass(true);
        factory.addAspect(aspect);
        return factory.getProxy();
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

    private String logged() {
        return appender.list.stream().map(ILoggingEvent::getFormattedMessage).collect(Collectors.joining("\n"));
    }

    @Test
    void slowServiceCallWithRawPinLogsNoPin() {
        SampleApprovalService service = proxied(new SampleApprovalService());
        service.approve("inst-1", null, "user-1", "user-1", PIN, "PERIOD_UNLOCK");
        service.setPin("inst-1", "user-1", PIN);

        String out = logged();
        assertEquals(2, appender.list.size(), out);
        assertFalse(out.contains(PIN), "the PIN must not be logged");
        assertTrue(out.contains("\"inst-1\"") && out.contains("\"PERIOD_UNLOCK\""), "other arguments still print");
    }

    @Test
    void slowRepositoryCallWithCipherValueAndHashLogsNeither() {
        SampleSecretRepository repository = proxied(new SampleSecretRepository());
        repository.upsert("row-1", "inst-1", "sup-1", CIPHER_VALUE, "k1", HASH, "1234", "user-1");

        String out = logged();
        assertEquals(1, appender.list.size(), out);
        assertFalse(out.contains("cfc1:"), "no cipher value");
        assertFalse(out.contains(HASH.substring(0, 16)), "no keyed-hash prefix");
        assertTrue(out.contains("\"sup-1\""), "other arguments still print");
    }

    @Test
    void cipherValueUnderANeutralNameIsMaskedByShape() {
        SampleSecretRepository repository = proxied(new SampleSecretRepository());
        repository.store(CIPHER_VALUE);
        assertFalse(logged().contains("cfc1:"));
        assertEquals("\"***\"", new SlowQueryLogger().formatArg(CIPHER_VALUE));
    }

    @Test
    void namesHoldingSecretPasswordOrTokenAreMasked() {
        SampleApprovalService service = proxied(new SampleApprovalService());
        service.connect("plain-value-1", "plain-value-2", "plain-value-3", "visible-value");
        String out = logged();
        assertFalse(out.contains("plain-value"), out);
        assertTrue(out.contains("\"visible-value\""), out);
    }

    @Test
    void anObjectIsCutAtItsFirstSensitiveField() {
        SampleSignInManager manager = proxied(new SampleSignInManager());
        manager.signIn(new SampleSignInRequest("amy", "Ab,c)d", "WEB"));

        String out = logged();
        assertEquals(1, appender.list.size(), out);
        assertTrue(out.contains("userName=amy, password=***"), out);
        assertFalse(out.contains("Ab") || out.contains("c)d"), "no part of the password, whatever it holds: " + out);
    }

    @Test
    void aFailedCallHidesTheSameFields() {
        SampleSignInManager manager = proxied(new SampleSignInManager());
        assertThrows(IllegalStateException.class,
                () -> manager.fail(new SampleSignInRequest("amy", "Abcdef", "WEB"), "482913", "chal-value"));

        String out = logged();
        assertTrue(out.contains("FAILED"), out);
        assertFalse(out.contains("Abcdef") || out.contains("482913") || out.contains("chal-value"), out);
    }

    @Test
    void oneTimeCodesChallengesAndKeysAreMaskedByName() {
        SampleSignInManager manager = proxied(new SampleSignInManager());
        manager.verify("hidden-1", "hidden-2", "hidden-3", "hidden-4", "hidden-5", "hidden-6", "IN", "411001");
        manager.verifyTyped("hidden-7", "hidden-8", "hidden-9", "hidden-a", "hidden-b");

        String out = logged();
        assertFalse(out.contains("hidden-"), out);
        assertTrue(out.contains("\"IN\"") && out.contains("\"411001\""), "country and pin codes still print: " + out);
    }

    @Test
    void anErrorTextCarriesNoValuesTheDatabaseQuotes() {
        assertEquals("IllegalStateException: null value in column \"email\" violates not-null constraint",
                SlowQueryLogger.errorText(new IllegalStateException(
                        "null value in column \"email\" violates not-null constraint\n"
                                + "  Detail: Failing row contains (u-1, amy, null, Abcdef).")));
        assertEquals("IllegalStateException: could not execute batch [Batch entry 0 was aborted: ERROR: duplicate key",
                SlowQueryLogger.errorText(new IllegalStateException(
                        "could not execute batch [Batch entry 0 insert into users (username, secret_hash) "
                                + "values (('amy'), ('Abcdef')) was aborted: ERROR: duplicate key")));
        assertEquals("IllegalStateException: refused for password=***",
                SlowQueryLogger.errorText(new IllegalStateException("refused for password=Abcdef")));
        assertEquals("IllegalStateException", SlowQueryLogger.errorText(new IllegalStateException()));
        assertEquals("IllegalStateException: 400: {\"password\":***",
                SlowQueryLogger.errorText(new IllegalStateException("400: {\"password\":\"Abcdef\"}")));
        for (String reason : new String[] {"Could not send the OTP: timed out", "status code: 500", "{\"code\":\"E17\"}"}) {
            assertEquals("IllegalStateException: " + reason, SlowQueryLogger.errorText(new IllegalStateException(reason)));
        }
        assertEquals("IllegalStateException: ".length() + 300,
                SlowQueryLogger.errorText(new IllegalStateException("x".repeat(5_000))).length());
    }

    @Test
    void theHealthPageGetsTheKindOfErrorOnly() {
        SampleSignInManager manager = proxied(new SampleSignInManager());
        assertThrows(IllegalStateException.class, () -> manager.failWith("No account for 9000000001"));

        assertEquals("IllegalStateException", registry.getRecent(1).get(0).getError());
        assertTrue(logged().contains("No account for"), "the log line still says what happened");
    }

    @Test
    void sensitiveFieldsInsideTextAreHidden() {
        SlowQueryLogger logger = new SlowQueryLogger();
        assertEquals("\"{\"user\":\"amy\",\"password\":***", logger.formatArg("{\"user\":\"amy\",\"password\":\"Abc\"}"));
        assertEquals("\"code=***", logger.formatArg("code=4f1c&state=x"));
        assertEquals("\"mapping=a, pincode=411001, countryCode=IN\"",
                logger.formatArg("mapping=a, pincode=411001, countryCode=IN"));
    }
}

/** Matches the service pointcut; parameter names come from the class file (-parameters). */
class SampleApprovalService {
    public String approve(String instituteId, String locationId, String requestedBy, String approverUserId,
                          String rawPin, String action) {
        return "ok";
    }

    public void setPin(String instituteId, String userId, String pin) {
    }

    public void connect(String clientSecret, String dbPassword, String refreshToken, String label) {
    }
}

/** Matches the repository pointcut. */
class SampleSecretRepository {
    public int upsert(String id, String instituteId, String supplierId, String panEncrypted, String keyId,
                      String panHash, String panLast4, String updatedBy) {
        return 1;
    }

    public void store(String value) {
    }
}

/** Matches the manager pointcut. */
class SampleSignInManager {
    public void signIn(SampleSignInRequest request) {
    }

    public void fail(SampleSignInRequest request, String code, String challengeValue) {
        throw new IllegalStateException("broken");
    }

    public void verify(String otp, String code, String loginCode, String challengeValue, String apiKey,
                       String signature, String countryCode, String pincode) {
    }

    public void verifyTyped(String rawCode, String presentedKey, String googleKey, String jwt, String authHeader) {
    }

    public void failWith(String text) {
        throw new IllegalStateException(text);
    }
}

/** Prints like a Lombok @Data class. */
class SampleSignInRequest {
    private final String userName;
    private final String password;
    private final String clientName;

    SampleSignInRequest(String userName, String password, String clientName) {
        this.userName = userName;
        this.password = password;
        this.clientName = clientName;
    }

    @Override
    public String toString() {
        return "SampleSignInRequest(userName=" + userName + ", password=" + password + ", clientName=" + clientName + ")";
    }
}
