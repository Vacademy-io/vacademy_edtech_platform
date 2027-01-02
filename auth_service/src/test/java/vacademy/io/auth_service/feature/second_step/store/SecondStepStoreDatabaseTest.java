package vacademy.io.auth_service.feature.second_step.store;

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
import vacademy.io.common.auth.repository.UserRepository;
import vacademy.io.common.auth.service.JwtService;
import vacademy.io.common.auth.service.RefreshTokenService;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** The second-step tables against a local Postgres with the real migrations; skipped unless one is configured. */
@EnabledIfEnvironmentVariable(named = "STORED_PW_TEST_JDBC_URL", matches = "jdbc:postgresql://127\\.0\\.0\\.1.+")
@SpringBootTest(classes = SecondStepStoreDatabaseTest.Config.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = { "spring.jpa.open-in-view=false", "spring.jpa.hibernate.ddl-auto=none",
                "security.jwt.allow-ephemeral-key=true", "spring.main.banner-mode=off" })
class SecondStepStoreDatabaseTest {

    @Configuration
    @ImportAutoConfiguration({ DataSourceAutoConfiguration.class, FlywayAutoConfiguration.class,
            HibernateJpaAutoConfiguration.class, JdbcTemplateAutoConfiguration.class,
            TransactionAutoConfiguration.class })
    @EntityScan(basePackages = "vacademy.io.common.auth.entity")
    @EnableJpaRepositories(basePackageClasses = UserRepository.class)
    @Import({ JdbcSecondStepStore.class, RefreshTokenService.class, JwtService.class })
    static class Config {
    }

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> System.getenv("STORED_PW_TEST_JDBC_URL"));
        registry.add("spring.datasource.username", () -> "postgres");
        registry.add("spring.datasource.password", () -> "");
    }

    @Autowired
    JdbcSecondStepStore store;
    @Autowired
    RefreshTokenService logins;
    @Autowired
    JdbcTemplate sql;

    private String userId;
    private String username;
    private final Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);

    @BeforeEach
    void user() {
        userId = UUID.randomUUID().toString();
        username = "u-" + userId;
        sql.update("INSERT INTO users (id, username, email, password_hash, full_name, is_root_user) "
                + "VALUES (?, ?, ?, 'x', 'T', false)", userId, username, userId + "@example.com");
        ReflectionTestUtils.setField(logins, "perDevice", true);
    }

    @Test
    void refreshTokenKeepsItsLevelAndBranchCopiesIt() {
        RefreshToken login = logins.createRefreshToken(username, "WEB", "TOTP");
        assertThat(sql.queryForObject("SELECT second_step FROM refresh_token WHERE id = ?", String.class,
                login.getId())).isEqualTo("TOTP");
        RefreshToken branched = logins.branch(login);
        assertThat(sql.queryForObject("SELECT second_step FROM refresh_token WHERE id = ?", String.class,
                branched.getId())).isEqualTo("TOTP");
        RefreshToken old = logins.createRefreshToken(username, "WEB");
        assertThat(sql.queryForObject("SELECT second_step FROM refresh_token WHERE id = ?", String.class,
                old.getId())).isNull();
    }

    @Test
    void challengeLimitsHoldOnTheRow() {
        String hash = UUID.randomUUID().toString().replace("-", "") + "00000000000000000000000000000000";
        String id = store.createChallenge(hash, userId, "ADMIN_PASSWORD", "{}", now.plus(Duration.ofMinutes(10)));
        assertThat(store.claimSend(id, "EMAIL", now, Duration.ofSeconds(30), 5)).isTrue();
        assertThat(store.claimSend(id, "EMAIL", now.plusSeconds(10), Duration.ofSeconds(30), 5)).isFalse();
        assertThat(store.claimSend(id, "WHATSAPP", now.plusSeconds(31), Duration.ofSeconds(30), 5)).isTrue();
        assertThat(store.claimSend(id, "WHATSAPP", now.plusSeconds(32), Duration.ofSeconds(30), 5)).isFalse();
        store.endSendWait(id);
        assertThat(store.claimSend(id, "WHATSAPP", now.plusSeconds(33), Duration.ofSeconds(30), 5)).isTrue();
        store.endSendWait(id);
        assertThat(store.claimSend(id, "WHATSAPP", now.plusSeconds(34), Duration.ofSeconds(30), 3)).isFalse();
        SecondStepStore.Challenge c = store.findChallenge(hash).orElseThrow();
        assertThat(c.sendCount()).isEqualTo(3);
        assertThat(c.sent("EMAIL")).isTrue();
        assertThat(c.sent("WHATSAPP")).isTrue();
        assertThat(store.recordWrongAnswer(id)).isEqualTo(1);
        assertThat(store.recordWrongAnswer(id)).isEqualTo(2);
        assertThat(store.markUsed(id, now)).isTrue();
        assertThat(store.markUsed(id, now)).isFalse();
        store.releaseUse(id);
        assertThat(store.markUsed(id, now)).isTrue();
        assertThat(store.claimSend(id, "EMAIL", now.plusSeconds(100), Duration.ofSeconds(30), 5)).isFalse();
    }

    @Test
    void totpStepsAreUsedOnceAndHoldsAreStored() {
        store.savePendingTotp(userId, "enc", now);
        store.enableTotp(userId, "enc", 100, now);
        assertThat(store.findUserStep(userId).orElseThrow().totpEnabled()).isTrue();
        assertThat(store.useTotpStep(userId, 100)).isFalse();
        assertThat(store.useTotpStep(userId, 101)).isTrue();
        store.holdUntil(userId, now.plusSeconds(900));
        assertThat(store.findUserStep(userId).orElseThrow().heldUntil()).isEqualTo(now.plusSeconds(900));
        store.clearTotp(userId);
        assertThat(store.findUserStep(userId).orElseThrow().totpEnabled()).isFalse();
    }

    @Test
    void recoveryCodesDevicesPausesAndAudit() {
        store.replaceRecoveryCodes(userId, List.of(new SecondStepStore.RecoveryCode(UUID.randomUUID().toString(),
                "salt", "a".repeat(64))), now);
        String codeId = store.unusedRecoveryCodes(userId).get(0).id();
        assertThat(store.markRecoveryCodeUsed(codeId, now)).isTrue();
        assertThat(store.markRecoveryCodeUsed(codeId, now)).isFalse();
        assertThat(store.unusedRecoveryCodes(userId)).isEmpty();

        String hash = "b".repeat(32) + UUID.randomUUID().toString().replace("-", "");
        store.saveDevice(UUID.randomUUID().toString(), userId, hash, "lk", "Laptop", now, now.plus(Duration.ofDays(30)));
        assertThat(store.findDevice(hash)).isPresent();
        assertThat(store.listDevices(userId, now)).hasSize(1);
        assertThat(store.revokeDevices(userId, null, now)).isEqualTo(1);
        assertThat(store.listDevices(userId, now)).isEmpty();

        sql.update("INSERT INTO user_login_cutoff (user_id, valid_after, reason) VALUES (?, ?, 'LOGGED_OUT_EVERYWHERE')",
                userId, Timestamp.from(now));
        assertThat(store.loginCutoff(userId)).contains(now);

        String inst = "inst-" + userId;
        store.savePause(inst, now.plus(Duration.ofHours(1)), "reason", "sa", now);
        assertThat(store.pausedInstitutes(List.of(inst, "other"), now)).containsExactly(inst);
        assertThat(store.pausedInstitutes(List.of(inst), now.plus(Duration.ofHours(2)))).isEmpty();
        assertThat(store.findPause(inst).orElseThrow().reason()).isEqualTo("reason");
        assertThat(store.findPause("other")).isEmpty();
        assertThat(store.endPause(inst)).isTrue();

        store.audit(userId, userId, null, "FAILED", "EMAIL", now);
        store.audit(userId, userId, null, "FAILED", "EMAIL", now.minus(Duration.ofHours(2)));
        assertThat(store.countEvents(userId, "FAILED", now.minus(Duration.ofHours(1)))).isEqualTo(1);

        assertThat(store.latestReason(userId, "EMAIL_CONFIRMED")).isEmpty();
        store.audit(userId, userId, null, "EMAIL_CONFIRMED", "newer", now);
        store.audit(userId, userId, null, "EMAIL_CONFIRMED", "older", now.minusSeconds(60));
        assertThat(store.latestReason(userId, "EMAIL_CONFIRMED")).contains("newer");
        store.audit(userId, userId, null, "EMAIL_CONFIRMED", null, now.plusSeconds(60));
        assertThat(store.latestReason(userId, "EMAIL_CONFIRMED")).isEmpty();
    }
}
