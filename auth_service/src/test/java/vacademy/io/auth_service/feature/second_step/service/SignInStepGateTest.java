package vacademy.io.auth_service.feature.second_step.service;

import vacademy.io.common.auth.util.SuperAdminAuthUtil;
import org.mockito.MockedStatic;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import vacademy.io.auth_service.feature.auth.dto.JwtResponseDto;
import vacademy.io.auth_service.feature.second_step.InMemorySecondStepStore;
import vacademy.io.auth_service.feature.second_step.store.SecondStepStore;
import vacademy.io.common.auth.entity.Role;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.entity.UserRole;
import vacademy.io.common.auth.repository.UserRoleRepository;

import java.lang.reflect.Field;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Who is asked for the second step, in each mode and on each route. */
@ExtendWith(OutputCaptureExtension.class)
class SignInStepGateTest {

    private final InMemorySecondStepStore store = new InMemorySecondStepStore();
    private final UserRoleRepository roles = mock(UserRoleRepository.class);
    private MockHttpServletRequest request;

    @BeforeEach
    void bindRequest() {
        request = new MockHttpServletRequest();
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    @AfterEach
    void unbind() {
        RequestContextHolder.resetRequestAttributes();
    }

    private SignInStepGate gate(String mode) {
        return new SignInStepGate(store, roles, mode, "", "");
    }

    static UserRole role(String name, String institute, String status) {
        Role role = new Role();
        role.setName(name);
        UserRole userRole = new UserRole();
        userRole.setRole(role);
        userRole.setInstituteId(institute);
        userRole.setStatus(status);
        return userRole;
    }

    private User user(String id, String email, String phone, UserRole... userRoles) {
        User user = new User();
        user.setId(id);
        user.setUsername("name-" + id);
        user.setEmail(email);
        user.setMobileNumber(phone);
        when(roles.findByUser(user)).thenReturn(Arrays.asList(userRoles));
        return user;
    }

    private User staff() {
        return user("staff-1", "teacher@example.org", "9876543210", role("TEACHER", "inst-a", "ACTIVE"));
    }

    private User learner() {
        return user("learner-1", "learner@example.org", "9876543211", role("STUDENT", "inst-a", "ACTIVE"));
    }

    private static SignInContext ctx() {
        return SignInContext.builder().clientName("ADMIN_PORTAL").instituteId("inst-a").build();
    }

    // ── Mode ──

    @ParameterizedTest
    @EnumSource(SignInRoute.class)
    void offIsExactlyAsBefore(SignInRoute route) {
        request.addHeader(SignInStepGate.CLIENT_HEADER, "1");
        SignInStepDecision decision = gate("off").decide(staff(), route, ctx());
        assertTrue(decision.proceeds());
        assertNull(decision.level(), "nothing is recorded while off");
        assertThat(store.challengesByHash).isEmpty();
    }

    @Test
    void unknownModeValueIsOff() {
        assertEquals(SignInStepMode.OFF, gate("yes please").mode());
        assertEquals(SignInStepMode.OFF, SignInStepMode.parse(null));
        assertEquals(SignInStepMode.ENFORCE, SignInStepMode.parse(" Enforce "));
    }

    @Test
    void absentGateIsOff() {
        SignInStepDecision decision = SignInStepGate.decide(null, staff(), SignInRoute.ADMIN_PASSWORD, ctx());
        assertTrue(decision.proceeds());
        assertNull(decision.level());
        assertNull(SignInStepGate.oneTime(null, staff()));
        assertNull(SignInStepGate.oneTime(gate("off"), staff()));
        assertEquals(SecondStepLevel.ONE_TIME, SignInStepGate.oneTime(gate("log"), staff()));
    }

    @ParameterizedTest
    @EnumSource(SignInRoute.class)
    void logNeverAsksAndIssuesAsToday(SignInRoute route) {
        SignInStepDecision decision = gate("log").decide(staff(), route, ctx());
        assertTrue(decision.proceeds());
        assertEquals(SecondStepLevel.NOT_ASKED, decision.level());
        assertThat(store.challengesByHash).isEmpty();
    }

    // ── A dated start ──

    static final String DATE = "2030-01-31T18:30:00Z";
    static final Instant START = Instant.parse(DATE);

    private SignInStepGate gateAt(Instant now, String mode, String date, String early) {
        SignInStepGate gate = new SignInStepGate(store, roles, mode, date, early);
        gate.clock = Clock.fixed(now, ZoneOffset.UTC);
        return gate;
    }

    private static SignInStepDecision signIn(SignInStepGate gate, User user) {
        return gate.decide(user, SignInRoute.ADMIN_PASSWORD, ctx());
    }

    @Test
    void beforeTheDateLogStillOnlyRecords(CapturedOutput output) {
        SignInStepDecision decision = signIn(gateAt(START.minusMillis(1), "log", DATE, ""), staff());
        assertEquals(SecondStepLevel.NOT_ASKED, decision.level());
        assertThat(output).contains("TWO_STEP_WOULD_ASK");
        assertThat(store.challengesByHash).isEmpty();
    }

    @Test
    void fromTheDateLogActsAsEnforce() {
        for (Instant now : List.of(START, START.plus(Duration.ofDays(40)))) {
            assertThrows(SignInStepRefusedException.class, () -> signIn(gateAt(now, "log", DATE, ""), staff()));
        }
        assertEquals(SecondStepLevel.NOT_ASKED, signIn(gateAt(START, "log", DATE, ""), learner()).level());
        User unreachable = user("u-6", null, "12", role("ADMIN", "inst-a", "ACTIVE"));
        assertEquals(SecondStepLevel.NO_CHANNEL, signIn(gateAt(START, "log", DATE, ""), unreachable).level());

        request.addHeader(SignInStepGate.CLIENT_HEADER, "1");
        assertThat(signIn(gateAt(START, "log", DATE, ""), staff()).proceeds()).isFalse();

        store.savePause("inst-a", START.plusSeconds(60), "exam day", "sa", START);
        assertEquals(SecondStepLevel.PAUSED, signIn(gateAt(START, "log", DATE, ""), staff()).level());

        request.addHeader(SignInStepGate.DEVICE_HEADER,
                rememberDevice("staff-1", START.minusSeconds(60), Duration.ofDays(30)));
        assertEquals(SecondStepLevel.DEVICE, signIn(gateAt(START, "log", DATE, ""), staff()).level());
    }

    @Test
    void oneGateSwitchesByItselfAtTheDate() {
        SignInStepGate gate = gateAt(START.minusSeconds(1), "log", DATE, "");
        assertTrue(signIn(gate, staff()).proceeds());
        gate.clock = Clock.fixed(START, ZoneOffset.UTC);
        assertThrows(SignInStepRefusedException.class, () -> signIn(gate, staff()));
    }

    @Test
    void offAndEnforceIgnoreTheDate(CapturedOutput output) {
        SignInStepDecision off = signIn(gateAt(START.plusSeconds(1), "off", DATE, "inst-a"), staff());
        assertTrue(off.proceeds());
        assertNull(off.level());
        assertNull(SignInStepGate.oneTime(gateAt(START, "off", DATE, ""), staff()));
        assertThat(output).contains("has no effect while security.two-step.mode is off");
        assertThrows(SignInStepRefusedException.class,
                () -> signIn(gateAt(START.minusSeconds(1), "enforce", DATE, ""), staff()));
    }

    @ParameterizedTest
    @ValueSource(strings = { "31 January", "2030-01-31", "2030-01-31T18:30:00", "0" })
    void anUnreadableDateIsNoDate(String date, CapturedOutput output) {
        SignInStepGate gate = gateAt(START.plus(Duration.ofDays(9999)), "log", date, "");
        assertThat(gate.enforceFrom()).isEmpty();
        assertEquals(SecondStepLevel.NOT_ASKED, signIn(gate, staff()).level());
        assertThat(output.getAll().split("is not an ISO-8601 instant", -1)).hasSize(2);
        assertThat(output).contains("enforce-from=none");
    }

    // ── The early list ──

    @Test
    void earlyListAsksOnlyStaffWhoseInstitutesAreAllOnIt() {
        Instant now = START.minus(Duration.ofDays(5));
        User twoPlaces = user("u-5", "x@example.org", null, role("ADMIN", "inst-a", "ACTIVE"),
                role("TEACHER", "inst-b", "ACTIVE"));
        assertThrows(SignInStepRefusedException.class, () -> signIn(gateAt(now, "log", DATE, " , inst-a ,"), staff()));
        assertThrows(SignInStepRefusedException.class, () -> signIn(gateAt(now, "log", "", "inst-a"), staff()));
        assertThrows(SignInStepRefusedException.class,
                () -> signIn(gateAt(now, "log", DATE, "inst-b, inst-a"), twoPlaces));
        assertEquals(SecondStepLevel.NOT_ASKED, signIn(gateAt(now, "log", DATE, "inst-a"), twoPlaces).level());
        assertEquals(SecondStepLevel.NOT_ASKED, signIn(gateAt(now, "log", DATE, " , "), staff()).level());
        assertEquals(SecondStepLevel.NOT_ASKED, signIn(gateAt(now, "log", DATE, "inst-a"), learner()).level());
        assertNull(signIn(gateAt(now, "off", "", "inst-a"), staff()).level());
    }

    @Test
    void earlyListDoesNotReachAPlatformAccountWithoutAStaffRole() {
        User platform = user("platform-1", "p@example.org", null);
        try (MockedStatic<SuperAdminAuthUtil> list = mockStatic(SuperAdminAuthUtil.class, CALLS_REAL_METHODS)) {
            list.when(() -> SuperAdminAuthUtil.isSuperAdminUserId("platform-1")).thenReturn(true);
            assertEquals(SecondStepLevel.NOT_ASKED,
                    signIn(gateAt(START.minusSeconds(1), "log", DATE, "inst-a"), platform).level());
            assertThrows(SignInStepRefusedException.class,
                    () -> signIn(gateAt(START, "log", DATE, "inst-a"), platform));
        }
    }

    @Test
    void startUpLineGivesTheNumberOfInstitutesNotTheirIds(CapturedOutput output) {
        gateAt(START, "log", DATE, "inst-a,inst-b");
        assertThat(output).contains("security.two-step.mode=LOG enforce-from=2030-01-31T18:30:00Z early-institutes=2")
                .doesNotContain("inst-a");
        demoGate(START, "log", DATE, "", "inst-c,inst-d,inst-e");
        assertThat(output).contains("early-institutes=0 demo-institutes=3").doesNotContain("inst-c");
    }

    // ── The demo list ──

    private SignInStepGate demoGate(Instant now, String mode, String date, String early, String demo) {
        SignInStepGate gate = new SignInStepGate(store, roles, mode, date, early, demo);
        gate.clock = Clock.fixed(now, ZoneOffset.UTC);
        return gate;
    }

    @Test
    void demoListIsNeverAskedAfterTheDateOrWhileEnforcing(CapturedOutput output) {
        request.addHeader(SignInStepGate.CLIENT_HEADER, "1");
        assertEquals(SecondStepLevel.NOT_ASKED, signIn(demoGate(START, "log", DATE, "", " inst-a , "), staff()).level());
        assertEquals(SecondStepLevel.NOT_ASKED, signIn(demoGate(START, "enforce", "", "", "inst-a"), staff()).level());
        // On both lists: the demo list wins.
        assertEquals(SecondStepLevel.NOT_ASKED,
                signIn(demoGate(START.minusSeconds(1), "log", DATE, "inst-a", "inst-a"), staff()).level());
        assertThat(store.challengesByHash).isEmpty();
        assertThat(output).contains("TWO_STEP_DEMO_NOT_ASKED user=staff-1");
        // Old clients are let in too: nothing is asked, so nothing needs showing.
        request.removeHeader(SignInStepGate.CLIENT_HEADER);
        assertEquals(SecondStepLevel.NOT_ASKED, signIn(demoGate(START, "log", DATE, "", "inst-a"), staff()).level());
    }

    @Test
    void demoListLeavesOutOnlyStaffWhoseInstitutesAreAllOnIt() {
        request.addHeader(SignInStepGate.CLIENT_HEADER, "1");
        User twoPlaces = user("u-6", "x@example.org", null, role("ADMIN", "inst-a", "ACTIVE"),
                role("TEACHER", "inst-b", "ACTIVE"));
        assertTrue(!signIn(demoGate(START, "log", DATE, "", "inst-a"), twoPlaces).proceeds(), "one real institute: asked");
        assertTrue(signIn(demoGate(START, "log", DATE, "", "inst-b,inst-a"), twoPlaces).proceeds());
        assertTrue(!signIn(demoGate(START, "log", DATE, "", "inst-b"), staff()).proceeds(), "another institute's list");
        assertTrue(!signIn(demoGate(START, "log", DATE, "", " , "), staff()).proceeds(), "an empty list leaves nobody out");
        assertTrue(!signIn(gateAt(START, "log", DATE, ""), staff()).proceeds(), "no list");
        // A revoked role in a real institute does not count against a demo account.
        User left = user("u-7", "y@example.org", null, role("ADMIN", "inst-a", "ACTIVE"),
                role("TEACHER", "inst-b", "DELETED"));
        assertTrue(signIn(demoGate(START, "log", DATE, "", "inst-a"), left).proceeds());
    }

    @Test
    void demoListDoesNotReachAPlatformAccount() {
        request.addHeader(SignInStepGate.CLIENT_HEADER, "1");
        User platform = user("platform-2", "p@example.org", null, role("ADMIN", "inst-a", "ACTIVE"));
        try (MockedStatic<SuperAdminAuthUtil> list = mockStatic(SuperAdminAuthUtil.class, CALLS_REAL_METHODS)) {
            list.when(() -> SuperAdminAuthUtil.isSuperAdminUserId("platform-2")).thenReturn(true);
            SignInStepGate gate = demoGate(START, "log", DATE, "", "inst-a");
            assertTrue(!signIn(gate, platform).proceeds());
            assertEquals(SignInStepMode.ENFORCE, gate.effectiveMode(platform, List.of("inst-a")));
        }
    }

    @Test
    void demoListMeansNothingWhileOff() {
        SignInStepGate gate = demoGate(START, "off", DATE, "", "inst-a");
        assertNull(signIn(gate, staff()).level());
        assertTrue(!gate.demoOnly(staff(), List.of("inst-a")));
        assertEquals(SignInStepMode.OFF, gate.effectiveMode(staff(), List.of("inst-a")));
    }

    // ── Who ──

    @ParameterizedTest
    @ValueSource(strings = { "off", "log", "enforce" })
    void learnersAndParentsAreNeverAsked(String mode) {
        User parent = user("parent-1", "p@example.org", null, role("PARENT", "inst-a", "ACTIVE"));
        for (SignInRoute route : SignInRoute.values()) {
            for (User u : List.of(learner(), parent)) {
                SignInStepDecision decision = gate(mode).decide(u, route, ctx());
                assertTrue(decision.proceeds(), mode + " " + route);
            }
        }
        assertThat(store.challengesByHash).isEmpty();
    }

    @Test
    void revokedStaffRolesDoNotCount() {
        User formerStaff = user("u-2", "x@example.org", null, role("ADMIN", "inst-a", "DISABLED"),
                role("STUDENT", "inst-b", "ACTIVE"));
        SignInStepDecision decision = gate("enforce").decide(formerStaff, SignInRoute.LEARNER_PASSWORD, ctx());
        assertEquals(SecondStepLevel.NOT_ASKED, decision.level());
    }

    @Test
    void aPlatformAccountIsAskedEvenWithoutAStaffRole() {
        User platform = user("platform-1", "p@example.org", null);
        request.addHeader(SignInStepGate.CLIENT_HEADER, "1");
        try (MockedStatic<SuperAdminAuthUtil> list = mockStatic(SuperAdminAuthUtil.class, CALLS_REAL_METHODS)) {
            list.when(() -> SuperAdminAuthUtil.isSuperAdminUserId("platform-1")).thenReturn(true);
            assertThat(gate("enforce").decide(platform, SignInRoute.ADMIN_PASSWORD, ctx()).proceeds()).isFalse();
        }
        assertThat(gate("enforce").decide(platform, SignInRoute.ADMIN_PASSWORD, ctx()).proceeds()).isTrue();
    }

    @Test
    void invitedStaffCount() {
        User invited = user("u-3", "x@example.org", null, role("EVALUATOR", "inst-a", "INVITED"));
        request.addHeader(SignInStepGate.CLIENT_HEADER, "1");
        assertThat(gate("enforce").decide(invited, SignInRoute.ADMIN_PASSWORD, ctx()).proceeds()).isFalse();
    }

    // ── Enforce ──

    @ParameterizedTest
    @EnumSource(value = SignInRoute.class, names = { "ADMIN_PASSWORD", "LEARNER_PASSWORD", "TRUSTED_LINK",
            "OAUTH_GITHUB", "VIMOTION_PASSWORD" })
    void enforceAsksStaffWithAChallengeAndNoTokens(SignInRoute route) {
        request.addHeader(SignInStepGate.CLIENT_HEADER, "1");
        SignInStepDecision decision = gate("enforce").decide(staff(), route, ctx());
        JwtResponseDto answer = decision.challenge();
        assertThat(answer).isNotNull();
        assertNull(answer.getAccessToken());
        assertNull(answer.getRefreshToken());
        assertEquals(Boolean.TRUE, answer.getSecondStepRequired());
        assertEquals(600, answer.getExpiresIn());
        assertEquals(List.of("EMAIL", "WHATSAPP"), answer.getMethods());
        assertEquals("te***@e***.org", answer.getEmailHint());
        assertEquals("******3210", answer.getPhoneHint());
        // Only the hash is kept, bound to the user and the route.
        SecondStepStore.Challenge stored = store.findChallenge(SecondStepCrypto.sha256Hex(answer.getChallenge()))
                .orElseThrow();
        assertEquals("staff-1", stored.userId());
        assertEquals(route.name(), stored.resumeKind());
        assertThat(store.challengesByHash).doesNotContainKey(answer.getChallenge());
        assertThat(answer.getChallenge().length()).isGreaterThanOrEqualTo(43);
    }

    @Test
    void aPanelIsRefusedNeverAskedOrRemembered(CapturedOutput output) {
        // Neither header counts on this route: a panel cannot show the step and is no one's device.
        request.addHeader(SignInStepGate.CLIENT_HEADER, "1");
        request.addHeader(SignInStepGate.DEVICE_HEADER, "device-value");
        Instant now = Instant.now();
        store.saveDevice("d1", "staff-1", SecondStepCrypto.sha256Hex("device-value"), null, null, now,
                now.plus(Duration.ofDays(30)));
        SignInStepRefusedException refused = assertThrows(SignInStepRefusedException.class,
                () -> gate("enforce").decide(staff(), SignInRoute.PANEL_PASSWORD, ctx()));
        assertEquals(SignInStepRefusedException.UNSUPPORTED_CLIENT, refused.getCode());
        assertThat(store.challengesByHash).isEmpty();
        assertThat(output.getAll()).doesNotContain("OLD_CLIENT_REFUSED");
    }

    @Test
    void clientWithoutHeaderIsRefusedNeverGivenTokens() {
        SignInStepRefusedException refused = assertThrows(SignInStepRefusedException.class,
                () -> gate("enforce").decide(staff(), SignInRoute.ADMIN_PASSWORD, ctx()));
        assertEquals(HttpStatus.UNAUTHORIZED, refused.getStatus());
        assertEquals("SIGN_IN_STEP_UNSUPPORTED_CLIENT", refused.getCode());
        assertThat(store.challengesByHash).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = { "0", "true", "yes", "", "2" })
    void onlyHeaderValueOneCounts(String value) {
        request.addHeader(SignInStepGate.CLIENT_HEADER, value);
        assertThrows(SignInStepRefusedException.class,
                () -> gate("enforce").decide(staff(), SignInRoute.ADMIN_PASSWORD, ctx()));
    }

    @Test
    void oauthStateFlagStandsInForTheHeader() {
        request.setAttribute(SignInStepGate.CLIENT_ATTRIBUTE, true);
        assertThat(gate("enforce").decide(staff(), SignInRoute.OAUTH_GITHUB, ctx()).proceeds()).isFalse();
    }

    @Test
    void noRequestAtAllIsRefused() {
        RequestContextHolder.resetRequestAttributes();
        assertThrows(SignInStepRefusedException.class,
                () -> gate("enforce").decide(staff(), SignInRoute.TRUSTED_LINK, ctx()));
    }

    /**
     * There is no way around the step but the ones in the design: no allowlist, no skip value.
     * Request parameters, other headers and context fields change nothing.
     */
    @Test
    void thereIsNoSkip() {
        request.setParameter("skip", "1");
        request.setParameter("second_step", "false");
        request.setParameter("no_step", "true");
        request.addHeader("X-Skip-Sign-In-Step", "1");
        request.addHeader(SignInStepGate.DEVICE_HEADER, "not-a-device");
        SignInContext everything = SignInContext.builder().clientName("ADMIN").instituteId("inst-a")
                .portalInstituteId("inst-a").deviceType("WEB").userName("x").tokenDays(10).userType("admin").build();
        assertThrows(SignInStepRefusedException.class,
                () -> gate("enforce").decide(staff(), SignInRoute.ADMIN_PASSWORD, everything));

        for (Field field : SignInContext.class.getDeclaredFields()) {
            String name = field.getName().toLowerCase(Locale.ROOT);
            assertThat(name).doesNotContain("skip").doesNotContain("override").doesNotContain("allow");
        }
        for (Field field : SignInStepGate.class.getDeclaredFields()) {
            String name = field.getName().toLowerCase(Locale.ROOT);
            assertThat(name).doesNotContain("skip").doesNotContain("override").doesNotContain("allowlist")
                    .doesNotContain("exempt");
        }
    }

    // ── Support sign-in ──

    @ParameterizedTest
    @EnumSource(SignInRoute.class)
    void aChallengeOffersSupportSignInOnPasswordRoutesOnly(SignInRoute route) {
        request.addHeader(SignInStepGate.CLIENT_HEADER, "1");
        SignInStepGate gate = gate("enforce");
        gate.support = new SupportSignInSettings("dev@example.com", "5", "5");
        boolean password = route.asks() && route.showsStep() && "PASSWORD".equals(route.factor());
        assertEquals(password, SupportSignInService.offeredOn(route));
        if (!route.showsStep()) {
            // Such a route never makes a challenge, so there is nothing to offer it on.
            assertThrows(SignInStepRefusedException.class, () -> gate.decide(staff(), route, ctx()));
            return;
        }
        SignInStepDecision decision = gate.decide(staff(), route, ctx());
        if (route.asks()) {
            assertEquals(password ? Boolean.TRUE : null, decision.challenge().getSupportSignIn());
        } else {
            assertTrue(decision.proceeds());
        }
    }

    @Test
    void anEmptySupportListLeavesTheChallengeAsItIs() throws Exception {
        request.addHeader(SignInStepGate.CLIENT_HEADER, "1");
        SignInStepGate gate = gate("enforce");
        gate.support = new SupportSignInSettings("", "5", "5");
        JwtResponseDto off = gate.decide(staff(), SignInRoute.ADMIN_PASSWORD, ctx()).challenge();
        JwtResponseDto absent = gate("enforce").decide(staff(), SignInRoute.ADMIN_PASSWORD, ctx()).challenge();
        assertNull(off.getSupportSignIn());
        assertNull(absent.getSupportSignIn());
        assertThat(new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(off)).doesNotContain("support");
    }

    @Test
    void theSupportFlagIsTheSameForEveryAccount() {
        request.addHeader(SignInStepGate.CLIENT_HEADER, "1");
        SignInStepGate gate = gate("enforce");
        gate.support = new SupportSignInSettings("dev@example.com", "5", "5");
        User listed = user("dev-1", "dev@example.com", null, role("ADMIN", "inst-a", "ACTIVE"));
        assertEquals(Boolean.TRUE, signIn(gate, staff()).challenge().getSupportSignIn());
        assertEquals(Boolean.TRUE, signIn(gate, listed).challenge().getSupportSignIn());
        assertTrue(signIn(gate, learner()).proceeds());
    }

    // ── What lets a staff member through in enforce ──

    private String rememberDevice(String userId, Instant created, Duration life) {
        String value = SecondStepCrypto.newOpaqueValue();
        store.saveDevice("d-" + value.substring(0, 6), userId, SecondStepCrypto.sha256Hex(value), "lk", "Laptop",
                created, created.plus(life));
        return value;
    }

    @Test
    void rememberedDevicePassesWithoutTheHeader() {
        String device = rememberDevice("staff-1", Instant.now().minusSeconds(60), Duration.ofDays(30));
        request.addHeader(SignInStepGate.DEVICE_HEADER, device);
        SignInStepDecision decision = gate("enforce").decide(staff(), SignInRoute.ADMIN_PASSWORD, ctx());
        assertEquals(SecondStepLevel.DEVICE, decision.level());
    }

    @Test
    void anotherUsersDeviceDoesNotCount() {
        String device = rememberDevice("someone-else", Instant.now().minusSeconds(60), Duration.ofDays(30));
        request.addHeader(SignInStepGate.DEVICE_HEADER, device);
        assertThrows(SignInStepRefusedException.class,
                () -> gate("enforce").decide(staff(), SignInRoute.ADMIN_PASSWORD, ctx()));
    }

    @Test
    void expiredDeviceDoesNotCount() {
        String device = rememberDevice("staff-1", Instant.now().minus(Duration.ofDays(31)), Duration.ofDays(30));
        request.addHeader(SignInStepGate.DEVICE_HEADER, device);
        request.addHeader(SignInStepGate.CLIENT_HEADER, "1");
        assertThat(gate("enforce").decide(staff(), SignInRoute.ADMIN_PASSWORD, ctx()).proceeds()).isFalse();
    }

    @Test
    void deviceFromBeforeLogOutEverywhereDoesNotCount() {
        Instant created = Instant.now().minus(Duration.ofDays(2));
        String device = rememberDevice("staff-1", created, Duration.ofDays(30));
        store.cutoffs.put("staff-1", created.plusSeconds(10));
        request.addHeader(SignInStepGate.DEVICE_HEADER, device);
        request.addHeader(SignInStepGate.CLIENT_HEADER, "1");
        assertThat(gate("enforce").decide(staff(), SignInRoute.ADMIN_PASSWORD, ctx()).proceeds()).isFalse();
    }

    @Test
    void revokedDeviceDoesNotCount() {
        String device = rememberDevice("staff-1", Instant.now().minusSeconds(60), Duration.ofDays(30));
        store.revokeDevices("staff-1", null, Instant.now());
        request.addHeader(SignInStepGate.DEVICE_HEADER, device);
        assertThrows(SignInStepRefusedException.class,
                () -> gate("enforce").decide(staff(), SignInRoute.ADMIN_PASSWORD, ctx()));
    }

    @Test
    void pausePassesOnlyWhenEveryStaffInstituteIsPaused() {
        User twoPlaces = user("u-5", "x@example.org", null, role("ADMIN", "inst-a", "ACTIVE"),
                role("TEACHER", "inst-b", "ACTIVE"));
        store.savePause("inst-a", Instant.now().plus(Duration.ofHours(2)), "exam day", "sa", Instant.now());
        assertThrows(SignInStepRefusedException.class,
                () -> gate("enforce").decide(twoPlaces, SignInRoute.ADMIN_PASSWORD, ctx()));
        store.savePause("inst-b", Instant.now().plus(Duration.ofHours(2)), "exam day", "sa", Instant.now());
        assertEquals(SecondStepLevel.PAUSED,
                gate("enforce").decide(twoPlaces, SignInRoute.ADMIN_PASSWORD, ctx()).level());
    }

    @Test
    void expiredPauseNoLongerPasses() {
        store.savePause("inst-a", Instant.now().minusSeconds(1), "over", "sa", Instant.now());
        assertThrows(SignInStepRefusedException.class,
                () -> gate("enforce").decide(staff(), SignInRoute.ADMIN_PASSWORD, ctx()));
    }

    @Test
    void noEmailNoPhoneNoAppPassesAsNoChannel() {
        User unreachable = user("u-6", null, "12", role("ADMIN", "inst-a", "ACTIVE"));
        assertEquals(SecondStepLevel.NO_CHANNEL,
                gate("enforce").decide(unreachable, SignInRoute.ADMIN_PASSWORD, ctx()).level());
    }

    @Test
    void authenticatorAloneIsAChannel() {
        User appOnly = user("u-7", null, null, role("ADMIN", "inst-a", "ACTIVE"));
        store.enableTotp("u-7", "enc", 1, Instant.now());
        request.addHeader(SignInStepGate.CLIENT_HEADER, "1");
        JwtResponseDto answer = gate("enforce").decide(appOnly, SignInRoute.ADMIN_PASSWORD, ctx()).challenge();
        assertEquals(List.of("TOTP"), answer.getMethods());
    }

    @Test
    void recoveryOfferedOnlyWithCodesLeft() {
        store.replaceRecoveryCodes("staff-1", List.of(new SecondStepStore.RecoveryCode("r1", "s", "h")), Instant.now());
        assertThat(gate("enforce").methods(staff())).containsExactly("EMAIL", "WHATSAPP", "RECOVERY");
        store.markRecoveryCodeUsed("r1", Instant.now());
        assertThat(gate("enforce").methods(staff())).containsExactly("EMAIL", "WHATSAPP");
    }
}
