package vacademy.io.admin_core_service.core;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.slf4j.LoggerFactory;

import java.util.List;

/** Test support: what a class writes to its log from INFO up, until closed. */
public final class LogLines implements AutoCloseable {

    private final Logger logger;
    private final Level before;
    private final ListAppender<ILoggingEvent> events = new ListAppender<>();

    private LogLines(Class<?> writer) {
        logger = (Logger) LoggerFactory.getLogger(writer);
        before = logger.getLevel();
        logger.setLevel(Level.INFO);
        events.start();
        logger.addAppender(events);
    }

    public static LogLines of(Class<?> writer) {
        return new LogLines(writer);
    }

    /** Every line so far, each with its level: {@code "INFO text"}. */
    public List<String> all() {
        return events.list.stream().map(event -> event.getLevel() + " " + event.getFormattedMessage()).toList();
    }

    /** The lines that contain {@code word}. */
    public List<String> with(String word) {
        return all().stream().filter(line -> line.contains(word)).toList();
    }

    public void clear() {
        events.list.clear();
    }

    @Override
    public void close() {
        logger.detachAppender(events);
        logger.setLevel(before);
    }
}
