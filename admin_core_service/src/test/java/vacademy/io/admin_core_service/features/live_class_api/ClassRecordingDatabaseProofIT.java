package vacademy.io.admin_core_service.features.live_class_api;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.admin_core_service.features.live_class_api.ClassRecordingRepository.ClassPage;
import vacademy.io.admin_core_service.features.live_class_api.ClassRecordingRepository.ClassRow;
import vacademy.io.admin_core_service.features.live_class_api.ClassRecordingRepository.Filter;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The repository's SQL on a real Postgres. Needs an empty scratch database:
 * {@code RECORDINGS_IT_JDBC_URL=jdbc:postgresql://localhost:5432/x?user=…}.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@EnabledIfEnvironmentVariable(named = "RECORDINGS_IT_JDBC_URL", matches = "jdbc:postgresql:.+")
class ClassRecordingDatabaseProofIT {

    private static final Filter ALL = new Filter(null, null, null, null, null);

    private EntityManagerFactory emf;
    private EntityManager em;
    private JdbcTemplate db;
    private final ClassRecordingRepository repo = new ClassRecordingRepository();

    @BeforeAll
    void setUp() {
        DriverManagerDataSource ds = new DriverManagerDataSource(System.getenv("RECORDINGS_IT_JDBC_URL"));
        db = new JdbcTemplate(ds);
        db.execute("""
                CREATE TABLE live_session (id varchar(255) PRIMARY KEY, institute_id varchar(255), title text,
                    subject text, status varchar(50), link_type varchar(255), timezone varchar(255));
                CREATE TABLE session_schedules (id varchar(255) PRIMARY KEY, session_id varchar(255), meeting_date date,
                    start_time time, last_entry_time time, link_type varchar(255), status varchar(50),
                    provider_recordings_json text);
                CREATE TABLE live_session_participants (id serial, session_id varchar(255), source_type varchar(50),
                    source_id varchar(255));
                CREATE TABLE package (id varchar(255), package_name varchar(255));
                CREATE TABLE level (id varchar(255), level_name varchar(255));
                CREATE TABLE session (id varchar(255), session_name varchar(255));
                CREATE TABLE package_session (id varchar(255), package_id varchar(255), level_id varchar(255),
                    session_id varchar(255));
                INSERT INTO live_session VALUES
                    ('s1','inst-1','Physics','Waves','LIVE','bbb','Asia/Kolkata'),
                    ('s2','inst-1','Meet class',NULL,'LIVE','google meet',NULL),
                    ('s3','inst-1','Deleted',NULL,'DELETED','bbb',NULL),
                    ('s4','inst-2','Other school',NULL,'LIVE','bbb',NULL);
                INSERT INTO session_schedules VALUES
                    ('c1','s1','2026-12-01','18:00','19:00','bbb','LIVE','[{"recordingId":"r"}]'),
                    ('c2','s1','2026-12-02','18:00','19:00','UNKNOWN',NULL,'[{"recordingId":"r"}]'),
                    ('c3','s1','2026-12-03','18:00','19:00','bbb','LIVE','[]'),
                    ('c4','s1','2026-12-04','18:00','19:00','bbb','DELETED','[{"recordingId":"r"}]'),
                    ('c5','s2','2026-12-05','09:00',NULL,NULL,'LIVE','[{"recordingId":"r"}]'),
                    ('c6','s3','2026-12-06','09:00','10:00','bbb','LIVE','[{"recordingId":"r"}]'),
                    ('c7','s4','2026-12-07','09:00','10:00','bbb','LIVE','[{"recordingId":"r"}]');
                INSERT INTO package VALUES ('p1','Physics'); INSERT INTO level VALUES ('l1','Class 10');
                INSERT INTO session VALUES ('y1','2026'); INSERT INTO package_session VALUES ('b1','p1','l1','y1');
                INSERT INTO live_session_participants(session_id,source_type,source_id) VALUES
                    ('s1','BATCH','b1'), ('s1','BATCH','b1'), ('s1','USER','u1');
                """);
        LocalContainerEntityManagerFactoryBean f = new LocalContainerEntityManagerFactoryBean();
        f.setDataSource(ds);
        f.setPackagesToScan("vacademy.io.admin_core_service.features.live_class_api");
        f.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
        f.afterPropertiesSet();
        emf = f.getObject();
        em = emf.createEntityManager();
        ReflectionTestUtils.setField(repo, "em", em);
    }

    @AfterAll
    void tearDown() {
        if (em != null) em.close();
        if (emf != null) emf.close();
        db.execute("DROP TABLE live_session, session_schedules, live_session_participants, package, level, session, package_session");
    }

    private List<String> ids(Filter f) {
        ClassPage p = repo.findWithRecordings("inst-1", f, 0, 50);
        assertEquals(p.rows().size(), p.total());
        return p.rows().stream().map(ClassRow::classId).toList();
    }

    @Test
    void onlyThisInstitutesLiveClassesWithRecordingsNewestFirst() {
        assertEquals(List.of("c5", "c2", "c1"), ids(ALL));
    }

    @Test
    void eachFilterNarrows() {
        assertEquals(List.of("c2"), ids(new Filter(LocalDate.of(2026, 12, 2), LocalDate.of(2026, 12, 4), null, null, null)));
        assertEquals(List.of("c2", "c1"), ids(new Filter(null, null, "s1", null, null)));
        assertEquals(List.of("c2", "c1"), ids(new Filter(null, null, null, "b1", null)));
        assertEquals(List.of("c2", "c1"), ids(new Filter(null, null, null, null, ClassProvider.VACADEMY_MEET)));
        assertEquals(List.of("c5"), ids(new Filter(null, null, null, null, ClassProvider.GOOGLE_MEET)));
        assertEquals(List.of(), ids(new Filter(null, null, "s4", null, null)));
    }

    @Test
    void pagesDoNotOverlap() {
        assertEquals("c2", repo.findWithRecordings("inst-1", ALL, 1, 1).rows().get(0).classId());
        ClassPage past = repo.findWithRecordings("inst-1", ALL, 9, 50);
        assertEquals(3, past.total());
        assertTrue(past.rows().isEmpty());
    }

    @Test
    void oneClassIsReadAsWrittenAndOnlyInItsInstitute() {
        ClassRow r = repo.findClass("inst-1", "c1").orElseThrow();
        assertEquals(List.of("2026-12-01", "18:00:00", "19:00:00", "bbb"),
                List.of(r.date(), r.startTime(), r.endTime(), r.linkType()));
        assertTrue(repo.findClass("inst-1", "c3").isPresent());
        assertTrue(repo.findClass("inst-1", "c4").isEmpty());
        assertTrue(repo.findClass("inst-1", "c6").isEmpty());
        assertTrue(repo.findClass("inst-1", "c7").isEmpty());
    }

    @Test
    void batchesAreNamedOnce() {
        assertEquals(List.of(new ClassRecordingRepository.Batch("b1", "Class 10 Physics 2026")),
                repo.findBatches(List.of("s1", "s2")).get("s1"));
    }
}
