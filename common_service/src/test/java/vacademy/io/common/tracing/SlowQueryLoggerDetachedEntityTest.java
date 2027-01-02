package vacademy.io.common.tracing;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.hibernate.LazyInitializationException;
import org.hibernate.collection.spi.PersistentSet;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;
import vacademy.io.common.auth.entity.RefreshToken;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.health.service.SlowQueryRegistry;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Logging a slow call never fails the call. A token refresh did: renewing the login detaches its
 * user, and printing that user for the slow-call line read its unloaded roles.
 * Runs the real aspect over a proxied bean with a 0 ms threshold, so every call is logged.
 */
class SlowQueryLoggerDetachedEntityTest {

    private ListAppender<ILoggingEvent> appender;
    private Logger logbackLogger;
    private SampleLoginService service;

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
        AspectJProxyFactory factory = new AspectJProxyFactory(new SampleLoginService());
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
        return appender.list.get(0).getFormattedMessage();
    }

    /** A login whose user was read from the database and then detached, its roles never loaded. */
    private static RefreshToken detachedLogin() {
        User user = new User();
        user.setId("u1");
        user.setRoles(new PersistentSet<>());
        assertThrows(LazyInitializationException.class, () -> user.getRoles().size());
        return RefreshToken.builder().id("login-1").userInfo(user).build();
    }

    @Test
    void aSlowRenewalOfADetachedLoginStillAnswers() {
        assertEquals("renewed", service.renew(detachedLogin()));
        assertTrue(logged().contains("SampleLoginService.renew"));
    }

    @Test
    void aDetachedUserPrintsWithoutItsRoles() {
        assertTrue(detachedLogin().getUserInfo().toString().contains("u1"));
    }

    @Test
    void anArgumentThatCannotPrintItselfShowsItsClass() {
        assertEquals("done", service.take(new Unprintable()));
        assertTrue(logged().contains("Args: [Unprintable]"), logged());
    }

    @Test
    void anArrayHoldingOneDoesNotFailTheCall() {
        assertEquals("done", service.takeAll(new Unprintable[] { new Unprintable() }));
        logged();
    }

    @Test
    void theErrorOfAFailedCallIsNotReplaced() {
        assertThrows(IllegalStateException.class, () -> service.fail(new Unprintable()));
        assertTrue(logged().contains("IllegalStateException"), logged());
    }

    @Test
    void arraysPrintAsBefore() {
        assertEquals("[a, b]", new SlowQueryLogger().formatArg(new String[] { "a", "b" }));
    }

    static class Unprintable {
        @Override
        public String toString() {
            throw new LazyInitializationException("no Session");
        }
    }

    static class SampleLoginService {
        public String renew(RefreshToken login) {
            return "renewed";
        }

        public String take(Unprintable value) {
            return "done";
        }

        public String takeAll(Unprintable[] values) {
            return "done";
        }

        public String fail(Unprintable value) {
            throw new IllegalStateException("broken");
        }
    }
}
