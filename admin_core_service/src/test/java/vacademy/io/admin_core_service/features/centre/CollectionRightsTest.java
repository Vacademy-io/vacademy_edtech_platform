package vacademy.io.admin_core_service.features.centre;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.admin_core_service.features.centre.service.CentreScopeGuard;
import vacademy.io.admin_core_service.features.centre.service.CentreSettings;
import vacademy.io.admin_core_service.features.centre.service.CollectionRights;
import vacademy.io.admin_core_service.features.centre.service.CollectionRights.Action;
import vacademy.io.admin_core_service.features.centre.service.CollectionRights.Outcome;
import vacademy.io.admin_core_service.features.centre.service.CollectionRights.Target;
import vacademy.io.admin_core_service.features.faculty.repository.FacultySubjectPackageSessionMappingRepository;
import vacademy.io.admin_core_service.features.fee_management.dto.DiscountSpecDTO;
import vacademy.io.common.exceptions.ForbiddenException;
import vacademy.io.common.exceptions.VacademyException;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Who may record a payment or give a discount: the default, and what the centre setting opens. */
class CollectionRightsTest {

    private static final String INSTITUTE = "inst-1";
    private static final String STAFF = "centre-staff";
    private static final String ADMIN = "head-office-admin";
    private static final String PLAN = "plan-1";

    private final FacultySubjectPackageSessionMappingRepository links = mock(FacultySubjectPackageSessionMappingRepository.class);
    private final CentreSettings settings = mock(CentreSettings.class);
    private final CentreScopeGuard guard = mock(CentreScopeGuard.class);
    private final EntityManager entityManager = mock(EntityManager.class);
    private CollectionRights rights;
    private BigDecimal planGross = new BigDecimal("3000");

    @BeforeEach
    void setUp() {
        rights = new CollectionRights(links, settings, guard);
        ReflectionTestUtils.setField(rights, "entityManager", entityManager);
        when(links.findDistinctSubOrgIdsByUserAndLinkage(eq(STAFF), anyList())).thenReturn(List.of("centre-a"));
        when(links.findDistinctSubOrgIdsByUserAndLinkage(eq(ADMIN), anyList())).thenReturn(List.of());
        // the record's institute, the caller's centres in it, and the plan's fee
        when(entityManager.createNativeQuery(anyString())).thenAnswer(call -> {
            String sql = call.getArgument(0, String.class);
            Query query = mock(Query.class);
            when(query.setParameter(anyString(), any())).thenReturn(query);
            if (sql.contains("FROM institute_suborg")) {
                when(query.getResultList()).thenReturn(List.of("centre-a"));
            } else if (sql.contains("SUM(")) {
                when(query.getSingleResult()).thenAnswer(x -> planGross);
            } else {
                when(query.getResultList()).thenReturn(List.of(INSTITUTE));
            }
            return query;
        });
        when(guard.planWithin(Set.of("centre-a"), PLAN)).thenReturn(true);
    }

    private void setting(boolean collection, String limit) {
        when(settings.of(INSTITUTE)).thenReturn(new CentreSettings.Values(collection, new BigDecimal(limit), collection));
    }

    @Test
    void aCallerWithNoCentreAssignmentIsNeverAffected() {
        for (Action action : Action.values()) {
            assertTrue(rights.decide(ADMIN, action, Target.plan(PLAN), () -> new BigDecimal("90")).allowed());
        }
        verifyNoInteractions(settings, guard);
        assertTrue(rights.decide(null, Action.RECORD_PAYMENT, Target.plan(PLAN), null).allowed(), "internal call");
    }

    @Test
    void anInstituteAdminWithACentreAssignmentIsNeverNarrowed() {
        setting(false, "0");
        when(guard.callerIsInstituteAdmin(STAFF, INSTITUTE)).thenReturn(true);
        for (Action action : Action.values()) {
            assertTrue(rights.decide(STAFF, action, Target.plan("plan-of-centre-b"), () -> new BigDecimal("90")).allowed());
        }
        rights.requireEnrolmentDiscountWithinLimit(STAFF, INSTITUTE, new BigDecimal("90"));
    }

    @Test
    void byDefaultCentreStaffAreRefusedWithTheSameMessageAsBefore() {
        setting(false, "0");
        assertEquals(Outcome.INSTITUTE_ONLY, rights.decide(STAFF, Action.RECORD_PAYMENT, Target.plan(PLAN), null).outcome());
        VacademyException payment = assertThrows(VacademyException.class,
                () -> rights.require(STAFF, Action.RECORD_PAYMENT, Target.plan(PLAN), null));
        assertEquals("Only the parent institute admin can record offline payment on a CPO ledger.", payment.getMessage());
        VacademyException discount = assertThrows(VacademyException.class,
                () -> rights.require(STAFF, Action.PLAN_DISCOUNT, Target.plan(PLAN), () -> BigDecimal.ONE));
        assertEquals("Only the parent institute admin can apply CPO discount on a CPO ledger.", discount.getMessage());
        assertEquals("Only the parent institute admin can modify installment on a CPO ledger.",
                assertThrows(VacademyException.class, () -> rights.require(STAFF, Action.MODIFY_INSTALLMENT,
                        Target.bills(List.of("bill-1")), null)).getMessage());
        assertEquals("Only the parent institute admin can split an installment on a CPO ledger.",
                assertThrows(VacademyException.class, () -> rights.require(STAFF, Action.SPLIT_INSTALLMENT,
                        Target.bills(List.of("bill-1")), null)).getMessage());
    }

    @Test
    void withCentreCollectionOnOwnCentrePaymentsAndDiscountsWithinTheLimitAreAllowed() {
        setting(true, "10");
        assertDoesNotThrow(() -> rights.require(STAFF, Action.RECORD_PAYMENT, Target.plan(PLAN), null));
        assertDoesNotThrow(() -> rights.require(STAFF, Action.PLAN_DISCOUNT, Target.plan(PLAN), () -> new BigDecimal("10")));
        assertDoesNotThrow(() -> rights.require(STAFF, Action.PLAN_DISCOUNT, Target.plan(PLAN), () -> null),
                "removing a discount");
    }

    @Test
    void aDiscountAboveTheLimitIsRefused() {
        setting(true, "10");
        assertEquals(Outcome.ABOVE_DISCOUNT_LIMIT,
                rights.decide(STAFF, Action.PLAN_DISCOUNT, Target.plan(PLAN), () -> new BigDecimal("10.01")).outcome());
        VacademyException refused = assertThrows(VacademyException.class,
                () -> rights.require(STAFF, Action.PLAN_DISCOUNT, Target.plan(PLAN), () -> new BigDecimal("25")));
        assertTrue(refused.getMessage().contains("10%"));
        setting(true, "0"); // collection on, no discount limit configured: no discount at all
        assertEquals(Outcome.ABOVE_DISCOUNT_LIMIT,
                rights.decide(STAFF, Action.PLAN_DISCOUNT, Target.plan(PLAN), () -> new BigDecimal("1")).outcome());
    }

    @Test
    void anotherCentresLearnerIsRefusedEvenWithTheSettingOn() {
        setting(true, "50");
        when(guard.planWithin(Set.of("centre-a"), "plan-of-centre-b")).thenReturn(false);
        assertEquals(Outcome.OTHER_CENTRE,
                rights.decide(STAFF, Action.RECORD_PAYMENT, Target.plan("plan-of-centre-b"), null).outcome());
        assertThrows(ForbiddenException.class,
                () -> rights.require(STAFF, Action.RECORD_PAYMENT, Target.plan("plan-of-centre-b"), null));
        assertThrows(ForbiddenException.class,
                () -> rights.require(STAFF, Action.PLAN_DISCOUNT, Target.plan("plan-of-centre-b"), () -> BigDecimal.ONE));
    }

    @Test
    void otherLedgerChangesStayWithTheInstituteWhateverTheSetting() {
        setting(true, "100");
        assertEquals(Outcome.INSTITUTE_ONLY,
                rights.decide(STAFF, Action.MODIFY_INSTALLMENT, Target.bills(List.of("bill-1")), null).outcome());
        assertEquals(Outcome.INSTITUTE_ONLY,
                rights.decide(STAFF, Action.SPLIT_INSTALLMENT, Target.bills(List.of("bill-1")), null).outcome());
    }

    @Test
    void theDiscountIsOnlyWorkedOutForCentreStaffOfTheRecordsCentre() {
        setting(true, "10");
        AtomicInteger asked = new AtomicInteger();
        rights.decide(ADMIN, Action.PLAN_DISCOUNT, Target.plan(PLAN), () -> {
            asked.incrementAndGet();
            return BigDecimal.TEN;
        });
        assertEquals(0, asked.get());
    }

    @Test
    void aFailedAssignmentLookupLetsTheWriteThroughAsBefore() {
        when(links.findDistinctSubOrgIdsByUserAndLinkage(eq("someone"), anyList())).thenThrow(new IllegalStateException("down"));
        assertTrue(rights.decide("someone", Action.RECORD_PAYMENT, Target.plan(PLAN), null).allowed());
        assertFalse(rights.isCentreStaff("someone"));
    }

    @Test
    void aDiscountIsMeasuredAgainstThePlansFee() {
        DiscountSpecDTO percent = DiscountSpecDTO.builder().type("PERCENTAGE").value(12.5).build();
        assertEquals(0, new BigDecimal("12.5").compareTo(rights.planDiscountPercent(PLAN, percent, null)));
        DiscountSpecDTO flat = DiscountSpecDTO.builder().type("FLAT").value(300.0).build();
        assertEquals(0, new BigDecimal("10").compareTo(rights.planDiscountPercent(PLAN, flat, null)));
        // custom shares: their sum is the discount
        assertEquals(0, new BigDecimal("20").compareTo(rights.planDiscountPercent(PLAN, flat,
                Map.of("bill-1", new BigDecimal("400"), "bill-2", new BigDecimal("200")))));
        assertNull(rights.planDiscountPercent(PLAN, null, null));
        planGross = BigDecimal.ZERO;
        assertEquals(0, new BigDecimal("100").compareTo(rights.planDiscountPercent(PLAN, flat, null)),
                "no fee to measure against: never under a limit");
    }

    @Test
    void enrolmentDiscountsByCentreStaffAreHeldToTheLimit() {
        setting(true, "10");
        assertDoesNotThrow(() -> rights.requireEnrolmentDiscountWithinLimit(STAFF, INSTITUTE, new BigDecimal("10")));
        assertThrows(VacademyException.class,
                () -> rights.requireEnrolmentDiscountWithinLimit(STAFF, INSTITUTE, new BigDecimal("11")));
        assertDoesNotThrow(() -> rights.requireEnrolmentDiscountWithinLimit(ADMIN, INSTITUTE, new BigDecimal("80")));
    }

    @Test
    void theSettingsDefaultToTheBehaviourBeforeTheyExisted() throws Exception {
        ObjectMapper json = new ObjectMapper();
        java.lang.reflect.Method parse = CentreSettings.class.getDeclaredMethod("parse", com.fasterxml.jackson.databind.JsonNode.class);
        parse.setAccessible(true);
        CentreSettings.Values none = (CentreSettings.Values) parse.invoke(null, json.readTree("{\"scopeFinanceToCentre\":true}"));
        assertFalse(none.centreCollection());
        assertFalse(none.centreFeePlanEnrolment());
        assertEquals(0, BigDecimal.ZERO.compareTo(none.centreMaxDiscountPercent()));

        CentreSettings.Values on = (CentreSettings.Values) parse.invoke(null,
                json.readTree("{\"centreCollection\":true,\"centreMaxDiscountPercent\":\"12.5\"}"));
        assertTrue(on.centreCollection());
        assertTrue(on.centreFeePlanEnrolment(), "follows centreCollection when not set");
        assertEquals(0, new BigDecimal("12.5").compareTo(on.centreMaxDiscountPercent()));

        CentreSettings.Values split = (CentreSettings.Values) parse.invoke(null,
                json.readTree("{\"centreCollection\":true,\"centreFeePlanEnrolment\":false,\"centreMaxDiscountPercent\":250}"));
        assertFalse(split.centreFeePlanEnrolment());
        assertEquals(0, new BigDecimal("100").compareTo(split.centreMaxDiscountPercent()), "capped at 100");

        CentreSettings.Values enrolOnly = (CentreSettings.Values) parse.invoke(null,
                json.readTree("{\"centreFeePlanEnrolment\":true,\"centreMaxDiscountPercent\":-5}"));
        assertFalse(enrolOnly.centreCollection());
        assertTrue(enrolOnly.centreFeePlanEnrolment());
        assertEquals(0, BigDecimal.ZERO.compareTo(enrolOnly.centreMaxDiscountPercent()));
    }
}
