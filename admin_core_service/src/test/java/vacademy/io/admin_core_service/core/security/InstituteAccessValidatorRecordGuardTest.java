package vacademy.io.admin_core_service.core.security;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;
import vacademy.io.common.exceptions.VacademyException;

import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The record check: staff of the institute a record belongs to. It decides when the global
 * flag is on or the institute is listed, and logs otherwise.
 */
class InstituteAccessValidatorRecordGuardTest {

    private static final String OWN = "inst-own";
    private static final String OTHER = "inst-other";
    private static final String SUPER_ADMIN_ID = "ops-1";

    private final InstituteAccessValidator validator = new InstituteAccessValidator() {
        @Override
        public boolean isPlatformSuperAdmin(CustomUserDetails user) {
            return user != null && Set.of(SUPER_ADMIN_ID).contains(user.getUserId());
        }
    };

    private final CustomUserDetails teacher = principal("teacher-1", true, "TEACHER");
    private ListAppender<ILoggingEvent> logs;

    @BeforeEach
    void setUp() {
        ValidatorSwitches.off(validator);
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("clientId", OWN);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        logs = new ListAppender<>();
        logs.start();
        ((Logger) LoggerFactory.getLogger(InstituteAccessValidator.class)).addAppender(logs);
    }

    @AfterEach
    void tearDown() {
        ((Logger) LoggerFactory.getLogger(InstituteAccessValidator.class)).detachAppender(logs);
        RequestContextHolder.resetRequestAttributes();
    }

    private static CustomUserDetails principal(String userId, boolean root, String... authorities) {
        UserServiceDTO dto = new UserServiceDTO();
        dto.setUserId(userId);
        dto.setUsername(userId);
        dto.setFullName("Test User");
        dto.setRootUser(root);
        dto.setAuthorities(List.of(authorities));
        return new CustomUserDetails(dto);
    }

    private List<String> wouldRefuseLines() {
        return logs.list.stream().map(ILoggingEvent::getFormattedMessage)
                .filter(m -> m.startsWith("INSTITUTE_GUARD_WOULD_REFUSE")).toList();
    }

    private void enforceGlobally() {
        ReflectionTestUtils.setField(validator, "instituteGuardsEnforced", true);
    }

    private void enforceFor(String institutes) {
        ReflectionTestUtils.setField(validator, "enforcedInstitutesRaw", institutes);
        ReflectionTestUtils.setField(validator, "enforcedInstitutes", null);
    }

    @Test
    @DisplayName("staff of the record's institute are allowed, with no log line")
    void ownInstitutePasses() {
        assertDoesNotThrow(() -> validator.guardStaffOfRecord("r", teacher, () -> List.of(OWN)));
        enforceGlobally();
        assertDoesNotThrow(() -> validator.guardStaffOfRecord("r", teacher, () -> List.of(OWN)));
        assertTrue(wouldRefuseLines().isEmpty());
    }

    @Test
    @DisplayName("enforcement off: the record check logs and does not decide")
    void logsWhenNotEnforced() {
        assertDoesNotThrow(() -> validator.guardStaffOfRecord("feePlans.update", teacher, () -> List.of(OTHER)));
        assertEquals(List.of("INSTITUTE_GUARD_WOULD_REFUSE route=feePlans.update user=teacher-1 "
                + "institute=inst-other reason=not_member previous=allow"), wouldRefuseLines());
    }

    @Test
    @DisplayName("global flag on: a record of another institute is refused")
    void enforceFlagRefuses() {
        enforceGlobally();
        assertThrows(ForbiddenException.class,
                () -> validator.guardStaffOfRecord("r", teacher, () -> List.of(OTHER)));
        assertTrue(wouldRefuseLines().isEmpty());
    }

    @Test
    @DisplayName("institute list: refused only when the record's institute is listed")
    void perInstituteListRefusesOnlyListed() {
        enforceFor("inst-x," + OTHER);
        assertThrows(ForbiddenException.class,
                () -> validator.guardStaffOfRecord("r", teacher, () -> List.of(OTHER)));
        assertTrue(wouldRefuseLines().isEmpty());

        assertDoesNotThrow(() -> validator.guardStaffOfRecord("r", teacher, () -> List.of("inst-unlisted")));
        assertEquals(1, wouldRefuseLines().size());
        assertTrue(wouldRefuseLines().get(0).contains("institute=inst-unlisted"));
    }

    @Test
    @DisplayName("institute list: staff of a listed institute still pass for their own records")
    void listedInstituteOwnStaffPass() {
        enforceFor(OWN);
        assertDoesNotThrow(() -> validator.guardStaffOfRecord("r", teacher, () -> List.of(OWN)));
        assertTrue(wouldRefuseLines().isEmpty());
    }

    @Test
    @DisplayName("enforcement off: an unresolved institute is logged as institute_unresolved")
    void unresolvedIsLoggedWhenNotEnforced() {
        enforceFor(OTHER);
        assertDoesNotThrow(() -> validator.guardStaffOfRecord("r1", teacher, List::of));
        assertDoesNotThrow(() -> validator.guardStaffOfRecord("r2", teacher, () -> null));
        assertDoesNotThrow(() -> validator.guardStaffOfRecord("r3", teacher, () -> java.util.Arrays.asList(null, " ")));
        assertEquals(List.of(
                "INSTITUTE_GUARD_WOULD_REFUSE route=r1 user=teacher-1 institute=null reason=institute_unresolved previous=allow",
                "INSTITUTE_GUARD_WOULD_REFUSE route=r2 user=teacher-1 institute=null reason=institute_unresolved previous=allow",
                "INSTITUTE_GUARD_WOULD_REFUSE route=r3 user=teacher-1 institute=null reason=institute_unresolved previous=allow"),
                wouldRefuseLines());
    }

    @Test
    @DisplayName("enforcement off: a failing lookup is logged and never reaches the caller")
    void failingLookupIsLoggedWhenNotEnforced() {
        assertDoesNotThrow(() -> validator.guardStaffOfRecord("r", teacher, () -> {
            throw new IllegalStateException("lookup failed");
        }));
        assertEquals(1, wouldRefuseLines().size());
        assertTrue(wouldRefuseLines().get(0).endsWith("reason=institute_unresolved previous=allow"));
        assertTrue(logs.list.stream().map(ILoggingEvent::getFormattedMessage)
                .anyMatch(m -> m.equals("INSTITUTE_GUARD_LOOKUP_FAILED route=r user=teacher-1 error=IllegalStateException")));
    }

    @Test
    @DisplayName("global flag on: an unresolved institute is refused, except for a platform super admin")
    void unresolvedRefusedWhenEnforced() {
        enforceGlobally();
        assertThrows(ForbiddenException.class, () -> validator.guardStaffOfRecord("r", teacher, List::of));
        assertThrows(ForbiddenException.class, () -> validator.guardStaffOfRecord("r", teacher, () -> {
            throw new IllegalStateException("lookup failed");
        }));
        assertDoesNotThrow(() -> validator.guardStaffOfRecord("r", principal(SUPER_ADMIN_ID, false), List::of));
    }

    @Test
    @DisplayName("the staff principal check applies whatever the flag")
    void staffPrincipalAlwaysApplies() {
        CustomUserDetails learner = principal("learner-1", true, "STUDENT");
        AtomicInteger lookups = new AtomicInteger();
        assertThrows(ForbiddenException.class, () -> validator.guardStaffOfRecord("r", learner, () -> {
            lookups.incrementAndGet();
            return List.of(OWN);
        }));
        assertEquals(0, lookups.get(), "a refused principal costs no lookup");
        assertThrows(ForbiddenException.class, () -> validator.guardStaffOfInstitute("r", learner, OWN));
    }

    @Test
    @DisplayName("enforcement off: the earlier check still runs and decides")
    void previousCheckStillDecidesWhenNotEnforced() {
        AtomicInteger previousRuns = new AtomicInteger();
        // New rule passes: previous runs.
        validator.guardRecord("r", teacher, () -> List.of(OWN), validator::requireInstituteStaffOrSuperAdmin,
                previousRuns::incrementAndGet);
        // New rule would refuse: previous runs, allowed.
        validator.guardRecord("r", teacher, () -> List.of(OTHER), validator::requireInstituteStaffOrSuperAdmin,
                previousRuns::incrementAndGet);
        assertEquals(2, previousRuns.get());
        // New rule would refuse and the earlier check refuses: its exception is the response.
        assertThrows(VacademyException.class, () -> validator.guardRecord("r", teacher, () -> List.of(OTHER),
                validator::requireInstituteStaffOrSuperAdmin, () -> {
                    throw new VacademyException("previous");
                }));
        assertTrue(wouldRefuseLines().get(wouldRefuseLines().size() - 1).endsWith("previous=refuse"));
    }

    @Test
    @DisplayName("enforced: the new rule decides and the earlier check is not consulted")
    void enforcedSkipsPreviousCheck() {
        enforceFor(OWN);
        AtomicInteger previousRuns = new AtomicInteger();
        validator.guardRecord("r", teacher, () -> List.of(OWN), validator::requireInstituteStaffOrSuperAdmin,
                previousRuns::incrementAndGet);
        assertEquals(0, previousRuns.get());
    }

    @Test
    @DisplayName("several institutes: each is checked on its own")
    void severalInstitutes() {
        assertDoesNotThrow(() -> validator.guardStaffOfRecord("r", teacher, () -> List.of(OWN, OTHER)));
        assertEquals(1, wouldRefuseLines().size());
        enforceFor(OTHER);
        assertThrows(ForbiddenException.class,
                () -> validator.guardStaffOfRecord("r", teacher, () -> List.of(OWN, OTHER)));
    }

    @Test
    @DisplayName("a platform super admin is allowed for any institute")
    void superAdminPassesWhenEnforced() {
        enforceGlobally();
        assertDoesNotThrow(() -> validator.guardStaffOfRecord("r", principal(SUPER_ADMIN_ID, false),
                () -> List.of(OTHER)));
    }

    @Test
    @DisplayName("log-only decisions: one line per route and request")
    void rootFlagOnlyLine() {
        CustomUserDetails rootLearner = principal("learner-1", true, "STUDENT");
        InstituteAccessValidator.logRootFlagOnly("doubts.staffViewer", rootLearner, false);
        InstituteAccessValidator.logRootFlagOnly("doubts.staffViewer", rootLearner, false);
        InstituteAccessValidator.logRootFlagOnly("doubts.other", rootLearner, true);
        InstituteAccessValidator.logRootFlagOnly("doubts.other", principal("u-2", false, "STUDENT"), false);
        assertEquals(List.of("INSTITUTE_GUARD_WOULD_REFUSE route=doubts.staffViewer user=learner-1 "
                + "institute=inst-own reason=root_flag_only previous=allow"), wouldRefuseLines());
    }
}
