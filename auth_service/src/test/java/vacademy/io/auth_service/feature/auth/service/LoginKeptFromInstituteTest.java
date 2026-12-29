package vacademy.io.auth_service.feature.auth.service;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.auth_service.feature.auth.controller.AuthInternalController;
import vacademy.io.auth_service.feature.auth.dto.AuthRequestDto;
import vacademy.io.auth_service.feature.auth.dto.WhatsAppOTPVerifyRequest;
import vacademy.io.auth_service.feature.auth.manager.AuthManager;
import vacademy.io.auth_service.feature.auth.manager.LearnerAuthManager;
import vacademy.io.auth_service.feature.institute_oauth.service.OAuthClientSecretCipher;
import vacademy.io.auth_service.feature.login_link.entity.LearnerLoginCode;
import vacademy.io.auth_service.feature.login_link.repository.InstituteLoginLinkPolicyRepository;
import vacademy.io.auth_service.feature.login_link.repository.LearnerLoginCodeRepository;
import vacademy.io.auth_service.feature.login_link.service.LoginCodeService;
import vacademy.io.auth_service.feature.notification.service.NotificationService;
import vacademy.io.auth_service.feature.second_step.service.SecondStepFactors;
import vacademy.io.auth_service.feature.second_step.service.SignInStepRefusedException;
import vacademy.io.auth_service.feature.second_step.store.SecondStepStore;
import vacademy.io.auth_service.feature.user.controller.UserInternalController;
import vacademy.io.auth_service.feature.user.repository.UserInstituteRoleRepository;
import vacademy.io.auth_service.feature.user.service.InstitutePeople;
import vacademy.io.auth_service.feature.user.service.MembershipRuleModes.LoginUse;
import vacademy.io.auth_service.feature.user.service.MembershipRuleModes.Mode;
import vacademy.io.auth_service.feature.user.service.UserAccountAccessGuard;
import vacademy.io.auth_service.feature.user.service.UserDetailService;
import vacademy.io.common.auth.dto.BackfillParentItemDTO;
import vacademy.io.common.auth.dto.BackfillParentsResultDTO;
import vacademy.io.common.auth.entity.RefreshToken;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.entity.UserRole;
import vacademy.io.common.auth.repository.UserPermissionRepository;
import vacademy.io.common.auth.repository.UserRepository;
import vacademy.io.common.auth.service.JwtService;
import vacademy.io.common.auth.service.RefreshTokenService;
import vacademy.io.common.exceptions.VacademyException;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * What an institute gets of the login of a person who joined another institute first: no session, no
 * sign-in link, no password, in none of the places where one of our services works with a login for
 * it. The institute they joined first, and an institute whose own they are, get all of it.
 */
class LoginKeptFromInstituteTest {

    /** The institute of {@link LoginMailSenders}; the shared learner joins it second. */
    private static final String LATER = LoginMailSenders.INSTITUTE;
    private static final String FIRST = "inst-first";

    private final InstitutePeople people = new InstitutePeople();
    private final UserRepository users = mock(UserRepository.class);
    private final RefreshTokenService refreshTokens = mock(RefreshTokenService.class);
    private final LearnerAuthManager manager = new LearnerAuthManager();
    private final LearnerLoginCodeRepository codeRows = mock(LearnerLoginCodeRepository.class);
    private final List<LearnerLoginCode> savedCodes = new ArrayList<>();
    private UserAccountAccessGuard guard;
    private User shared;

    @BeforeEach
    void setUp() {
        people.role("shared", FIRST, "STUDENT");
        people.role("shared", LATER, "STUDENT");
        people.role("own", LATER, "STUDENT");
        people.role("admin-first", FIRST, "ADMIN");
        people.role("admin-later", LATER, "ADMIN");
        for (String id : List.of("shared", "own")) {
            when(users.findById(id)).thenReturn(Optional.of(account(id)));
        }
        shared = users.findById("shared").orElseThrow();
        when(codeRows.save(any())).thenAnswer(call -> {
            savedCodes.add(call.getArgument(0));
            return call.getArgument(0);
        });
        when(codeRows.saveAll(any())).thenAnswer(call -> {
            Iterable<LearnerLoginCode> rows = call.getArgument(0);
            rows.forEach(savedCodes::add);
            return List.copyOf(savedCodes);
        });
        when(codeRows.findLearnerIds(any(), any())).thenAnswer(call -> List.copyOf(call.getArgument(0)));
        when(codeRows.findLearnersByUsernames(any(), any())).thenReturn(
                List.of(new Object[]{"shared", "shared"}, new Object[]{"own", "own"}));
        RefreshToken token = new RefreshToken();
        token.setToken("refresh");
        when(refreshTokens.createRefreshToken(anyString(), anyString())).thenReturn(token);
        in(Mode.ENFORCE);
    }

    @AfterEach
    void tearDown() {
        people.close();
    }

    private static User account(String id) {
        User user = LoginMailSenders.person(id, "STUDENT");
        user.setMobileNumber("915550001234");
        return user;
    }

    private void in(Mode mode) {
        guard = people.accessGuard(Mode.LOG, Mode.LOG, mode);
        people.forgetLines();
        set(manager, "accountAccessGuard", guard);
        set(manager, "userRepository", users);
        set(manager, "userRoleRepository", people.userRoles);
        set(manager, "refreshTokenService", refreshTokens);
        set(manager, "userPermissionRepository", mock(UserPermissionRepository.class));
        JwtService jwt = mock(JwtService.class);
        when(jwt.generateToken(any(User.class), any(), any(), (String) any()))
                .thenAnswer(call -> "session-of-" + call.getArgument(0, User.class).getId());
        set(manager, "jwtService", jwt);
    }

    private static void set(Object target, String field, Object value) {
        ReflectionTestUtils.setField(target, field, value);
    }

    private static VacademyException refused(Executable request) {
        VacademyException refusal = assertThrows(VacademyException.class, request);
        assertEquals(HttpStatus.FORBIDDEN, refusal.getStatus());
        return refusal;
    }

    // ── The learner portal, opened for someone ──

    private String portal(String userId, String instituteId, String viewer) {
        AuthInternalController route = new AuthInternalController();
        set(route, "learnerAuthManager", manager);
        return route.generateTokenForLearner(userId, instituteId, viewer, false).getBody().getAccessToken();
    }

    @Test
    void thePortalOpensForTheInstituteTheyJoinedFirst() {
        assertEquals("session-of-shared", portal("shared", FIRST, "admin-first"));
        assertEquals("session-of-own", portal("own", LATER, "admin-later"));
        assertEquals("session-of-own", portal("own", LATER, null));
        assertEquals("session-of-shared", portal("shared", LATER, "admin-first"), "works in the first one too");
    }

    @Test
    void thePortalStaysClosedForALaterInstituteAndNothingIsStarted() {
        for (String viewer : new String[]{"admin-later", null}) {
            assertEquals("This person's account is managed by the institute they joined first, so they need to sign in "
                    + "themselves", refused(() -> portal("shared", LATER, viewer)).getMessage());
        }
        verify(refreshTokens, never()).createRefreshToken(any(), any());
        verify(refreshTokens, never()).beforeNewLogin(any());
        assertEquals("LOGIN_MEMBERSHIP_WOULD_REFUSE route=learnerSession institute=inst-1 viewer=admin-later "
                + "target=shared reason=later_institute institutes=2 mode=enforce", people.lines().get(0));
    }

    @Test
    void whileTheRuleOnlyWatchesThePortalOpensAsBefore() {
        in(Mode.LOG);
        assertEquals("session-of-shared", portal("shared", LATER, "admin-later"));
        assertEquals(1, people.lines().size());
    }

    // ── Sign-in links ──

    private LoginCodeService codes() {
        return new LoginCodeService(codeRows, mock(InstituteLoginLinkPolicyRepository.class), users, people.userRoles, guard);
    }

    @Test
    void aLinkIsMadeOnlyByTheInstituteThatGetsTheLogin() {
        LoginCodeService codes = codes();
        assertEquals("This learner also belongs to another institute, so they sign in themselves instead of with a link",
                refused(() -> codes.mint(LATER, null, null, "shared", 7, LearnerLoginCode.VIA_API_KEY, "key-1"))
                        .getMessage());
        assertEquals(List.of(), savedCodes);
        assertEquals("shared", codes.mint(FIRST, null, null, "shared", 7, LearnerLoginCode.VIA_API_KEY, "key-1").userId());
        assertEquals("own", codes.mint(LATER, null, null, "own", 7, LearnerLoginCode.VIA_API_KEY, "key-1").userId());
    }

    @Test
    void aMessageToManyCarriesNoLinkForThem() {
        LoginCodeService codes = codes();
        assertEquals(Set.of("own"), codes.mintMany(LATER, List.of("shared", "own"), 7, "sender").keySet());
        assertEquals(List.of("own"), savedCodes.stream().map(LearnerLoginCode::getUserId).toList());
        savedCodes.clear();
        assertEquals(Set.of("own"), codes.mintManyByUsername(LATER, List.of("Shared", "own"), 7, "sender").keySet());
        assertEquals(List.of("own"), savedCodes.stream().map(LearnerLoginCode::getUserId).toList());
        assertEquals(Set.of("shared"), codes.mintMany(FIRST, List.of("shared"), 7, "sender").keySet());
    }

    @Test
    void aLinkMadeEarlierNoLongerOpensTheAccount() {
        in(Mode.LOG);
        LoginCodeService before = codes();
        String later = before.mint(LATER, null, null, "shared", 7, LearnerLoginCode.VIA_API_KEY, "key-1").code();
        String first = before.mint(FIRST, null, null, "shared", 7, LearnerLoginCode.VIA_API_KEY, "key-1").code();
        when(codeRows.findByCodeHash(any())).thenAnswer(call -> savedCodes.stream()
                .filter(row -> row.getCodeHash().equals(call.getArgument(0))).findFirst());
        assertTrue(before.redeem(later, null, null, "192.0.2.1").isPresent());

        in(Mode.ENFORCE);
        LoginCodeService now = codes();
        assertEquals(Optional.empty(), now.redeem(later, "shared", LATER, "192.0.2.1"));
        verify(codeRows, times(1)).recordUse(any(), any(Instant.class), any());
        assertEquals("shared", now.redeem(first, "shared", FIRST, "192.0.2.1").orElseThrow().getId());
    }

    // ── The stored login ──

    @Test
    void theStoredPasswordIsLeftOutOfTheAnswer() {
        UserDetailService details = new UserDetailService();
        set(details, "userRepository", users);
        set(details, "accountAccessGuard", guard);
        UserInternalController route = new UserInternalController();
        set(route, "userDetailService", details);

        assertNull(route.getUserByIdWithPassword("shared", LATER).getBody().getPassword());
        assertEquals("shared", route.getUserByIdWithPassword("shared", LATER).getBody().getUsername());
        assertNull(route.getUserByIdWithPassword("shared", null).getBody().getPassword(), "no institute named");
        assertEquals(LoginMailSenders.PASSWORD, route.getUserByIdWithPassword("shared", FIRST).getBody().getPassword());
        assertEquals(LoginMailSenders.PASSWORD, route.getUserByIdWithPassword("own", LATER).getBody().getPassword());
        assertEquals(LoginMailSenders.PASSWORD, route.getUserByIdWithPassword("own", null).getBody().getPassword());

        people.role("shared", LATER, "TEACHER");
        assertNull(route.getUserByIdWithPassword("shared", FIRST).getBody().getPassword(), "works in the other one");
    }

    // ── Mails about an enrolment ──

    private List<String> enrolmentMails(LoginMailSenders senders, User person) {
        List<String> texts = new ArrayList<>();
        for (Runnable mail : List.<Runnable>of(
                () -> senders.accounts.sendLearnerEnrollmentExistingUserEmail(person, LATER, person.getRoles()),
                () -> senders.accounts.sendLearnerEnrollmentNewUserEmail(person, LATER, person.getRoles()),
                () -> senders.accounts.sendKeepingCredentialsWelcomeMailToUser(person, LATER, person.getRoles()))) {
            assertEquals(1, senders.requestsOf(mail).size());
            texts.addAll(senders.texts);
        }
        assertEquals(3, texts.size());
        return texts;
    }

    @Test
    void theirMailsSayToUseThePasswordTheyHave() {
        LoginMailSenders senders = new LoginMailSenders();
        set(senders.accounts, "accountAccessGuard", guard);
        for (String text : enrolmentMails(senders, shared)) {
            assertTrue(text.contains(PasswordOnlyAccounts.IN_USE_ALREADY), text);
            assertFalse(text.contains(LoginMailSenders.PASSWORD), text);
        }
        for (String text : enrolmentMails(senders, account("own"))) {
            assertTrue(text.contains(LoginMailSenders.PASSWORD), text);
        }
        // An account that was made a moment ago may not show its role yet.
        for (String text : enrolmentMails(senders, account("just-made"))) {
            assertTrue(text.contains(LoginMailSenders.PASSWORD), text);
        }
    }

    @Test
    void aCheckThatFailsDoesNotStopTheMail() {
        LoginMailSenders senders = new LoginMailSenders();
        UserInstituteRoleRepository down = mock(UserInstituteRoleRepository.class);
        when(down.findInstituteRolesByUserIds(anyCollection())).thenThrow(new IllegalStateException("no database"));
        set(guard, "userInstituteRoleRepository", down);
        set(senders.accounts, "accountAccessGuard", guard);
        for (String text : enrolmentMails(senders, account("own"))) {
            assertTrue(text.contains(PasswordOnlyAccounts.IN_USE_ALREADY), text);
            assertFalse(text.contains(LoginMailSenders.PASSWORD), text);
        }
    }

    // ── Guardian accounts made for many learners at once ──

    @Test
    void noGuardianIsMadeForThem() {
        AuthService accounts = new AuthService();
        set(accounts, "userRepository", users);
        set(accounts, "accountAccessGuard", guard);
        User linked = account("linked");
        linked.setLinkedParentId("their-guardian");
        when(users.findById("linked")).thenReturn(Optional.of(linked));

        BackfillParentsResultDTO result = accounts.backfillParents(List.of(item("shared"), item("linked")), LATER);

        assertEquals(List.of(2, 0, 1), List.of(result.getTotalRequested(), result.getCreated(), result.getSkipped()));
        assertNull(shared.getLinkedParentId());
        verify(users, never()).save(any());
    }

    private static BackfillParentItemDTO item(String childUserId) {
        BackfillParentItemDTO item = new BackfillParentItemDTO();
        item.setChildUserId(childUserId);
        item.setParentFullName("Guardian One");
        item.setParentEmail("guardian@example.com");
        return item;
    }

    // ── The second sign-in step ──

    @Test
    void aSecondStepCodeByWhatsAppGoesThroughTheInstituteTheyJoinedFirst() {
        NotificationService notifications = mock(NotificationService.class);
        AuthManager senders = mock(AuthManager.class);
        when(notifications.verifyWhatsAppOTP(any())).thenAnswer(call ->
                List.of(FIRST).equals(call.getArgument(0, WhatsAppOTPVerifyRequest.class).getCarriers()));
        SecondStepFactors factors = new SecondStepFactors(mock(SecondStepStore.class), notifications, senders,
                new OAuthClientSecretCipher(""), guard);
        User person = account("shared");
        person.setRoles(Set.of(role(FIRST), role(LATER)));

        factors.sendCode(person, "WHATSAPP", LATER);

        verify(senders).requestGenericWhatsAppOtp(argThat((AuthRequestDto asked) -> FIRST.equals(asked.getInstituteId())));
        assertNotNull(factors.check(person, "WHATSAPP", "123456"));
    }

    /** No institute's code would count, so none is sent and the person is told to choose another way. */
    @Test
    void aSecondStepCodeByWhatsAppIsNotSentToSomeoneWhoWorksInAnotherInstitute() {
        people.role("shared", LATER, "TEACHER");
        AuthManager senders = mock(AuthManager.class);
        SecondStepFactors factors = new SecondStepFactors(mock(SecondStepStore.class), mock(NotificationService.class),
                senders, new OAuthClientSecretCipher(""), guard);
        User person = account("shared");
        person.setRoles(Set.of(role(FIRST), role(LATER)));

        for (String instituteId : List.of(FIRST, LATER)) {
            SignInStepRefusedException refusal = assertThrows(SignInStepRefusedException.class,
                    () -> factors.sendCode(person, "WHATSAPP", instituteId));
            assertEquals("WhatsApp codes are not available at your institute. Please choose another way.",
                    refusal.getMessage());
        }
        verify(senders, never()).requestGenericWhatsAppOtp(any());
    }

    private static UserRole role(String instituteId) {
        UserRole held = LoginMailSenders.person("shared", "STUDENT").getRoles().iterator().next();
        held.setId("row-" + instituteId);
        held.setInstituteId(instituteId);
        return held;
    }

    /** Fails when a use is added to the rule: it needs its own test above. */
    @Test
    void everyUseOfTheRuleIsCovered() {
        assertEquals(List.of("learnerSession", "loginCode", "loginCodeRedeem", "storedLogin", "enrolmentMail",
                "guardianAccount"), Arrays.stream(LoginUse.values()).map(LoginUse::word).toList());
    }
}
