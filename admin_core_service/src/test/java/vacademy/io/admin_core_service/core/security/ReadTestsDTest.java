package vacademy.io.admin_core_service.core.security;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * The answers of {@link ReadTestsD} with the real institute check: who counts as staff or as a
 * member of a record's institute, what a record about the caller is, and how many lookups an
 * answer takes. Every caller carries the root flag, as learners and staff both do.
 */
class ReadTestsDTest {

    private static final String HERE = "inst-here";
    private static final String ELSEWHERE = "inst-elsewhere";
    private static final String RECORD = "record-1";
    private static final String LEAD = "lead-1";

    private static final SignedInCaller ADMIN = SignedInCaller.of("staff-1").with(HERE, "ADMIN").selecting(HERE);
    private static final SignedInCaller COUNSELLOR =
            SignedInCaller.of("staff-2").with(HERE, "STUDENT", "COUNSELLOR").selecting(HERE);
    private static final SignedInCaller OWN_ROLE = SignedInCaller.of("staff-3").with(HERE, "FRONT DESK").selecting(HERE);
    private static final List<SignedInCaller> STAFF_HERE = List.of(ADMIN, COUNSELLOR, OWN_ROLE);

    private static final SignedInCaller LEARNER = SignedInCaller.of("learner-1").with(HERE, "STUDENT").selecting(HERE);
    private static final SignedInCaller PARENT = SignedInCaller.of("parent-1").with(HERE, "PARENT").selecting(HERE);
    private static final SignedInCaller SHOP = SignedInCaller.of("shop-1").with(HERE, "COMMERCE_POS_CASHIER").selecting(HERE);
    private static final List<SignedInCaller> MEMBERS_NOT_STAFF = List.of(LEARNER, PARENT, SHOP);

    /** Staff of another institute: with it selected, with this one selected, and with none. */
    private static final SignedInCaller STAFF_ELSEWHERE =
            SignedInCaller.of("other-1").with(ELSEWHERE, "ADMIN").selecting(ELSEWHERE);
    private static final List<SignedInCaller> NO_ROLE_HERE = List.of(STAFF_ELSEWHERE.selecting(HERE),
            ADMIN.selecting(null), SignedInCaller.of("nobody-1").selecting(HERE));

    private final ValidatorWithRoleLookup validator = new ValidatorWithRoleLookup();
    private final RecordInstituteResolver records = mock(RecordInstituteResolver.class);
    private final GuardianLinkCacheService guardianLinks = mock(GuardianLinkCacheService.class);
    private final ReadTestsD tests = new ReadTestsD(validator, records, guardianLinks);

    @AfterEach
    void tearDown() {
        RequestContextHolder.resetRequestAttributes();
    }

    /** The caller as the token filter leaves it on a request, with that request the current one. */
    private CustomUserDetails as(SignedInCaller caller) {
        validator.knows(caller);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(caller.request()));
        return caller.principal();
    }

    private void recordBelongsTo(String... institutes) {
        when(records.institutesOf(InstituteRecord.COURSE, List.of(RECORD)))
                .thenReturn(Map.of(RECORD, Set.of(institutes)));
    }

    private void leadBelongsTo(String institute) {
        Map<String, String> byLead = new LinkedHashMap<>();
        byLead.put(LEAD, institute);
        when(records.institutesByLead(List.of(LEAD))).thenReturn(byLead);
    }

    private static UserDTO account(String id) {
        UserDTO account = new UserDTO();
        account.setId(id);
        return account;
    }

    private static MockedStatic<SuperAdminAuthUtil> allowlist(String userId) {
        MockedStatic<SuperAdminAuthUtil> allowlist = mockStatic(SuperAdminAuthUtil.class);
        allowlist.when(() -> SuperAdminAuthUtil.isSuperAdminUserId(anyString()))
                .thenAnswer(call -> userId.equals(call.getArgument(0)));
        return allowlist;
    }

    // ── staff of a record's institute ──────────────────────────────────────────────────────

    @Test
    @DisplayName("staff of the record's institute: an admin, a counsellor who is also a learner, an institute's own role; one statement each")
    void staffOfTheRecordsInstitute() {
        recordBelongsTo(HERE);
        for (SignedInCaller staff : STAFF_HERE) {
            assertTrue(tests.staffOf(as(staff), InstituteRecord.COURSE, RECORD), staff.toString());
        }
        verify(records, times(STAFF_HERE.size())).institutesOf(InstituteRecord.COURSE, List.of(RECORD));
    }

    @Test
    @DisplayName("staff where the request is made is not staff of a record of another institute, of none, or of an id no record has")
    void staffOfAnotherInstitute() {
        recordBelongsTo(ELSEWHERE);
        assertFalse(tests.staffOf(as(ADMIN), InstituteRecord.COURSE, RECORD));

        recordBelongsTo();
        assertFalse(tests.staffOf(as(ADMIN), InstituteRecord.COURSE, RECORD));

        when(records.institutesOf(InstituteRecord.COURSE, List.of(RECORD))).thenReturn(Map.of());
        assertFalse(tests.staffOf(as(ADMIN), InstituteRecord.COURSE, RECORD));
        assertFalse(tests.staffOf(as(ADMIN), InstituteRecord.COURSE, null));
        verify(records, times(3)).institutesOf(any(), any());
    }

    @Test
    @DisplayName("a record of two institutes has the staff of both")
    void aRecordOfTwoInstitutes() {
        recordBelongsTo(ELSEWHERE, HERE);
        assertTrue(tests.staffOf(as(ADMIN), InstituteRecord.COURSE, RECORD));
        assertTrue(tests.staffOf(as(STAFF_ELSEWHERE), InstituteRecord.COURSE, RECORD));
    }

    @Test
    @DisplayName("a learner, a parent, a shop account and a caller without a role where the request is made are not staff, and nothing is looked up for them")
    void notStaffWhereTheRequestIsMade() {
        recordBelongsTo(HERE);
        leadBelongsTo(HERE);
        for (List<SignedInCaller> group : List.of(MEMBERS_NOT_STAFF, NO_ROLE_HERE)) {
            for (SignedInCaller caller : group) {
                assertFalse(tests.staffOf(as(caller), InstituteRecord.COURSE, RECORD), caller.toString());
                assertFalse(tests.staffOfLead(as(caller), LEAD), caller.toString());
                assertFalse(tests.staffHere(as(caller)), caller.toString());
                assertEquals(Set.of(), tests.leadsOfStaffInstitute(as(caller), List.of(LEAD)), caller.toString());
            }
        }
        assertFalse(tests.staffOf(null, InstituteRecord.COURSE, RECORD));
        assertFalse(tests.staffOfLead(null, LEAD));
        verifyNoInteractions(records);
    }

    @Test
    @DisplayName("staff of a lead's institute, by the lead's list or its application")
    void staffOfALead() {
        leadBelongsTo(HERE);
        for (SignedInCaller staff : STAFF_HERE) {
            assertTrue(tests.staffOfLead(as(staff), LEAD), staff.toString());
        }
        assertFalse(tests.staffOfLead(as(STAFF_ELSEWHERE), LEAD));
        verify(records, times(STAFF_HERE.size() + 1)).institutesByLead(List.of(LEAD));

        leadBelongsTo(null);
        assertFalse(tests.staffOfLead(as(ADMIN), LEAD));
        when(records.institutesByLead(List.of(LEAD))).thenReturn(Map.of());
        assertFalse(tests.staffOfLead(as(ADMIN), LEAD));
        assertFalse(tests.staffOfLead(as(ADMIN), " "));
    }

    @Test
    @DisplayName("of several leads, staff are handed those of their own institute, with one statement")
    void theLeadsOfTheStaffInstitute() {
        Map<String, String> byLead = new LinkedHashMap<>();
        byLead.put("lead-here-1", HERE);
        byLead.put("lead-elsewhere", ELSEWHERE);
        byLead.put("lead-of-nobody", null);
        byLead.put("lead-here-2", HERE);
        List<String> asked = List.of("lead-here-1", "lead-elsewhere", "lead-of-nobody", "lead-here-2", "lead-unknown");
        when(records.institutesByLead(asked)).thenReturn(byLead);

        assertEquals(Set.of("lead-here-1", "lead-here-2"), tests.leadsOfStaffInstitute(as(ADMIN), asked));
        assertEquals(Set.of("lead-elsewhere"), tests.leadsOfStaffInstitute(as(STAFF_ELSEWHERE), asked));
        verify(records, times(2)).institutesByLead(asked);

        assertEquals(Set.of(), tests.leadsOfStaffInstitute(as(ADMIN), List.of()));
        assertEquals(Set.of(), tests.leadsOfStaffInstitute(as(ADMIN), null));
        verify(records, times(2)).institutesByLead(any());
    }

    // ── a member of a record's institute ───────────────────────────────────────────────────

    @Test
    @DisplayName("a learner, a parent and staff of the record's institute are its members; one statement each")
    void membersOfTheRecordsInstitute() {
        recordBelongsTo(HERE);
        int asked = 0;
        for (List<SignedInCaller> group : List.of(STAFF_HERE, MEMBERS_NOT_STAFF)) {
            for (SignedInCaller member : group) {
                assertTrue(tests.memberOf(as(member), InstituteRecord.COURSE, RECORD), member.toString());
                asked++;
            }
        }
        verify(records, times(asked)).institutesOf(InstituteRecord.COURSE, List.of(RECORD));

        recordBelongsTo(ELSEWHERE);
        assertFalse(tests.memberOf(as(LEARNER), InstituteRecord.COURSE, RECORD));
        recordBelongsTo();
        assertFalse(tests.memberOf(as(LEARNER), InstituteRecord.COURSE, RECORD));
    }

    @Test
    @DisplayName("a caller without a role where the request is made is no member, and nothing is looked up")
    void noMemberWithoutARole() {
        recordBelongsTo(HERE);
        for (SignedInCaller caller : NO_ROLE_HERE) {
            assertFalse(tests.memberOf(as(caller), InstituteRecord.COURSE, RECORD), caller.toString());
        }
        assertFalse(tests.memberOf(null, InstituteRecord.COURSE, RECORD));
        verifyNoInteractions(records);
    }

    // ── an account of the record, staff, or a guardian ─────────────────────────────────────

    @Test
    @DisplayName("an account the record is about, and staff, pass without the guardian link being read")
    void anAccountOfTheRecordOrStaff() {
        assertTrue(tests.accountStaffOrGuardian(as(PARENT), PARENT.userId(), "child-1"));
        assertTrue(tests.accountStaffOrGuardian(as(LEARNER), "parent-9", LEARNER.userId()));
        for (SignedInCaller staff : STAFF_HERE) {
            assertTrue(tests.accountStaffOrGuardian(as(staff), "parent-9", "child-1"), staff.toString());
        }
        verifyNoInteractions(guardianLinks);
    }

    @Test
    @DisplayName("another account passes as a guardian linked to an account of the record, and not without the link")
    void aLinkedGuardian() {
        when(guardianLinks.childrenOf(PARENT.userId())).thenReturn(List.of(account("child-7"), account("child-1")));
        assertTrue(tests.accountStaffOrGuardian(as(PARENT), "parent-9", "child-1"));
        assertFalse(tests.accountStaffOrGuardian(as(PARENT), "parent-9", "child-2"));
        verify(guardianLinks, times(2)).childrenOf(PARENT.userId());

        when(guardianLinks.childrenOf(LEARNER.userId())).thenReturn(null);
        assertFalse(tests.accountStaffOrGuardian(as(LEARNER), "parent-9", "child-1"));
    }

    @Test
    @DisplayName("a record about nobody, and a caller without an id, are nobody's own")
    void nobodysOwn() {
        assertFalse(tests.accountStaffOrGuardian(as(PARENT), null, " "));
        assertFalse(tests.accountStaffOrGuardian(as(PARENT)));
        assertFalse(tests.accountStaffOrGuardian(null, "parent-9", "child-1"));
        verifyNoInteractions(guardianLinks);
    }

    // ── a lookup that fails, and the platform's own staff ──────────────────────────────────

    @Test
    @DisplayName("a lookup that fails is thrown on, never turned into an answer")
    void aFailedLookupIsThrownOn() {
        when(records.institutesOf(any(), any())).thenThrow(new IllegalStateException("no connection"));
        when(records.institutesByLead(any())).thenThrow(new IllegalStateException("no connection"));
        when(guardianLinks.childrenOf(anyString())).thenThrow(new IllegalStateException("no answer"));

        assertThrows(IllegalStateException.class, () -> tests.staffOf(as(ADMIN), InstituteRecord.COURSE, RECORD));
        assertThrows(IllegalStateException.class, () -> tests.memberOf(as(LEARNER), InstituteRecord.COURSE, RECORD));
        assertThrows(IllegalStateException.class, () -> tests.staffOfLead(as(ADMIN), LEAD));
        assertThrows(IllegalStateException.class, () -> tests.leadsOfStaffInstitute(as(ADMIN), List.of(LEAD)));
        assertThrows(IllegalStateException.class, () -> tests.accountStaffOrGuardian(as(PARENT), "parent-9", "child-1"));
    }

    @Test
    @DisplayName("a platform super admin passes every test, in any institute, and nothing is looked up")
    void aPlatformSuperAdmin() {
        SignedInCaller platform = SignedInCaller.of("platform-1").selecting(ELSEWHERE);
        try (MockedStatic<SuperAdminAuthUtil> ignored = allowlist(platform.userId())) {
            assertTrue(tests.staffOf(as(platform), InstituteRecord.COURSE, RECORD));
            assertTrue(tests.staffOfLead(as(platform), LEAD));
            assertTrue(tests.memberOf(as(platform), InstituteRecord.COURSE, RECORD));
            assertTrue(tests.staffHere(as(platform)));
            assertTrue(tests.accountStaffOrGuardian(as(platform), "parent-9", "child-1"));
            // The same list does not make anyone else pass.
            assertFalse(tests.staffOf(as(LEARNER), InstituteRecord.COURSE, RECORD));
        }
        verifyNoInteractions(records, guardianLinks);
    }
}
