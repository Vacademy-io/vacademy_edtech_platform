package vacademy.io.auth_service.feature.user.repository;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import vacademy.io.auth_service.feature.user.repository.UserMobileLookupDao.MobileRow;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Runs only when INBOX_LEAD_AUTH_PG_URL names a scratch database on this machine; empties users there. */
@EnabledIfEnvironmentVariable(named = "INBOX_LEAD_AUTH_PG_URL", matches = "jdbc:postgresql://(127\\.0\\.0\\.1|localhost)[:/].*")
class UserMobileLookupDaoPostgresTest {

    private JdbcTemplate jdbc;
    private UserMobileLookupDao dao;

    @BeforeEach
    void setUp() {
        jdbc = new JdbcTemplate(new DriverManagerDataSource(System.getenv("INBOX_LEAD_AUTH_PG_URL"), "postgres", ""));
        dao = new UserMobileLookupDao(jdbc);
        jdbc.execute("TRUNCATE users CASCADE");
        user("a", "+91 98765-43210");
        user("b", "9876543210");
        user("c", "919000000001");
        user("d", null);
    }

    private void user(String id, String mobile) {
        jdbc.update("INSERT INTO users (id, username, email, full_name, mobile_number, password_hash) VALUES (?, ?, ?, ?, ?, 'x')",
                id, id, id + "@example.com", "Name " + id, mobile);
    }

    private static Set<String> ids(List<MobileRow> rows) {
        return rows.stream().map(MobileRow::userId).collect(Collectors.toSet());
    }

    @Test
    void anyFormatOfANumberFindsEveryoneWhoHasIt() {
        assertEquals(Set.of("a", "b", "c"), ids(dao.findByLast10(List.of("+919876543210", "9000000001"))));
        assertEquals("9876543210", dao.findByLast10(List.of("9876543210")).get(0).last10());
    }

    @Test
    void tooShortOrBlankFindsNobody() {
        assertTrue(dao.findByLast10(java.util.Arrays.asList("", null, "123", "abc")).isEmpty());
    }

    @Test
    void numbersByPerson() {
        List<MobileRow> rows = dao.findByUserIds(java.util.Arrays.asList("a", "d", "nobody", null));
        assertEquals(Set.of("a", "d"), ids(rows));
        assertNull(rows.stream().filter(r -> r.userId().equals("d")).findFirst().orElseThrow().last10());
    }
}
