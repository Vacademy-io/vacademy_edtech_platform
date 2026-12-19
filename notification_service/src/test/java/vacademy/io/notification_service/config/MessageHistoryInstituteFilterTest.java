package vacademy.io.notification_service.config;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.test.context.ContextConfiguration;
import vacademy.io.notification_service.config.MessageHistoryInstituteFilter.Lookup;
import vacademy.io.notification_service.features.notification_log.entity.NotificationLog;
import vacademy.io.notification_service.features.notification_log.repository.NotificationLogRepository;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Runs the real queries: the rule lives in them when enforcing. */
@DataJpaTest(properties = {
        "spring.flyway.enabled=false",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.datasource.url=jdbc:h2:mem:messagehistory;MODE=PostgreSQL",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect"
})
@ContextConfiguration(classes = MessageHistoryInstituteFilterTest.Config.class)
class MessageHistoryInstituteFilterTest {

    /** Carries no stereotype, so the other tests of this package do not pick it up. */
    @EnableAutoConfiguration
    @EntityScan(basePackageClasses = NotificationLog.class)
    @EnableJpaRepositories(basePackageClasses = NotificationLogRepository.class)
    static class Config {
    }

    private static final String PROP = "security.message-history.institute-filter.mode";
    private static final Instant DAY = Instant.parse("2026-01-01T00:00:00Z");

    @Autowired
    private NotificationLogRepository repository;

    private int sequence;

    @BeforeEach
    void rows() {
        // one person known to two institutes
        row("shared@x", "u-shared", "EMAIL", "inst-1", "WORKFLOW", "own");
        row("shared@x", "u-shared", "EMAIL", "inst-2", "WORKFLOW", "theirs");
        row("shared@x", "u-shared", "EMAIL", null, "WORKFLOW", "unknown");
        // one person known to one institute only
        row("sole@x", "u-sole", "EMAIL", "inst-1", "WORKFLOW", "own");
        row("sole@x", "u-sole", "EMAIL", null, null, "old own");
        row("sole@x", "u-sole", "EMAIL", "", "ADMIN_CORE", "old own");
        row("sole@x", "u-sole", "EMAIL", null, "OTP_SERVICE", "code");
        row("9100", "u-sole", "WHATSAPP_MESSAGE_INCOMING", "inst-1", "WA", "own");
        row("9100", "u-sole", "WHATSAPP_MESSAGE_INCOMING", "inst-2", "WA", "theirs");
        // nothing recorded at all
        row("none@x", "u-none", "EMAIL", null, "WORKFLOW", "unknown");
    }

    @AfterEach
    void reset() {
        System.clearProperty(PROP);
    }

    private NotificationLog row(String channel, String user, String type, String institute, String source, String body) {
        NotificationLog n = new NotificationLog();
        n.setChannelId(channel);
        n.setUserId(user);
        n.setNotificationType(type);
        n.setInstituteId(institute);
        n.setSource(source);
        n.setBody(body);
        n.setNotificationDate(DAY.plusSeconds(sequence++));
        return repository.save(n);
    }

    private Page<NotificationLog> read(Lookup lookup, String institute, int size) {
        return MessageHistoryInstituteFilter.page("r", repository, lookup, institute, PageRequest.of(0, size),
                () -> repository.findAll(PageRequest.of(0, size)));
    }

    private static List<String> bodies(Page<NotificationLog> page) {
        return page.getContent().stream().map(NotificationLog::getBody).toList();
    }

    private static Lookup mail(String address) {
        return Lookup.ofChannels(Map.of(address, List.of("EMAIL")), null, null);
    }

    @Test
    void logAndOffReturnWhatTheUnlimitedQueryReturns() {
        for (String mode : List.of("log", "off")) {
            System.setProperty(PROP, mode);
            assertEquals(10, read(mail("shared@x"), "inst-1", 20).getTotalElements());
        }
    }

    @Test
    void noInstituteToLimitToMeansNoLimit() {
        System.setProperty(PROP, "enforce");
        assertEquals(10, read(mail("shared@x"), null, 20).getTotalElements());
    }

    @Test
    void aSharedAddressShowsOnlyRowsRecordedForTheInstitute() {
        System.setProperty(PROP, "enforce");
        assertEquals(List.of("own"), bodies(read(mail("shared@x"), "inst-1", 20)));
        assertEquals(List.of("theirs"), bodies(read(mail("shared@x"), "inst-2", 20)));
        assertEquals(List.of(), bodies(read(mail("shared@x"), "inst-3", 20)));
    }

    @Test
    void olderRowsStayVisibleToTheOnlyInstituteTheyCanBelongTo() {
        System.setProperty(PROP, "enforce");
        assertEquals(List.of("old own", "old own", "own"), bodies(read(mail("sole@x"), "inst-1", 20)));
        assertEquals(List.of(), bodies(read(mail("sole@x"), "inst-2", 20)));
        assertEquals(List.of(), bodies(read(mail("none@x"), "inst-1", 20)));
    }

    @Test
    void pagesStayFullAndTheTotalCountsOnlyWhatIsShown() {
        System.setProperty(PROP, "enforce");
        Page<NotificationLog> page = read(mail("sole@x"), "inst-1", 2);
        assertEquals(2, page.getContent().size());
        assertEquals(3, page.getTotalElements());
    }

    @Test
    void addressAndPhoneAreJudgedSeparately() {
        System.setProperty(PROP, "enforce");
        Lookup both = Lookup.ofChannels(Map.of("sole@x", List.of("EMAIL"),
                "9100", List.of("WHATSAPP_MESSAGE_INCOMING")), null, null);
        assertEquals(List.of("own", "old own", "old own", "own"), bodies(read(both, "inst-1", 20)));
        assertEquals(List.of("theirs"), bodies(read(both, "inst-2", 20)));
    }

    @Test
    void userLookupAndDatesFollowTheSameRule() {
        System.setProperty(PROP, "enforce");
        assertEquals(List.of("own"), bodies(read(Lookup.ofUser("u-shared", List.of("EMAIL"), null, null), "inst-1", 20)));
        assertEquals(List.of(), bodies(read(Lookup.ofUser("u-shared", List.of("EMAIL"),
                DAY.plusSeconds(1), DAY.plusSeconds(99)), "inst-1", 20)));
        assertEquals(List.of("own"), bodies(read(Lookup.ofUser("u-shared", List.of("EMAIL"),
                null, DAY.plusSeconds(0)), "inst-1", 20)));
    }

    @Test
    void aSingleMessageFollowsTheSameRule() {
        NotificationLog theirs = row("shared@x", null, "EMAIL", "inst-2", "WORKFLOW", "t");
        NotificationLog unknown = row("shared@x", null, "EMAIL", null, "WORKFLOW", "t");
        NotificationLog old = row("sole@x", null, "EMAIL", null, "WORKFLOW", "t");
        NotificationLog code = row("sole@x", null, "EMAIL", null, "OTP_SERVICE", "t");
        System.setProperty(PROP, "log");
        assertFalse(MessageHistoryInstituteFilter.hideSingle("r", repository, theirs, "inst-1"));
        System.setProperty(PROP, "enforce");
        assertTrue(MessageHistoryInstituteFilter.hideSingle("r", repository, theirs, "inst-1"));
        assertTrue(MessageHistoryInstituteFilter.hideSingle("r", repository, unknown, "inst-1"));
        assertTrue(MessageHistoryInstituteFilter.hideSingle("r", repository, code, "inst-1"));
        assertFalse(MessageHistoryInstituteFilter.hideSingle("r", repository, old, "inst-1"));
        assertFalse(MessageHistoryInstituteFilter.hideSingle("r", repository, theirs, "inst-2"));
        assertFalse(MessageHistoryInstituteFilter.hideSingle("r", repository, theirs, null));
    }
}
