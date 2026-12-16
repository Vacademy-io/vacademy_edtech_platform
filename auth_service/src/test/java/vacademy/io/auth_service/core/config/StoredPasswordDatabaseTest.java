package vacademy.io.auth_service.core.config;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.boot.autoconfigure.flyway.FlywayAutoConfiguration;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;
import org.springframework.boot.autoconfigure.jdbc.JdbcTemplateAutoConfiguration;
import org.springframework.boot.autoconfigure.orm.jpa.HibernateJpaAutoConfiguration;
import org.springframework.boot.autoconfigure.transaction.TransactionAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import vacademy.io.common.auth.crypto.StoredPasswordCipher;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.repository.UserRepository;

import java.util.Base64;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** The real mapping, migration and job against a local Postgres; skipped unless one is configured. */
@EnabledIfEnvironmentVariable(named = "STORED_PW_TEST_JDBC_URL", matches = "jdbc:postgresql://127\\.0\\.0\\.1.+")
@SpringBootTest(classes = StoredPasswordDatabaseTest.Config.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = { "spring.jpa.open-in-view=false", "spring.jpa.hibernate.ddl-auto=none",
                "spring.flyway.enabled=true", "spring.main.banner-mode=off" })
class StoredPasswordDatabaseTest {

    private static final String KEY = Base64.getEncoder().encodeToString("0123456789abcdef0123456789abcdef".getBytes());

    @Configuration
    @ImportAutoConfiguration({ DataSourceAutoConfiguration.class, FlywayAutoConfiguration.class,
            HibernateJpaAutoConfiguration.class, JdbcTemplateAutoConfiguration.class,
            TransactionAutoConfiguration.class })
    @EntityScan(basePackages = "vacademy.io.common.auth.entity")
    @EnableJpaRepositories(basePackageClasses = UserRepository.class)
    static class Config {
    }

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> System.getenv("STORED_PW_TEST_JDBC_URL"));
        registry.add("spring.datasource.username", () -> System.getenv().getOrDefault("STORED_PW_TEST_DB_USER", "postgres"));
        registry.add("spring.datasource.password", () -> "");
    }

    @Autowired
    UserRepository users;
    @Autowired
    JdbcTemplate sql;

    @AfterEach
    void reset() {
        StoredPasswordCipher.install(StoredPasswordCipher.of("", false));
    }

    private static void mode(boolean encrypt) {
        StoredPasswordCipher.install(StoredPasswordCipher.of(KEY, encrypt));
    }

    private String insert(String password) {
        String id = UUID.randomUUID().toString();
        sql.update("INSERT INTO users (id, username, email, password_hash, full_name, is_root_user) "
                + "VALUES (?, ?, ?, ?, 'T', false)", id, "u-" + id, id + "@example.com", password);
        return id;
    }

    private String column(String id) {
        return sql.queryForObject("SELECT password_hash FROM users WHERE id = ?", String.class, id);
    }

    private StoredPasswordConversionJob job(String mode, String institute) {
        return new StoredPasswordConversionJob(sql, mode, institute, 2, 0);
    }

    @Test
    void jpaReadsBothFormsAndStoresTheNewOne() {
        mode(true);
        String old = insert("old-one");
        User user = users.findByUsername("u-" + old).orElseThrow();
        assertThat(user.getPassword()).isEqualTo("old-one");
        user.setPassword("new-one");
        users.save(user);
        assertThat(column(old)).startsWith("pw1:").doesNotContain("new-one");
        assertThat(users.findByUsername("u-" + old).orElseThrow().getPassword()).isEqualTo("new-one");
        assertThat(users.findUserDetailsByEmail(old + "@example.com")).extracting(User::getPassword)
                .containsExactly("new-one");
        assertThat(user.toString()).doesNotContain("new-one");
    }

    @Test
    void convertsAllRowsAndBackAgainWithoutChangingAnyPassword() throws Exception {
        mode(true);
        List<String> values = List.of("a", "x".repeat(255), "पासवर्ड", "$2a$10$abcdefghijk", " b ", "");
        List<String> ids = values.stream().map(this::insert).toList();
        job("encrypt", "").run(true);
        assertThat(sql.queryForObject("SELECT count(*) FROM users WHERE password_hash NOT LIKE 'pw1:%'", Long.class)).isZero();
        for (int i = 0; i < ids.size(); i++) {
            assertThat(users.findById(ids.get(i)).orElseThrow().getPassword()).isEqualTo(values.get(i));
        }
        assertThat(job("encrypt", "").run(true)).isZero();
        mode(false);
        job("decrypt", "").run(false);
        for (int i = 0; i < ids.size(); i++) {
            assertThat(column(ids.get(i))).isEqualTo(values.get(i));
        }
    }

    @Test
    void oneInstituteLeavesEveryoneElseAlone() throws Exception {
        mode(true);
        String in = insert("inside");
        String out = insert("outside");
        String institute = UUID.randomUUID().toString();
        String role = sql.queryForObject("SELECT id FROM roles LIMIT 1", String.class);
        sql.update("INSERT INTO user_role (id, user_id, role_id, institute_id, status) VALUES (?, ?, ?, ?, 'ACTIVE')",
                UUID.randomUUID().toString(), in, role, institute);
        assertThat(job("encrypt", institute).run(true)).isEqualTo(1);
        assertThat(column(in)).startsWith("pw1:");
        assertThat(column(out)).isEqualTo("outside");
    }
}
