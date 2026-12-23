package vacademy.io.admin_core_service.core.security;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.jdbc.DataSourceProperties;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * What {@link RecordInstituteResolver} reads of a class date, its institute and its recordings, run
 * against an in-memory database.
 */
class LiveSessionScheduleDbTest {

    private static final String URL = "jdbc:h2:mem:live_session_schedule;MODE=PostgreSQL;DB_CLOSE_DELAY=-1";
    private static final String RECORDINGS = "[{\"recordingId\":\"rec-1\"},{\"recordingId\":\"rec-2\"}]";

    private JdbcTemplate db;
    private RecordInstituteResolver records;

    @BeforeEach
    void setUp() {
        db = new JdbcTemplate(new DriverManagerDataSource(URL, "sa", ""));
        db.execute("DROP ALL OBJECTS");
        db.execute("CREATE TABLE live_session (id VARCHAR(255) PRIMARY KEY, institute_id VARCHAR(255))");
        db.execute("CREATE TABLE session_schedules "
                + "(id VARCHAR(255) PRIMARY KEY, session_id VARCHAR(255), provider_recordings_json TEXT)");
        db.update("INSERT INTO live_session VALUES ('class-1', 'inst-1'), ('class-2', 'inst-2'), ('class-3', NULL)");
        date("date-1", "class-1", RECORDINGS);
        date("date-2", "class-2", "[{\"recordingId\":\"rec-9\"}]");
        date("date-3", "class-3", null);
        date("date-4", "class-1", " ");

        DataSourceProperties database = new DataSourceProperties();
        database.setUrl(URL);
        database.setUsername("sa");
        database.setPassword("");
        records = new RecordInstituteResolver(database, 2, 5000);
    }

    @AfterEach
    void tearDown() {
        records.close();
        db.execute("SHUTDOWN");
    }

    private void date(String id, String classId, String recordings) {
        db.update("INSERT INTO session_schedules VALUES (?, ?, ?)", id, classId, recordings);
    }

    @Test
    @DisplayName("the recordings of a class date are the text stored with that date")
    void theRecordingsOfADate() {
        assertEquals(RECORDINGS, records.recordingsOfLiveSessionSchedule("date-1"));
        assertEquals("[{\"recordingId\":\"rec-9\"}]", records.recordingsOfLiveSessionSchedule("date-2"));
    }

    @Test
    @DisplayName("a date with no recordings, no such date and no id give none")
    void noRecordings() {
        for (String none : new String[]{"date-3", "date-4", "date-9", "", " ", null}) {
            assertNull(records.recordingsOfLiveSessionSchedule(none), "date: " + none);
        }
    }

    @Test
    @DisplayName("the institute of a class date is the one of its class")
    void theInstituteOfADate() {
        assertEquals(List.of("inst-1"), records.ofLiveSessionSchedule("date-1"));
        assertEquals(List.of("inst-2"), records.ofLiveSessionSchedule("date-2"));
        for (String none : new String[]{"date-3", "date-9", "", null}) {
            assertEquals(List.of(), records.ofLiveSessionSchedule(none), "date: " + none);
        }
    }

    @Test
    @DisplayName("a read that fails is thrown to whoever asked")
    void aReadThatFails() {
        db.execute("DROP TABLE session_schedules");
        assertThrows(RuntimeException.class, () -> records.recordingsOfLiveSessionSchedule("date-1"));
        assertThrows(RuntimeException.class, () -> records.ofLiveSessionSchedule("date-1"));
    }
}
