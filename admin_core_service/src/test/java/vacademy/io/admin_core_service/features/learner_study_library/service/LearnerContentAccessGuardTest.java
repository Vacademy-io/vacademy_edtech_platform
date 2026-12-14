package vacademy.io.admin_core_service.features.learner_study_library.service;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.core.security.OpenRouteGuard;
import vacademy.io.admin_core_service.features.institute_learner.repository.StudentSessionInstituteGroupMappingRepository;
import vacademy.io.admin_core_service.features.learner_study_library.service.LearnerContentAccessGuard.Mode;
import vacademy.io.admin_core_service.features.packages.repository.PackageSessionRepository;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class LearnerContentAccessGuardTest {

    private static final String ROUTE = "GET /v1/learner-study-library/init-details";
    private static final String PS = "ps-1";
    private static final String INSTITUTE = "inst-1";

    private final StudentSessionInstituteGroupMappingRepository memberships =
            mock(StudentSessionInstituteGroupMappingRepository.class);
    private final PackageSessionRepository packageSessions = mock(PackageSessionRepository.class);
    private final InstituteAccessValidator validator = mock(InstituteAccessValidator.class);
    private final OpenRouteGuard internalClients = mock(OpenRouteGuard.class);

    private ListAppender<ILoggingEvent> logs;
    private Logger guardLogger;

    @BeforeEach
    void setUp() {
        guardLogger = (Logger) LoggerFactory.getLogger(LearnerContentAccessGuard.class);
        logs = new ListAppender<>();
        logs.start();
        guardLogger.addAppender(logs);
        when(packageSessions.findInstituteIdByPackageSessionId(PS)).thenReturn(Optional.of(INSTITUTE));
        when(memberships.existsActiveMembership(anyString(), any())).thenReturn(false);
        when(memberships.findStatusAndTypeByUserIdAndPackageSessionId(anyString(), anyString())).thenReturn(List.of());
        // Not staff unless a test says so.
        doThrow(new ForbiddenException("Access denied: staff role required"))
                .when(validator).requireInstituteStaffOrSuperAdmin(any(), any());
    }

    @AfterEach
    void tearDown() {
        guardLogger.detachAppender(logs);
        RequestContextHolder.resetRequestAttributes();
    }

    private LearnerContentAccessGuard guard(String mode) {
        return new LearnerContentAccessGuard(memberships, packageSessions, validator, internalClients, mode, false);
    }

    private static CustomUserDetails user(String userId, boolean root, String... authorities) {
        CustomUserDetails u = mock(CustomUserDetails.class);
        when(u.getUserId()).thenReturn(userId);
        when(u.isRootUser()).thenReturn(root);
        Collection<GrantedAuthority> auths = List.of(authorities).stream()
                .map(a -> (GrantedAuthority) new SimpleGrantedAuthority(a)).toList();
        doReturn(auths).when(u).getAuthorities();
        return u;
    }

    private List<String> wouldRefuseLines() {
        return logs.list.stream().map(ILoggingEvent::getFormattedMessage)
                .filter(m -> m.startsWith("CONTENT_GUARD_WOULD_REFUSE")).toList();
    }

    // ---- mode ----

    @Test
    @DisplayName("Mode: default is log; old enabled=true means enforce; explicit mode wins")
    void modeResolution() {
        assertEquals(Mode.LOG, LearnerContentAccessGuard.resolveMode(null, false));
        assertEquals(Mode.LOG, LearnerContentAccessGuard.resolveMode("", false));
        assertEquals(Mode.ENFORCE, LearnerContentAccessGuard.resolveMode("", true));
        assertEquals(Mode.OFF, LearnerContentAccessGuard.resolveMode("off", true));
        assertEquals(Mode.ENFORCE, LearnerContentAccessGuard.resolveMode(" Enforce ", false));
        assertEquals(Mode.LOG, LearnerContentAccessGuard.resolveMode("typo", false));
    }

    @Test
    @DisplayName("Off: nothing is checked")
    void offChecksNothing() {
        guard("off").requireEnrolled(ROUTE, user("u1", true, "STUDENT"), PS);
        verifyNoInteractions(memberships, packageSessions, validator);
    }

    // ---- would refuse ----

    @Test
    @DisplayName("Log: a learner with no membership is let through and one line is written, ids only")
    void logModeAllowsAndLogs() {
        CustomUserDetails learner = user("user-without-membership", true, "STUDENT");
        assertDoesNotThrow(() -> guard("log").requireEnrolled(ROUTE, learner, PS));

        List<String> lines = wouldRefuseLines();
        assertEquals(1, lines.size());
        String expectedHash = LearnerContentAccessGuard.userHash("user-without-membership");
        assertEquals(12, expectedHash.length());
        assertEquals("CONTENT_GUARD_WOULD_REFUSE reason=not_enrolled route=" + ROUTE + " user=" + expectedHash
                + " institute=" + INSTITUTE + " package_session=" + PS, lines.get(0));
        assertFalse(lines.get(0).contains("user-without-membership"));
    }

    @Test
    @DisplayName("Log: the same refusal is written once a minute, not on every request")
    void logModeDedupes() {
        LearnerContentAccessGuard guard = guard("log");
        CustomUserDetails learner = user("u1", false, "STUDENT");
        guard.requireEnrolled(ROUTE, learner, PS);
        guard.requireEnrolled(ROUTE, learner, PS);
        guard.requireEnrolled("GET /v1/learner-study-library/slides-by-package-session", learner, PS);
        assertEquals(2, wouldRefuseLines().size());
    }

    @Test
    @DisplayName("Log: the reason names the mapping that does not count (expired, invited, abandoned cart)")
    void reasonNamesTheMapping() {
        when(memberships.findStatusAndTypeByUserIdAndPackageSessionId("u1", PS))
                .thenReturn(List.<Object[]>of(new Object[]{"EXPIRED", "PACKAGE_SESSION"}));
        when(memberships.findStatusAndTypeByUserIdAndPackageSessionId("u2", PS))
                .thenReturn(List.<Object[]>of(new Object[]{"INVITED", null}));
        when(memberships.findStatusAndTypeByUserIdAndPackageSessionId("u3", PS))
                .thenReturn(List.<Object[]>of(new Object[]{"ACTIVE", "ABANDONED_CART"}));
        LearnerContentAccessGuard guard = guard("log");
        guard.requireEnrolled(ROUTE, user("u1", false, "STUDENT"), PS);
        guard.requireEnrolled(ROUTE, user("u2", false, "STUDENT"), PS);
        guard.requireEnrolled(ROUTE, user("u3", false, "STUDENT"), PS);
        List<String> lines = wouldRefuseLines();
        assertTrue(lines.get(0).contains("reason=status_expired "), lines.get(0));
        assertTrue(lines.get(1).contains("reason=status_invited "), lines.get(1));
        assertTrue(lines.get(2).contains("reason=type_abandoned_cart "), lines.get(2));
    }

    @Test
    @DisplayName("Log: a failing lookup never changes the response")
    void logModeSwallowsLookupFailure() {
        when(memberships.existsActiveMembership(anyString(), any())).thenThrow(new IllegalStateException("db down"));
        assertDoesNotThrow(() -> guard("log").requireEnrolled(ROUTE, user("u1", false, "STUDENT"), PS));
        assertThrows(IllegalStateException.class,
                () -> guard("enforce").requireEnrolled(ROUTE, user("u1", false, "STUDENT"), PS));
    }

    @Test
    @DisplayName("Enforce: a learner with no membership is refused")
    void enforceRefuses() {
        assertThrows(ForbiddenException.class,
                () -> guard("enforce").requireEnrolled(ROUTE, user("u1", false, "STUDENT"), PS));
    }

    @Test
    @DisplayName("A learner carrying the root flag is not staff: still refused under enforce, logged under log")
    void rootFlagLearnerIsNotStaff() {
        CustomUserDetails rootLearner = user("u1", true, "STUDENT");
        assertThrows(ForbiddenException.class, () -> guard("enforce").requireEnrolled(ROUTE, rootLearner, PS));
        guard("log").requireEnrolled(ROUTE, rootLearner, PS);
        assertEquals(1, wouldRefuseLines().size());
    }

    @Test
    @DisplayName("A learner who also holds TEACHER from self-signup is judged by the shared staff rule")
    void staffRuleIsTheSharedOne() {
        CustomUserDetails selfSignup = user("u1", true, "STUDENT", "TEACHER");
        assertThrows(ForbiddenException.class, () -> guard("enforce").requireEnrolled(ROUTE, selfSignup, PS));
    }

    // ---- allowed, never logged ----

    @Test
    @DisplayName("Allow: a live (ACTIVE, real) membership in the package session")
    void enrolledLearner() {
        when(memberships.existsActiveMembership("u1", List.of(PS))).thenReturn(true);
        assertDoesNotThrow(() -> guard("enforce").requireEnrolled(ROUTE, user("u1", true, "STUDENT"), PS));
        guard("log").requireEnrolled(ROUTE, user("u1", true, "STUDENT"), PS);
        assertTrue(wouldRefuseLines().isEmpty());
    }

    @Test
    @DisplayName("Allow: staff of the institute that owns the package session (admin / teacher preview)")
    void staffOfOwningInstitute() {
        CustomUserDetails admin = user("admin-1", false, "ADMIN");
        doNothing().when(validator).requireInstituteStaffOrSuperAdmin(admin, INSTITUTE);
        assertDoesNotThrow(() -> guard("enforce").requireEnrolled(ROUTE, admin, PS));
        guard("log").requireEnrolled(ROUTE, admin, PS);
        assertTrue(wouldRefuseLines().isEmpty());
    }

    @Test
    @DisplayName("Allow: a platform super admin (the validator's allowlist decides)")
    void superAdmin() {
        CustomUserDetails ops = user("ops-1", true);
        doNothing().when(validator).requireInstituteStaffOrSuperAdmin(eq(ops), any());
        assertDoesNotThrow(() -> guard("enforce").requireEnrolled(ROUTE, ops, PS));
    }

    @Test
    @DisplayName("Staff is judged against the owning institute, not any institute")
    void staffOfAnotherInstituteIsNotStaffHere() {
        CustomUserDetails otherAdmin = user("admin-2", false, "ADMIN");
        doNothing().when(validator).requireInstituteStaffOrSuperAdmin(otherAdmin, "inst-other");
        assertThrows(ForbiddenException.class, () -> guard("enforce").requireEnrolled(ROUTE, otherAdmin, PS));
    }

    @Test
    @DisplayName("Allow: a service-to-service call with valid client credentials")
    void internalClient() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        when(internalClients.isInternalClient(request)).thenReturn(true);
        assertDoesNotThrow(() -> guard("enforce").requireEnrolled(ROUTE, user("svc", false), PS));
        guard("log").requireEnrolled(ROUTE, user("svc", false), PS);
        assertTrue(wouldRefuseLines().isEmpty());
    }

    @Test
    @DisplayName("Allow: in-process calls without a principal, and requests naming no package session")
    void noPrincipalOrNoPackageSession() {
        LearnerContentAccessGuard guard = guard("enforce");
        assertDoesNotThrow(() -> guard.requireEnrolled(ROUTE, null, PS));
        assertDoesNotThrow(() -> guard.requireEnrolled(ROUTE, user("u1", false, "STUDENT"), " "));
        verifyNoInteractions(memberships, packageSessions);
    }

    @Test
    @DisplayName("Allow: a package session that does not exist (the route returns nothing for it)")
    void unknownPackageSession() {
        when(packageSessions.findInstituteIdByPackageSessionId("missing")).thenReturn(Optional.empty());
        assertDoesNotThrow(() -> guard("enforce").requireEnrolled(ROUTE, user("u1", false, "STUDENT"), "missing"));
        guard("log").requireEnrolled(ROUTE, user("u1", false, "STUDENT"), "missing");
        assertTrue(wouldRefuseLines().isEmpty());
    }

    // ---- invite placeholder (subject list) ----

    @Test
    @DisplayName("Subject list: a learner with a row in the course's invite placeholder may read it")
    void invitePlaceholderWithRow() {
        when(packageSessions.findStatusByPackageSessionId(PS)).thenReturn(Optional.of("INVITED"));
        when(memberships.findStatusAndTypeByUserIdAndPackageSessionId("u1", PS))
                .thenReturn(List.<Object[]>of(new Object[]{"DELETED", null}));
        when(memberships.findStatusAndTypeByUserIdAndPackageSessionId("u2", PS))
                .thenReturn(List.<Object[]>of(new Object[]{"INVITED", null}));
        LearnerContentAccessGuard guard = guard("enforce");
        assertDoesNotThrow(() -> guard.requireEnrolledOrInvitePlaceholder(ROUTE, user("u1", false, "STUDENT"), PS));
        assertDoesNotThrow(() -> guard.requireEnrolledOrInvitePlaceholder(ROUTE, user("u2", false, "STUDENT"), PS));
        // The other routes return course content and never take the placeholder exception.
        assertThrows(ForbiddenException.class, () -> guard.requireEnrolled(
                "GET /v1/learner-study-library/modules-with-chapters", user("u1", false, "STUDENT"), PS));
    }

    @Test
    @DisplayName("Subject list: no row in the placeholder, or a real batch, is still refused")
    void invitePlaceholderNeedsARow() {
        when(packageSessions.findStatusByPackageSessionId(PS)).thenReturn(Optional.of("INVITED"));
        LearnerContentAccessGuard guard = guard("enforce");
        assertThrows(ForbiddenException.class,
                () -> guard.requireEnrolledOrInvitePlaceholder(ROUTE, user("stranger", false, "STUDENT"), PS));

        when(packageSessions.findStatusByPackageSessionId("ps-real")).thenReturn(Optional.of("ACTIVE"));
        when(packageSessions.findInstituteIdByPackageSessionId("ps-real")).thenReturn(Optional.of(INSTITUTE));
        when(memberships.findStatusAndTypeByUserIdAndPackageSessionId("u1", "ps-real"))
                .thenReturn(List.<Object[]>of(new Object[]{"DELETED", null}));
        assertThrows(ForbiddenException.class,
                () -> guard.requireEnrolledOrInvitePlaceholder(ROUTE, user("u1", false, "STUDENT"), "ps-real"));
    }

    // ---- chapter routes ----

    private static final String SLIDES_ROUTE = "GET /v1/learner-study-library/slides";
    private static final String CHAPTER = "ch-1";

    @Test
    @DisplayName("Chapter: a member of any batch the chapter is in may read its slides")
    void chapterMember() {
        when(memberships.existsActiveMembershipForChapter("u1", CHAPTER)).thenReturn(true);
        assertDoesNotThrow(() -> guard("enforce").requireChapterAccess(SLIDES_ROUTE, user("u1", false, "STUDENT"), CHAPTER));
        verifyNoInteractions(validator);
    }

    @Test
    @DisplayName("Chapter: a non-member is refused under enforce and logged with the chapter under log")
    void chapterNonMember() {
        when(packageSessions.findInstituteIdsByChapterId(CHAPTER)).thenReturn(List.of(INSTITUTE));
        assertThrows(ForbiddenException.class,
                () -> guard("enforce").requireChapterAccess(SLIDES_ROUTE, user("u1", false, "STUDENT"), CHAPTER));
        assertDoesNotThrow(() -> guard("log").requireChapterAccess(SLIDES_ROUTE, user("u1", false, "STUDENT"), CHAPTER));
        List<String> lines = wouldRefuseLines();
        assertEquals(1, lines.size());
        assertEquals("CONTENT_GUARD_WOULD_REFUSE reason=chapter_not_enrolled route=" + SLIDES_ROUTE + " user="
                + LearnerContentAccessGuard.userHash("u1") + " institute=" + INSTITUTE
                + " package_session=- chapter=" + CHAPTER, lines.get(0));
    }

    @Test
    @DisplayName("Chapter: staff of any institute owning a batch with the chapter may read it")
    void chapterStaff() {
        when(packageSessions.findInstituteIdsByChapterId(CHAPTER)).thenReturn(List.of("inst-a", INSTITUTE));
        CustomUserDetails admin = user("admin-1", false, "ADMIN");
        doNothing().when(validator).requireInstituteStaffOrSuperAdmin(admin, INSTITUTE);
        assertDoesNotThrow(() -> guard("enforce").requireChapterAccess(SLIDES_ROUTE, admin, CHAPTER));
    }

    @Test
    @DisplayName("Chapter: a chapter in no batch, no chapter id, or mode off is let through")
    void chapterUnmappedOrOff() {
        when(packageSessions.findInstituteIdsByChapterId("orphan")).thenReturn(List.of());
        assertDoesNotThrow(() -> guard("enforce").requireChapterAccess(SLIDES_ROUTE, user("u1", false, "STUDENT"), "orphan"));
        assertDoesNotThrow(() -> guard("enforce").requireChapterAccess(SLIDES_ROUTE, user("u1", false, "STUDENT"), ""));
        guard("off").requireChapterAccess(SLIDES_ROUTE, user("u1", false, "STUDENT"), CHAPTER);
        assertTrue(wouldRefuseLines().isEmpty());
    }

    @Test
    @DisplayName("Chapter: a failing lookup never changes the response under log")
    void chapterLookupFailure() {
        when(memberships.existsActiveMembershipForChapter(anyString(), anyString()))
                .thenThrow(new IllegalStateException("db down"));
        assertDoesNotThrow(() -> guard("log").requireChapterAccess(SLIDES_ROUTE, user("u1", false, "STUDENT"), CHAPTER));
        assertThrows(IllegalStateException.class,
                () -> guard("enforce").requireChapterAccess(SLIDES_ROUTE, user("u1", false, "STUDENT"), CHAPTER));
    }

    @Test
    @DisplayName("User hash: 12 hex characters of sha256, stable")
    void userHash() {
        assertEquals("bb82030dbc2b", LearnerContentAccessGuard.userHash("u1"));
        assertEquals("-", LearnerContentAccessGuard.userHash(null));
    }
}
