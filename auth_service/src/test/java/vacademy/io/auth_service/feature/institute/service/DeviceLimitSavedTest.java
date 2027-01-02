package vacademy.io.auth_service.feature.institute.service;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.Mockito;
import org.slf4j.LoggerFactory;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.auth_service.feature.institute.entity.InstituteSettings;
import vacademy.io.auth_service.feature.institute.repository.InstituteSettingsRepository;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** A saved device limit replaces the stored one, keeps the other settings, and is logged when it changes them. */
class DeviceLimitSavedTest {

    private final InstituteSettingsRepository rows = Mockito.mock(InstituteSettingsRepository.class);
    private final InstituteSettingsService service = Mockito.mock(InstituteSettingsService.class, Mockito.CALLS_REAL_METHODS);
    private final Logger logger = (Logger) LoggerFactory.getLogger(InstituteSettingsService.class);
    private final ListAppender<ILoggingEvent> lines = new ListAppender<>();

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(service, "instituteSettingsRepository", rows);
        logger.setLevel(Level.INFO);
        lines.start();
        logger.addAppender(lines);
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(lines);
        logger.setLevel(null);
    }

    @ParameterizedTest
    @CsvSource(delimiter = ';', quoteCharacter = '^', value = {
            "{\"a\": 1, \"max_active_sessions\": 1};     {\"a\": 1, \"max_active_sessions\": 5}",
            "{\"max_active_sessions\": \"1\", \"a\": 1}; {\"max_active_sessions\": 5, \"a\": 1}",
            "{\"max_active_sessions\": -1, \"a\": 1};    {\"max_active_sessions\": 5, \"a\": 1}",
            "{\"max_active_sessions\": \"-1\"};          {\"max_active_sessions\": 5}",
            "{\"a\": 1};                                 {\"a\": 1, \"max_active_sessions\": 5}",
            "{};                                         {\"max_active_sessions\": 5}" })
    void theNumberIsReplacedAndTheChangeLogged(String stored, String after) {
        InstituteSettings row = stored(stored);

        service.updateMaxActiveSessions("inst-1", 5, "user-1");

        assertEquals(after, row.getSettingsJson());
        Mockito.verify(rows).save(row);
        assertEquals(1, changes().size());
    }

    @Test
    void savingTheSameNumberLogsNoChange() {
        InstituteSettings row = stored("{\"max_active_sessions\": 5}");

        service.updateMaxActiveSessions("inst-1", 5, "user-1");

        assertEquals("{\"max_active_sessions\": 5}", row.getSettingsJson());
        assertEquals(List.of(), changes());
    }

    private InstituteSettings stored(String json) {
        InstituteSettings row = InstituteSettings.builder().instituteId("inst-1").settingsJson(json).build();
        Mockito.when(rows.findByInstituteId("inst-1")).thenReturn(Optional.of(row));
        return row;
    }

    private List<String> changes() {
        return lines.list.stream().map(ILoggingEvent::getFormattedMessage)
                .filter(m -> m.startsWith("Updated max_active_sessions")).toList();
    }
}
