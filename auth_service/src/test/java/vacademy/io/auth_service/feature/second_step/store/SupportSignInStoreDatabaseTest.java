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
import org.springframework.cache.concurrent.ConcurrentMapCacheManager;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.auth_service.feature.auth.service.LoginCutoffService;
import vacademy.io.auth_service.feature.second_step.dto.SignInStepRequests;
import vacademy.io.auth_service.feature.second_step.service.SecondStepCrypto;
import vacademy.io.auth_service.feature.second_step.service.SecondStepLevel;
import vacademy.io.auth_service.feature.second_step.service.SupportSignInAdminService;
import vacademy.io.auth_service.feature.second_step.service.SupportSignInSettings;
import vacademy.io.common.auth.entity.RefreshToken;
import vacademy.io.common.auth.repository.UserRepository;
import vacademy.io.common.auth.repository.UserRoleRepository;
import vacademy.io.common.auth.service.JwtService;
import vacademy.io.common.auth.service.RefreshTokenService;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;

/** The support sign-in tables against a local Postgres with the real migrations; skipped unless one is configured. */
@EnabledIfEnvironmentVariable(named = "STORED_PW_TEST_JDBC_URL", matches = "jdbc:postgresql://127\\.0\\.0\\.1.+")
@SpringBootTest(classes = SupportSignInStoreDatabaseTest.Config.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = { "spring.jpa.open-in-view=false", "spring.jpa.hibernate.ddl-auto=none",
                "security.jwt.allow-ephemeral-key=true", "spring.main.banner-mode=off" })
class SupportSignInStoreDatabaseTest {

    @Configuration
    @ImportAutoConfiguration({ DataSourceAutoConfiguration.class, FlywayAutoConfiguration.class,
            HibernateJpaAutoConfiguration.class, JdbcTemplateAutoConfiguration.class,
            TransactionAutoConfiguration.class })
    @EntityScan(basePackages = "vacademy.io.common.auth.entity")
    @EnableJpaRepositories(basePackageClasses = UserRepository.class)
    @Import({ JdbcSecondStepStore.class, JdbcSupportSignInStore.class, RefreshTokenService.class, JwtService.class })
    static class Config {
    }

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> System.getenv("STORED_PW_TEST_JDBC_URL"));
        registry.add("spring.datasource.username", () -> "postgres");
        registry.add("spring.datasource.password", () -> "");
    }

    static final SupportSignInStore.Limits LIMITS =
            new SupportSignInStore.Limits(Duration.ofSeconds(30), 5, 10, 20);

    @Autowired
    SupportSignInStore store;
    @Autowired
    SecondStepStore challenges;
    @Autowired
    RefreshTokenService logins;
    @Autowired
    UserRepository users;
    @Autowired
    UserRoleRepository roles;
    @Autowired
    JdbcTemplate sql;

    private final Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
    private String email;
    private String devKey;

    @BeforeEach
    void dev() {
        email = UUID.randomUUID() + "@example.com";
        devKey = SupportSignInSettings.key(email);
        ReflectionTestUtils.setField(logins, "perDevice", true);
    }

    private static String id() {
        return UUID.randomUUID().toString();
    }

    private String challenge(String userId) {
        return challenges.createChallenge(SecondStepCrypto.sha256Hex(id()), userId, "ADMIN_PASSWORD", "{}",
                now.plus(Duration.ofMinutes(10)));
    }

    private SupportSignInStore.NewCode code(String challengeId, String target, String dev, Instant at) {
        return new SupportSignInStore.NewCode(id(), challengeId, target, dev, SecondStepCrypto.sha256Hex(id()), at,
                at.plus(Duration.ofMinutes(10)));
    }

    private String pass(int accounts, Instant expires) {
        String id = id();
        store.createPass(new SupportSignInStore.NewPass(id, SecondStepCrypto.sha256Hex(id), email, devKey, accounts,
                now, expires));
        return id;
    }

    private SupportSignInStore.NewUse use(String target) {
        return new SupportSignInStore.NewUse(id(), target, "inst-a", "ADMIN_PASSWORD", "ADMIN_PORTAL",
                "Fee report shows a wrong total", "192.0.2.7", "TestBrowser/1.0");
    }

    private static <T> List<T> together(int n, java.util.function.IntFunction<Callable<T>> call) throws Exception {
        ExecutorService threads = Executors.newFixedThreadPool(n);
        try {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<T>> futures = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                Callable<T> one = call.apply(i);
                futures.add(threads.submit(() -> {
                    start.await();
                    return one.call();
                }));
            }
            start.countDown();
            List<T> answers = new ArrayList<>();
            for (Future<T> future : futures) {
                answers.add(future.get());
            }
            return answers;
        } finally {
            threads.shutdownNow();
        }
    }

    // ── Passes ──

    @Test
    void twentyAccountsAtOnceGetFiveSlots() throws Exception {
        String pass = pass(5, now.plus(Duration.ofHours(5)));
        List<SupportSignInStore.Claim> claims =
                together(20, i -> () -> store.claimAccount(pass, use("target-" + i), now));
        assertThat(Collections.frequency(claims, SupportSignInStore.Claim.OK)).isEqualTo(5);
        assertThat(Collections.frequency(claims, SupportSignInStore.Claim.FULL)).isEqualTo(15);
        assertThat(store.accountsUsed(pass)).isEqualTo(5);
    }

    @Test
    void oneAccountManyTimesAtOnceUsesOneSlot() throws Exception {
        String pass = pass(5, now.plus(Duration.ofHours(5)));
        List<SupportSignInStore.Claim> claims = together(10, i -> () -> store.claimAccount(pass, use("same"), now));
        assertThat(claims).containsOnly(SupportSignInStore.Claim.OK);
        assertThat(store.accountsUsed(pass)).isEqualTo(1);
    }

    @Test
    void aFullPassStillOpensACountedAccountAndAnUnfinishedUseFreesItsSlot() {
        String pass = pass(1, now.plus(Duration.ofHours(5)));
        SupportSignInStore.NewUse first = use("a");
        assertThat(store.claimAccount(pass, first, now)).isEqualTo(SupportSignInStore.Claim.OK);
        assertThat(store.claimAccount(pass, use("b"), now)).isEqualTo(SupportSignInStore.Claim.FULL);
        SupportSignInStore.NewUse again = use("a");
        assertThat(store.claimAccount(pass, again, now)).isEqualTo(SupportSignInStore.Claim.OK);
        store.finishUse(again.id(), SupportSignInStore.NOT_FINISHED);
        store.finishUse(first.id(), SupportSignInStore.NOT_FINISHED);
        assertThat(store.accountsUsed(pass)).isZero();
        assertThat(store.claimAccount(pass, use("b"), now)).isEqualTo(SupportSignInStore.Claim.OK);
    }

    @Test
    void anEndedPassOpensNothing() {
        assertThat(store.claimAccount(id(), use("a"), now)).isEqualTo(SupportSignInStore.Claim.ENDED);
        assertThat(store.claimAccount(pass(5, now), use("a"), now)).isEqualTo(SupportSignInStore.Claim.ENDED);
        String pass = pass(5, now.plus(Duration.ofHours(5)));
        SupportSignInStore.Pass found = store.findPass(SecondStepCrypto.sha256Hex(pass)).orElseThrow();
        assertThat(found.id()).isEqualTo(pass);
        assertThat(found.devKey()).isEqualTo(devKey);
        assertThat(found.live(now)).isTrue();
        assertThat(store.revokePass(pass, "platform-1", "Left the team", now)).isTrue();
        assertThat(store.revokePass(pass, "platform-1", "Left the team", now)).isFalse();
        assertThat(store.claimAccount(pass, use("a"), now)).isEqualTo(SupportSignInStore.Claim.ENDED);
        assertThat(store.findPass(SecondStepCrypto.sha256Hex(pass)).orElseThrow().live(now)).isFalse();
        assertThat(store.passExists(pass)).isTrue();
        assertThat(store.passExists(id())).isFalse();
    }

    // ── Codes ──

    @Test
    void twoSendsAtOnceGiveOneCode() throws Exception {
        String challenge = challenge("t-" + id());
        List<Boolean> kept = together(8, i -> () -> store.addCode(code(challenge, "t", devKey, now), LIMITS));
        assertThat(Collections.frequency(kept, true)).isEqualTo(1);
        assertThat(sql.queryForObject("SELECT count(*) FROM support_sign_in_code WHERE challenge_id = ?",
                Integer.class, challenge)).isEqualTo(1);
    }

    @Test
    void hourlySendLimitsHoldAcrossSignInsAtOnce() throws Exception {
        String target = "t-" + id();
        List<Boolean> perAccount = together(16, i -> () -> store.addCode(code(challenge(target), target,
                SupportSignInSettings.key(id() + "@example.com"), now), LIMITS));
        assertThat(Collections.frequency(perAccount, true)).isEqualTo(10);
        List<Boolean> perAddress = together(26, i -> () -> store.addCode(code(challenge("u"), "u-" + id(), devKey,
                now), LIMITS));
        assertThat(Collections.frequency(perAddress, true)).isEqualTo(20);
    }

    @Test
    void sendsAreLimitedPerSignInAndStopWithIt() {
        String target = "t-" + id();
        String challenge = challenge(target);
        for (int i = 0; i < 5; i++) {
            Instant at = now.plusSeconds(30L * i);
            assertThat(store.addCode(code(challenge, target, devKey, at), LIMITS)).isTrue();
            assertThat(store.addCode(code(challenge, target, devKey, at.plusSeconds(29)), LIMITS)).isFalse();
        }
        assertThat(store.addCode(code(challenge, target, devKey, now.plusSeconds(300)), LIMITS)).isFalse();
        String used = challenge(target);
        challenges.markUsed(used, now);
        assertThat(store.addCode(code(used, target, devKey, now.plusSeconds(400)), LIMITS)).isFalse();
    }

    @Test
    void triesNeverPassFive() throws Exception {
        String target = "t-" + id();
        String challenge = challenge(target);
        SupportSignInStore.NewCode code = code(challenge, target, devKey, now);
        store.addCode(code, LIMITS);
        List<Boolean> tries = together(20, i -> () -> store.takeTry(code.id(), now, 5));
        assertThat(Collections.frequency(tries, true)).isEqualTo(5);
        assertThat(store.latestCode(challenge).orElseThrow().failedAttempts()).isEqualTo(5);
        assertThat(store.wrongByTarget(target, now.minusSeconds(3600))).isEqualTo(5);
        assertThat(store.wrongByDev(devKey, now.minusSeconds(3600))).isEqualTo(5);
        assertThat(store.wrongByDev(devKey, now)).isZero();
    }

    @Test
    void aCodeIsUsedOnceAndItsRightTryIsNotWrong() throws Exception {
        String target = "t-" + id();
        String challenge = challenge(target);
        SupportSignInStore.NewCode first = code(challenge, target, devKey, now);
        SupportSignInStore.NewCode second = code(challenge, target, devKey, now.plusSeconds(31));
        store.addCode(first, LIMITS);
        store.addCode(second, LIMITS);
        SupportSignInStore.Code latest = store.latestCode(challenge).orElseThrow();
        assertThat(latest.id()).isEqualTo(second.id());
        assertThat(latest.codeHash()).isEqualTo(second.codeHash());
        assertThat(store.takeTry(second.id(), now, 5)).isTrue();
        List<Boolean> used = together(8, i -> () -> store.useCode(second.id(), now));
        assertThat(Collections.frequency(used, true)).isEqualTo(1);
        assertThat(store.takeTry(second.id(), now, 5)).isFalse();
        assertThat(store.wrongByTarget(target, now.minusSeconds(60))).isZero();
        assertThat(store.takeTry(first.id(), now.plus(Duration.ofMinutes(10)), 5)).isFalse();
    }

    @Test
    void codesOlderThanAWeekGoWhenANewOneIsAdded() {
        String target = "t-" + id();
        String challenge = challenge(target);
        store.addCode(code(challenge, target, devKey, now.minus(Duration.ofDays(8))), LIMITS);
        store.addCode(code(challenge, target, devKey, now), LIMITS);
        assertThat(sql.queryForObject("SELECT count(*) FROM support_sign_in_code WHERE challenge_id = ?",
                Integer.class, challenge)).isEqualTo(1);
    }

    // ── For platform super-admins ──

    private String user() {
        String userId = id();
        sql.update("INSERT INTO users (id, username, email, password_hash, full_name, is_root_user) "
                + "VALUES (?, ?, ?, 'x', 'Test Teacher', false)", userId, "u-" + userId, userId + "@example.com");
        return userId;
    }

    @Test
    @SuppressWarnings("unchecked")
    void theListFiltersAndPages() {
        String pass = pass(5, now.plus(Duration.ofHours(5)));
        String target = user();
        for (int i = 0; i < 3; i++) {
            store.claimAccount(pass, use(target), now.plusSeconds(i));
        }
        store.claimAccount(pass, use("gone"), now.plusSeconds(9));
        SupportSignInAdminService admin = new SupportSignInAdminService(store,
                new SupportSignInSettings(email, "5", "5"), null);
        String tag = SupportSignInSettings.tag(devKey);

        List<Map<String, Object>> all = (List<Map<String, Object>>) admin.uses(null, null, tag, null, null)
                .get("sign_ins");
        assertThat(all).hasSize(4);
        assertThat(all.get(0)).containsEntry("user_id", "gone").containsEntry("username", null);
        assertThat(all.get(1)).containsEntry("username", "u-" + target).containsEntry("full_name", "Test Teacher")
                .containsEntry("dev_email", email).containsEntry("dev", tag).containsEntry("outcome", "STARTED")
                .containsEntry("pass_id", pass).containsEntry("institute_id", "inst-a");

        Map<String, Object> page = admin.uses("inst-a", target, tag, null, 2);
        assertThat((List<?>) page.get("sign_ins")).hasSize(2);
        assertThat(page.get("next_before")).isEqualTo(now.plusSeconds(1).toString());
        Map<String, Object> next = admin.uses("inst-a", target, tag, (String) page.get("next_before"), 2);
        assertThat((List<?>) next.get("sign_ins")).hasSize(1);
        assertThat(next.get("next_before")).isNull();
        assertThat((List<?>) admin.uses("inst-b", target, null, null, 2).get("sign_ins")).isEmpty();

        assertThat(store.livePasses(now)).filteredOn(p -> p.id().equals(pass)).singleElement()
                .satisfies(p -> assertThat(p.accountsUsed()).isEqualTo(2));
        assertThat(store.livePasses(now.plus(Duration.ofHours(6)))).noneMatch(p -> p.id().equals(pass));
    }

    @Test
    void endingAPassEndsTheSupportLoginsOnItsAccountsOnly() {
        String target = user();
        String other = user();
        String pass = pass(5, now.plus(Duration.ofHours(5)));
        store.claimAccount(pass, use(target), now);
        RefreshToken support = logins.createRefreshToken("u-" + target, "WEB", SecondStepLevel.SUPPORT);
        RefreshToken branched = logins.branch(support);
        RefreshToken own = logins.createRefreshToken("u-" + target, "WEB", SecondStepLevel.CODE);
        RefreshToken elsewhere = logins.createRefreshToken("u-" + other, "WEB", SecondStepLevel.SUPPORT);
        for (RefreshToken login : List.of(support, own)) {
            sql.update("INSERT INTO user_session (id, user_id, session_token) VALUES (?, ?, ?)", id(), target,
                    "jwt_session_" + login.getLoginKey());
        }

        SupportSignInAdminService admin = new SupportSignInAdminService(store,
                new SupportSignInSettings(email, "5", "5"),
                new LoginCutoffService(sql, users, roles, logins, new ConcurrentMapCacheManager()));
        assertThat(admin.revoke("platform-1", pass, new SignInStepRequests.EndPass("Laptop was lost", false)))
                .containsEntry("revoked", true).containsEntry("logins_ended", 0);
        assertThat(admin.revoke("platform-1", pass, new SignInStepRequests.EndPass("Laptop was lost", true)))
                .containsEntry("revoked", false).containsEntry("logins_ended", 2);

        assertThat(sql.queryForList("SELECT login_key FROM refresh_token WHERE user_id IN (?, ?)", String.class,
                target, other)).containsExactlyInAnyOrder(own.getLoginKey(), elsewhere.getLoginKey());
        assertThat(sql.queryForList("SELECT login_key FROM user_ended_login WHERE user_id = ? "
                + "AND expires_at > now() + interval '29 days'", String.class, target))
                .containsExactlyInAnyOrder(support.getLoginKey(), branched.getLoginKey());
        assertThat(sql.queryForList("SELECT session_token FROM user_session WHERE user_id = ? AND is_active",
                String.class, target)).containsExactly("jwt_session_" + own.getLoginKey());
        assertThat(sql.queryForMap("SELECT revoked_by, revoke_reason FROM support_sign_in_pass WHERE id = ?", pass))
                .containsEntry("revoked_by", "platform-1").containsEntry("revoke_reason", "Laptop was lost");
    }

    @Test
    void aSupportLoginWithoutAKeyCanNoLongerRenew() {
        String target = user();
        String pass = pass(5, now.plus(Duration.ofHours(5)));
        store.claimAccount(pass, use(target), now);
        RefreshToken login = logins.createRefreshToken("u-" + target, "WEB", SecondStepLevel.SUPPORT);
        sql.update("UPDATE refresh_token SET login_key = NULL WHERE id = ?", login.getId());
        SupportSignInStore.Login found = store.supportLogins(pass).get(0);
        assertThat(found.loginKey()).isNull();
        store.dropRefreshToken(found.refreshTokenId());
        assertThat(store.supportLogins(pass)).isEmpty();
    }
}
