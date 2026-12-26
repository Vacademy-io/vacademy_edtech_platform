package vacademy.io.admin_core_service.features.live_session.controller;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.slf4j.LoggerFactory;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import vacademy.io.admin_core_service.core.security.GuardianLinkCacheService;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.core.security.ReadRule;
import vacademy.io.admin_core_service.core.security.ReadTestsGetSessions;
import vacademy.io.admin_core_service.core.security.RecordInstituteResolver;
import vacademy.io.admin_core_service.core.security.SignedInCaller;
import vacademy.io.admin_core_service.core.security.ValidatorWithRoleLookup;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.class_start.service.ClassStartService;
import vacademy.io.admin_core_service.features.institute_learner.repository.StudentSessionInstituteGroupMappingRepository;
import vacademy.io.admin_core_service.features.live_session.service.GetLiveSessionService;
import vacademy.io.admin_core_service.features.live_session.service.GetSessionByIdService;
import vacademy.io.admin_core_service.features.live_session.service.LearnerPastSessionService;
import vacademy.io.admin_core_service.features.live_session.service.LiveSessionAttendanceOnlyModeService;
import vacademy.io.admin_core_service.features.live_session.service.LiveSessionVisibilityService;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.mockito.Mockito.mock;

/**
 * Test support for the reading routes under {@code /get-sessions}: the real handlers and the real
 * rule of who they answer, with mocks for the services behind them, the lines the rule writes and
 * a count of what the rule asked.
 */
abstract class GetSessionsReadsTestSupport {

    static final String INSTITUTE = "inst-a";
    static final String OTHER_INSTITUTE = "inst-b";
    static final String SUPER_ADMIN = "ops-1";
    static final List<String> MODES = List.of("off", "log", "enforce");

    /** The real validator; it counts what is asked of it and what it has to fetch from elsewhere. */
    static class CountingValidator extends ValidatorWithRoleLookup {
        final AtomicInteger asked = new AtomicInteger();
        final AtomicInteger fetched = new AtomicInteger();

        /** Stands in for the allowlist of the environment, which a unit test cannot set. */
        @Override
        public boolean isPlatformSuperAdmin(CustomUserDetails user) {
            asked.incrementAndGet();
            return user != null && SUPER_ADMIN.equals(user.getUserId());
        }

        @Override
        public boolean isStaffPrincipal(CustomUserDetails user) {
            asked.incrementAndGet();
            return super.isStaffPrincipal(user);
        }

        @Override
        public boolean isStaffOfInstitute(CustomUserDetails user, String instituteId) {
            asked.incrementAndGet();
            return super.isStaffOfInstitute(user, instituteId);
        }

        @Override
        protected Optional<Set<String>> activeRoleNamesAt(String instituteId, String userId) {
            fetched.incrementAndGet();
            return super.activeRoleNamesAt(instituteId, userId);
        }

        @Override
        protected boolean learnersMayCreateCourses(String instituteId) {
            fetched.incrementAndGet();
            return super.learnersMayCreateCourses(instituteId);
        }
    }

    final CountingValidator validator = new CountingValidator();
    /** Where the institute of a record is read. */
    final RecordInstituteResolver records = mock(RecordInstituteResolver.class);
    /** Where a person's role rows are read. */
    final AuthService authService = mock(AuthService.class);
    /** Where a person's enrolments are read. */
    final StudentSessionInstituteGroupMappingRepository enrolments =
            mock(StudentSessionInstituteGroupMappingRepository.class);
    /** Where the children linked to a parent are read. */
    final GuardianLinkCacheService guardianLinks = mock(GuardianLinkCacheService.class);
    final GetLiveSessionService lists = mock(GetLiveSessionService.class);
    final GetSessionByIdService byId = mock(GetSessionByIdService.class);
    final LearnerPastSessionService pastOfLearner = mock(LearnerPastSessionService.class);
    final LiveSessionVisibilityService visibility = mock(LiveSessionVisibilityService.class);
    final LiveSessionAttendanceOnlyModeService attendanceOnly = mock(LiveSessionAttendanceOnlyModeService.class);
    final ClassStartService classStart = mock(ClassStartService.class);

    private final Logger logger = (Logger) LoggerFactory.getLogger(ReadRule.class);
    private final ListAppender<ILoggingEvent> lines = new ListAppender<>();
    private Level levelBefore;

    @BeforeEach
    void readTheLines() {
        levelBefore = logger.getLevel();
        logger.setLevel(Level.INFO);
        lines.start();
        logger.addAppender(lines);
    }

    @AfterEach
    void leaveNothingBehind() {
        logger.detachAppender(lines);
        logger.setLevel(levelBefore);
        RequestContextHolder.resetRequestAttributes();
    }

    /** The lines the rule wrote since the test began. */
    List<String> written() {
        return lines.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
    }

    /** The handlers with the rule in this mode. */
    GetSessionsListController controller(String mode) {
        return controller(mode, testsWith(validator));
    }

    /** The questions the rule asks, answered with this validator. */
    ReadTestsGetSessions testsWith(InstituteAccessValidator answering) {
        return new ReadTestsGetSessions(answering, records, authService, enrolments, guardianLinks);
    }

    GetSessionsListController controller(String mode, ReadTestsGetSessions tests) {
        return new GetSessionsListController(lists, byId, pastOfLearner, visibility, attendanceOnly, classStart,
                new ReadRule(mode), tests);
    }

    /**
     * This person's principal, with their request as the current one: the roles are those of the
     * institute their app selected (the {@code clientId} header), and none without one.
     */
    CustomUserDetails signedIn(SignedInCaller caller) {
        validator.knows(caller);
        MockHttpServletRequest request = new MockHttpServletRequest();
        if (caller.selected() != null) {
            request.addHeader("clientId", caller.selected());
        }
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        return caller.principal();
    }

    static SignedInCaller staff(String userId, String... roles) {
        return SignedInCaller.of(userId).with(INSTITUTE, roles).selecting(INSTITUTE);
    }

    static SignedInCaller learner(String userId) {
        return SignedInCaller.of(userId).with(INSTITUTE, "STUDENT").selecting(INSTITUTE);
    }

    static SignedInCaller superAdmin() {
        return SignedInCaller.of(SUPER_ADMIN).selecting(OTHER_INSTITUTE);
    }

    /** The line the rule writes for a caller it does not allow. */
    static String line(String word, String route, String reason, SignedInCaller caller, String mode) {
        return word + " route=" + route + " reason=" + reason + " user=" + caller.userId() + " institute="
                + (caller.selected() == null ? "-" : caller.selected()) + " mode=" + mode;
    }
}
