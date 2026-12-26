package vacademy.io.assessment_service.features.learner_assessment.scope;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.Arrays;
import java.util.Collection;
import java.util.List;

/** Callers and captured log lines for the tests of this package. */
final class ScopeFixtures {

    static final String A = "aaaaaaaa-0000-4000-8000-00000000000a";
    static final String B = "bbbbbbbb-0000-4000-8000-00000000000b";
    static final List<String> MODES = List.of("off", "log", "enforce");

    private ScopeFixtures() {
    }

    /** A caller as the sign-in filter builds one: the user id is set, the entity id is not. */
    static CustomUserDetails user(String id, String... authorities) {
        User user = new User();
        user.setId(id);
        user.setUsername(id);
        user.setRootUser(true);
        return new CustomUserDetails(user, A, List.of()) {
            @Override
            public Collection<? extends GrantedAuthority> getAuthorities() {
                return Arrays.stream(authorities).map(SimpleGrantedAuthority::new).toList();
            }
        };
    }

    /** A caller whose user id cannot be read: an error inside a check, whatever the check is. */
    static CustomUserDetails unreadableUser() {
        User user = new User();
        user.setId("u-1");
        user.setUsername("u-1");
        return new CustomUserDetails(user, A, List.of()) {
            @Override
            public String getUserId() {
                throw new IllegalStateException("broken");
            }
        };
    }

    /** A memory of written lines that cannot be used. */
    static ScopeLines brokenLines() {
        return new ScopeLines() {
            @Override
            boolean first(String marker, String... parts) {
                throw new IllegalStateException("broken");
            }
        };
    }

    /** The lines one class writes while a test runs. */
    static final class Lines implements AutoCloseable {

        private final Logger logger;
        private final ListAppender<ILoggingEvent> appender = new ListAppender<>();

        Lines(Class<?> writer) {
            this(writer.getName());
        }

        /** The lines of a logger and of every logger below it. */
        Lines(String loggerName) {
            logger = (Logger) LoggerFactory.getLogger(loggerName);
            appender.start();
            logger.addAppender(appender);
        }

        /** Every line written, oldest first. */
        List<String> all() {
            return appender.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
        }

        /** The lines written while requests were answered: everything but the startup line of a switch. */
        List<String> answering() {
            return all().stream().filter(line -> !line.matches("[a-z.-]+\\.mode=.*")).toList();
        }

        /** The lines that start with the marker. */
        List<String> of(String marker) {
            return all().stream().filter(line -> line.startsWith(marker + " ")).toList();
        }

        List<Level> levelsOf(String marker) {
            return appender.list.stream().filter(e -> e.getFormattedMessage().startsWith(marker + " "))
                    .map(ILoggingEvent::getLevel).toList();
        }

        void clear() {
            appender.list.clear();
        }

        @Override
        public void close() {
            logger.detachAppender(appender);
        }
    }
}
