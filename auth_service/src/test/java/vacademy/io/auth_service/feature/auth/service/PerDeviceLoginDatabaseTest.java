package vacademy.io.auth_service.feature.auth.service;

import org.junit.jupiter.api.BeforeEach;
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
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.common.auth.entity.RefreshToken;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.repository.UserRepository;
import vacademy.io.common.auth.service.JwtService;
import vacademy.io.common.auth.service.RefreshTokenService;
import vacademy.io.common.auth.util.LoginCutoff;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/** Renewal against a local Postgres with the real migrations; skipped unless one is configured. */
@EnabledIfEnvironmentVariable(named = "STORED_PW_TEST_JDBC_URL", matches = "jdbc:postgresql://127\\.0\\.0\\.1.+")
@SpringBootTest(classes = PerDeviceLoginDatabaseTest.Config.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = { "spring.jpa.open-in-view=false", "spring.jpa.hibernate.ddl-auto=none",
                "security.jwt.allow-ephemeral-key=true", "spring.main.banner-mode=off" })
class PerDeviceLoginDatabaseTest {

    @Configuration
    @ImportAutoConfiguration({ DataSourceAutoConfiguration.class, FlywayAutoConfiguration.class,
            HibernateJpaAutoConfiguration.class, JdbcTemplateAutoConfiguration.class,
            TransactionAutoConfiguration.class })
    @EntityScan(basePackages = "vacademy.io.common.auth.entity")
    @EnableJpaRepositories(basePackageClasses = UserRepository.class)
    @Import({ RefreshTokenService.class, JwtService.class })
    static class Config {
    }

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> System.getenv("STORED_PW_TEST_JDBC_URL"));
        registry.add("spring.datasource.username", () -> "postgres");
        registry.add("spring.datasource.password", () -> "");
    }

    @Autowired
    RefreshTokenService logins;
    @Autowired
    JwtService jwt;
    @Autowired
    UserRepository users;
    @Autowired
    JdbcTemplate sql;

    private String userId;
    private String username;

    @BeforeEach
    void user() {
        userId = UUID.randomUUID().toString();
        username = "u-" + userId;
        sql.update("INSERT INTO users (id, username, email, password_hash, full_name, is_root_user) "
                + "VALUES (?, ?, ?, 'x', 'T', false)", userId, username, userId + "@example.com");
        perDevice(true);
    }

    private void perDevice(boolean on) {
        ReflectionTestUtils.setField(logins, "perDevice", on);
    }

    private User stored() {
        return users.findByUsername(username).orElseThrow();
    }

    private RefreshToken signIn() {
        logins.beforeNewLogin(stored());
        return logins.createRefreshToken(username, "WEB");
    }

    private RefreshToken renew(String token) {
        return logins.renew(logins.findByToken(token).orElseThrow(), token);
    }

    private int rows() {
        return sql.queryForObject("SELECT count(*) FROM refresh_token WHERE user_id = ?", Integer.class, userId);
    }

    @Test
    void aSecondDeviceLeavesTheFirstSignedIn() {
        String phone = signIn().getToken();
        String laptop = signIn().getToken();
        assertThat(renew(phone).getToken()).isNotEqualTo(phone);
        assertThat(renew(laptop).getToken()).isNotEqualTo(laptop);
        assertThat(rows()).isEqualTo(2);
    }

    @Test
    void renewingReplacesTheTokenAndKeepsTheLogin() {
        RefreshToken first = signIn();
        String one = first.getToken();
        RefreshToken second = renew(one);
        String two = second.getToken();
        assertThat(second.getLoginKey()).isEqualTo(first.getLoginKey());
        // A lost answer: the old token still leads to the current one.
        assertThat(renew(one).getToken()).isEqualTo(two);
        String three = renew(two).getToken();
        assertThat(logins.findByToken(one)).isEmpty();
        assertThat(logins.findByToken(two)).isPresent();
        assertThat(logins.findByToken(three)).isPresent();
        String a = jwt.generateToken(stored(), List.of(), List.of(), first.getLoginKey());
        assertThat(LoginCutoff.key(a)).isEqualTo(first.getLoginKey());
    }

    @Test
    void manyRenewalsAtOnceAllGetAWorkingToken() throws Exception {
        String token = signIn().getToken();
        Set<String> got = ConcurrentHashMap.newKeySet();
        ExecutorService pool = Executors.newFixedThreadPool(8);
        CountDownLatch go = new CountDownLatch(1);
        for (int i = 0; i < 8; i++) {
            pool.submit(() -> {
                go.await();
                return got.add(renew(token).getToken());
            });
        }
        go.countDown();
        pool.shutdown();
        assertThat(pool.awaitTermination(30, TimeUnit.SECONDS)).isTrue();
        assertThat(got).hasSize(1);
        assertThat(logins.findByToken(got.iterator().next())).isPresent();
    }

    @Test
    void aLoginWithShortAccessEndsSoonerWhenUnused() {
        long day = 86_400L;
        java.util.function.ToLongFunction<RefreshToken> left = t -> (t.getExpiryDate().getEpochSecond()
                - java.time.Instant.now().getEpochSecond() + 60) / day;
        assertThat(left.applyAsLong(signIn())).isEqualTo(60);
        JwtService.limitAccessTokens(() -> day * 1000);
        try {
            RefreshToken login = signIn();
            assertThat(left.applyAsLong(login)).isEqualTo(30);
            java.util.Date end = jwt.extractClaim(jwt.generateToken(stored(), List.of(), List.of(), login.getLoginKey()), c -> c.getExpiration());
            assertThat((end.getTime() - System.currentTimeMillis() + 60_000) / 1000 / day).isEqualTo(1);
            // A token that names no login could not be renewed, so it keeps its usual time.
            end = jwt.extractClaim(jwt.generateToken(stored(), List.of(), List.of()), c -> c.getExpiration());
            assertThat((end.getTime() - System.currentTimeMillis() + 60_000) / 1000 / day).isEqualTo(30);
        } finally {
            JwtService.limitAccessTokens(() -> Long.MAX_VALUE);
        }
    }

    @Test
    void endingOneLoginLeavesTheOthers() {
        RefreshToken phone = signIn();
        RefreshToken laptop = signIn();
        logins.deleteLogin(stored(), phone.getLoginKey());
        assertThat(logins.findByToken(phone.getToken())).isEmpty();
        assertThat(logins.findByToken(laptop.getToken())).isPresent();
        signIn();
        logins.deleteAllExcept(stored(), laptop.getLoginKey());
        assertThat(rows()).isEqualTo(1);
        assertThat(logins.findByToken(laptop.getToken())).isPresent();
        logins.deleteAllRefreshToken(stored());
        assertThat(rows()).isZero();
    }

    @Test
    void aSiteHandedALoginRenewsOnItsOwn() {
        RefreshToken admin = signIn();
        RefreshToken learner = logins.branch(logins.findByToken(admin.getToken()).orElseThrow());
        assertThat(learner.getLoginKey()).isNotEqualTo(admin.getLoginKey());
        String t = learner.getToken();
        assertThat((Object) jwt.extractClaim(t, c -> c.get("own"))).isEqualTo(true);
        assertThat((Object) jwt.extractClaim(admin.getToken(), c -> c.get("own"))).isNull();
        for (int i = 0; i < 3; i++) {
            t = renew(t).getToken();
        }
        assertThat(logins.findByToken(admin.getToken())).isPresent();
    }

    @Test
    void turnedOffItWorksAsBeforeAndBackAgain() {
        perDevice(false);
        RefreshToken one = signIn();
        assertThat(one.getLoginKey()).isNull();
        RefreshToken two = signIn();
        assertThat(rows()).isEqualTo(1);
        assertThat(renew(two.getToken()).getToken()).isEqualTo(two.getToken());
        perDevice(true);
        assertThat(renew(two.getToken()).getLoginKey()).isNotNull();
        signIn();
        signIn();
        perDevice(false);
        signIn();
        assertThat(rows()).isEqualTo(1);
    }
}
