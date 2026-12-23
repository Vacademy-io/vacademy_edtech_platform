package vacademy.io.notification_service.features.notification_log;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import jakarta.persistence.QueryHint;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.data.jpa.repository.QueryHints;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.notification_service.features.combot.repository.ChannelToInstituteMappingRepository;
import vacademy.io.notification_service.features.combot.service.MessageFilterChannelGuard;
import vacademy.io.notification_service.features.notification_log.entity.NotificationLog;
import vacademy.io.notification_service.features.notification_log.repository.NotificationLogRepository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Random;
import java.util.TreeSet;
import java.util.concurrent.Executor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

/**
 * The two statements behind filter-adjacent-sequence, over all messages and over those stored for one
 * institute, on rows of several institutes and of none.
 */
@DataJpaTest(properties = {
        "spring.flyway.enabled=false",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        // This database, in its PostgreSQL mode, and not the one the test slice would bring.
        "spring.test.database.replace=none",
        "spring.datasource.url=jdbc:h2:mem:adjacentpair;MODE=PostgreSQL",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect"
})
@ContextConfiguration(classes = AdjacentMessagePairQueryTest.Config.class)
class AdjacentMessagePairQueryTest {

    /** Carries no stereotype, so the other tests of this package do not pick it up. */
    @EnableAutoConfiguration
    @EntityScan(basePackageClasses = NotificationLog.class)
    @EnableJpaRepositories(basePackageClasses = NotificationLogRepository.class)
    static class Config {
    }

    private static final String OUT = "WHATSAPP_MESSAGE_OUTGOING";
    private static final String IN = "WHATSAPP_MESSAGE_INCOMING";
    private static final Instant START = Instant.parse("2026-01-01T00:00:00Z");

    @Autowired
    private NotificationLogRepository repository;
    @Autowired
    private JdbcTemplate db;

    private int stored;

    /** One message, a second after the one before it. */
    private void message(String phone, String user, String type, String institute, String body) {
        db.update("INSERT INTO notification_log (id, channel_id, user_id, notification_type, institute_id, body, created_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?)",
                "message-" + ++stored, phone, user, type, institute, body, Timestamp.from(START.plusSeconds(stored)));
    }

    private void sent(String phone, String user, String institute) {
        message(phone, user, OUT, institute, "Season 5 Challenge");
    }

    private void answered(String phone, String institute) {
        message(phone, null, IN, institute, "I'm in");
    }

    private List<String> all() {
        return repository.findUserIdsByAdjacentMessagePair(OUT, "Challenge", IN, "I'm in");
    }

    private List<String> of(String institute) {
        return repository.findUserIdsByAdjacentMessagePairOfInstitute(institute, OUT, "Challenge", IN, "I'm in");
    }

    private static List<String> sorted(List<String> people) {
        assertEquals(people.size(), new TreeSet<>(people).size(), "somebody is named twice");
        return List.copyOf(new TreeSet<>(people));
    }

    @Test
    void anInstituteGetsThePeopleOfItsOwnMessages() {
        sent("phone-1", "u-1", "inst-1");
        answered("phone-1", "inst-1");
        sent("phone-2", "u-2", "inst-2");
        answered("phone-2", "inst-2");
        // The first message came from the one institute, the answer went to the other.
        sent("phone-3", "u-3", "inst-1");
        answered("phone-3", "inst-2");
        // Got it, and did not answer.
        sent("phone-4", "u-4", "inst-1");
        // Stored for no institute: the message, the answer, or both.
        sent("phone-5", "u-5", null);
        answered("phone-5", "inst-1");
        sent("phone-6", "u-6", "inst-1");
        answered("phone-6", null);
        sent("phone-7", "u-7", null);
        answered("phone-7", null);

        assertEquals(List.of("u-1", "u-2", "u-3", "u-5", "u-6", "u-7"), sorted(all()));
        assertEquals(List.of("u-1"), of("inst-1"));
        assertEquals(List.of("u-2"), of("inst-2"));
        assertEquals(List.of(), of("inst-3"));
        assertEquals(List.of(), of(""));
    }

    @Test
    void onlyAMessageOfTheSameInstituteComesBetween() {
        // Another institute, or none, sent the same words between the message and the answer.
        sent("phone-1", "u-1", "inst-1");
        sent("phone-1", "u-1-elsewhere", "inst-2");
        answered("phone-1", "inst-1");
        sent("phone-2", "u-2", "inst-1");
        sent("phone-2", "u-2-nowhere", null);
        answered("phone-2", "inst-1");
        // The institute itself repeated them: the answer is to the last one.
        sent("phone-3", "u-3-first", "inst-1");
        sent("phone-3", "u-3-last", "inst-1");
        answered("phone-3", "inst-1");

        assertEquals(List.of("u-1-elsewhere", "u-2-nowhere", "u-3-last"), sorted(all()));
        assertEquals(List.of("u-1", "u-2", "u-3-last"), sorted(of("inst-1")));
        assertEquals(List.of(), of("inst-2"));
    }

    /** Whatever is stored, an institute gets what all messages would say if only its own were there. */
    @Test
    void anInstitutesAnswerIsThatOfItsOwnMessagesAlone() {
        String[] institutes = {"inst-1", "inst-1", "inst-2", null, ""};
        Random random = new Random(11);
        int others = 0;
        int named = 0;
        for (int table = 0; table < 40; table++) {
            db.update("DELETE FROM notification_log");
            for (int i = 0; i < 60; i++) {
                String phone = "phone-" + random.nextInt(8);
                String institute = institutes[random.nextInt(institutes.length)];
                switch (random.nextInt(5)) {
                    case 0, 1 -> message(phone, random.nextInt(9) == 0 ? null : "u-" + random.nextInt(12), OUT, institute,
                            random.nextInt(6) == 0 ? "Another template" : "Season 5 Challenge");
                    case 2, 3 -> message(phone, null, IN, institute, random.nextInt(6) == 0 ? "Not me" : "I'm in");
                    default -> message(phone, "u-" + random.nextInt(12), "EMAIL", institute, "Season 5 Challenge");
                }
            }
            List<String> everybody = sorted(all());
            List<String> own = sorted(of("inst-1"));
            db.update("DELETE FROM notification_log WHERE institute_id IS NULL OR institute_id <> 'inst-1'");
            assertEquals(sorted(all()), own, "table " + table);
            others += everybody.equals(own) ? 0 : 1;
            named += own.isEmpty() ? 0 : 1;
        }
        assertTrue(others > 30 && named > 30, others + " tables with other people, " + named + " with own ones");
    }

    @Test
    void theAnswerAndTheLineForTheseRowsInEachMode() {
        Logger logger = (Logger) LoggerFactory.getLogger(MessageFilterChannelGuard.class);
        ListAppender<ILoggingEvent> logs = new ListAppender<>();
        logger.setLevel(Level.INFO);
        logs.start();
        logger.addAppender(logs);
        try {
            sent("phone-1", "u-1", "inst-1");
            answered("phone-1", "inst-1");
            // Nobody but its own people so far.
            assertEquals(List.of("u-1"), people("off", "inst-1"));
            assertEquals(List.of("u-1"), people("log", "inst-1"));
            assertEquals(List.of("u-1"), people("enforce", "inst-1"));
            assertEquals(0, logs.list.size());

            // Then somebody of another institute, or somebody whose messages no institute is stored with.
            for (String institute : new String[] {"inst-2", null}) {
                sent("phone-2", "u-2", institute);
                answered("phone-2", institute);
                assertEquals(List.of("u-1", "u-2"), people("off", "inst-1"));
                assertEquals(0, logs.list.size());
                assertEquals(List.of("u-1", "u-2"), people("log", "inst-1"));
                assertEquals(List.of("MESSAGE_FILTER_OTHER_CHANNEL instituteId=inst-1 route=sequence mode=log"),
                        logs.list.stream().map(ILoggingEvent::getFormattedMessage).toList());
                logs.list.clear();
                assertEquals(List.of("u-1"), people("enforce", "inst-1"));
                assertEquals(0, logs.list.size());
                db.update("DELETE FROM notification_log WHERE channel_id = 'phone-2'");
            }
        } finally {
            logger.detachAppender(logs);
            logger.setLevel(null);
        }
    }

    /** Log mode reads the institute's messages at once here: the rows are those of the test's transaction. */
    private List<String> people(String mode, String institute) {
        MessageFilterChannelGuard guard =
                new MessageFilterChannelGuard(mock(ChannelToInstituteMappingRepository.class), mode);
        ReflectionTestUtils.setField(guard, "afterTheAnswer", (Executor) Runnable::run);
        return sorted(guard.peopleOf("sequence", institute, this::all, this::of));
    }

    /** Enforce mode answers with it and log mode compares with it: neither keeps a connection for longer. */
    @Test
    void theStatementForOneInstituteIsCancelledAfterTenSeconds() throws Exception {
        QueryHint[] hints = NotificationLogRepository.class.getMethod("findUserIdsByAdjacentMessagePairOfInstitute",
                String.class, String.class, String.class, String.class, String.class).getAnnotation(QueryHints.class).value();
        assertEquals(1, hints.length);
        assertEquals("jakarta.persistence.query.timeout", hints[0].name());
        assertEquals("10000", hints[0].value());
    }
}
