package vacademy.io.admin_core_service.core.crypto;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.util.Base64;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * The roll-over against a real PostgreSQL. Runs only when FIELD_KEY_TEST_JDBC_URL names a
 * throwaway database (user and password from FIELD_KEY_TEST_JDBC_USER / _PASSWORD, default
 * "postgres" and none); it creates and drops its own table.
 */
class FieldKeyRolloverDatabaseTest {

    private static final String TABLE = "tmp_field_key_rollover_test";

    @Test
    void olderValuesAreRewrittenInPlaceAndAllStayReadable() {
        String url = System.getenv("FIELD_KEY_TEST_JDBC_URL");
        assumeTrue(url != null && !url.isBlank(), "FIELD_KEY_TEST_JDBC_URL is not set");
        String user = System.getenv().getOrDefault("FIELD_KEY_TEST_JDBC_USER", "postgres");
        JdbcTemplate jdbc = new JdbcTemplate(new DriverManagerDataSource(url, user,
                System.getenv().getOrDefault("FIELD_KEY_TEST_JDBC_PASSWORD", "")));

        byte[] bytes = new byte[32];
        java.util.Arrays.fill(bytes, (byte) 5);
        HrFieldCipher withoutKey = new HrFieldCipher("");
        HrFieldCipher withKey = new HrFieldCipher(Base64.getEncoder().encodeToString(bytes));

        jdbc.execute("DROP TABLE IF EXISTS " + TABLE);
        jdbc.execute("CREATE TABLE " + TABLE + " (id varchar(255) PRIMARY KEY, account_number varchar(512), other text)");
        try {
            int rows = 450; // more than two pages
            for (int i = 0; i < rows; i++) {
                String id = String.format("row-%04d", i);
                String plain = "ACC" + (100000 + i);
                String stored = switch (i % 4) {
                    case 0 -> withoutKey.encryptField(plain); // stored before the key was set
                    case 1 -> withKey.encryptField(plain);    // already current
                    case 2 -> plain;                          // never encrypted
                    default -> null;                          // empty
                };
                jdbc.update("INSERT INTO " + TABLE + " (id, account_number, other) VALUES (?, ?, ?)", id, stored, "kept");
            }
            List<String> before = jdbc.queryForList("SELECT account_number FROM " + TABLE + " WHERE id = 'row-0001'",
                    String.class);

            FieldKeyRolloverJob job = new FieldKeyRolloverJob(jdbc, withKey, "on");
            long[] first = job.rollOver(TABLE, "account_number");
            assertThat(first).containsExactly(225, 113, 0); // 113 older + 112 plain rewritten; 113 already current
            // Nothing left to do the second time, and a current value was not touched.
            assertThat(job.rollOver(TABLE, "account_number")).containsExactly(0, 338, 0);
            assertThat(jdbc.queryForList("SELECT account_number FROM " + TABLE + " WHERE id = 'row-0001'", String.class))
                    .isEqualTo(before);

            jdbc.query("SELECT id, account_number, other FROM " + TABLE + " ORDER BY id", rs -> {
                int i = Integer.parseInt(rs.getString(1).substring(4));
                String stored = rs.getString(2);
                assertThat(rs.getString(3)).isEqualTo("kept");
                if (i % 4 == 3) {
                    assertThat(stored).isNull();
                } else {
                    assertThat(withKey.isCurrent(stored)).isTrue();
                    assertThat(withKey.decryptField(stored)).isEqualTo("ACC" + (100000 + i));
                }
            });
        } finally {
            jdbc.execute("DROP TABLE IF EXISTS " + TABLE);
        }
    }
}
