package vacademy.io.admin_core_service.features.centre;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.centre.service.CentreFeePlanEnrolment;
import vacademy.io.admin_core_service.features.centre.service.CentreSettings;
import vacademy.io.admin_core_service.features.centre.service.CollectionRights;
import vacademy.io.admin_core_service.features.enroll_invite.entity.EnrollInvite;
import vacademy.io.admin_core_service.features.enroll_invite.entity.PackageSessionLearnerInvitationToPaymentOption;
import vacademy.io.admin_core_service.features.enroll_invite.repository.PackageSessionLearnerInvitationToPaymentOptionRepository;
import vacademy.io.admin_core_service.features.fee_management.service.CpoValidationService;
import vacademy.io.admin_core_service.features.learner.dto.CentreFeePlanOptionsDTO;
import vacademy.io.admin_core_service.features.learner.dto.SubOrgEnrollRequestDTO;
import vacademy.io.admin_core_service.features.user_subscription.entity.PaymentOption;
import vacademy.io.admin_core_service.features.user_subscription.entity.PaymentPlan;
import vacademy.io.admin_core_service.features.user_subscription.repository.PaymentOptionRepository;
import vacademy.io.admin_core_service.features.user_subscription.repository.UserPlanRepository;
import vacademy.io.common.exceptions.VacademyException;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** The fee plans listed for a centre and a batch are exactly the ones an enrolment may name. */
class CentreFeePlanEnrolmentTest {

    private static final String INSTITUTE = "inst-1";
    private static final String CENTRE = "centre-a";
    private static final String OTHER_CENTRE = "centre-b";
    private static final String BATCH = "batch-1";

    private final CentreSettings settings = mock(CentreSettings.class);
    private final CollectionRights rights = mock(CollectionRights.class);
    private final PaymentOptionRepository options = mock(PaymentOptionRepository.class);
    private final PackageSessionLearnerInvitationToPaymentOptionRepository offered =
            mock(PackageSessionLearnerInvitationToPaymentOptionRepository.class);
    private final CpoValidationService cpoValidation = mock(CpoValidationService.class);
    private final UserPlanRepository userPlans = mock(UserPlanRepository.class);

    private final List<PackageSessionLearnerInvitationToPaymentOption> rows = new ArrayList<>();
    private final List<String> allOptionIds = new ArrayList<>();
    private CentreFeePlanEnrolment enrolment;

    @BeforeEach
    void setUp() {
        enrolment = new CentreFeePlanEnrolment(settings, rights, options, offered, cpoValidation, userPlans);
        when(options.findById(anyString())).thenReturn(Optional.empty());
        when(options.findByComplexPaymentOptionId(anyString())).thenReturn(Optional.empty());

        EnrollInvite headOffice = invite("invite-head-office", null);
        EnrollInvite ownCentre = invite("invite-own-centre", CENTRE);
        EnrollInvite otherCentre = invite("invite-other-centre", OTHER_CENTRE);

        PaymentOption oneTime = option("opt-head-office", "ONE_TIME", null);
        PaymentPlan price = new PaymentPlan();
        price.setActualPrice(1500);
        price.setCurrency("INR");
        oneTime.setPaymentPlans(List.of(price));
        offer(oneTime, headOffice);
        offer(option("opt-own-centre", "SUBSCRIPTION", null), ownCentre);
        offer(option("opt-other-centre", "ONE_TIME", null), otherCentre);
        offer(option("opt-free", "FREE", null), headOffice);
        PaymentOption both = option("opt-both", "ONE_TIME", null);
        offer(both, headOffice);
        offer(both, ownCentre);
        offer(option("opt-schedule", "CPO", "schedule-ok"), headOffice);
        offer(option("opt-schedule-unusable", "CPO", "schedule-unusable"), headOffice);
        offer(option("opt-schedule-unlinked", "CPO", null), headOffice);

        when(offered.findActiveByPackageSessionIdsAndInstituteId(List.of(BATCH), INSTITUTE)).thenReturn(rows);
        doThrow(new VacademyException("not usable")).when(cpoValidation)
                .validateCpoForPackageSession(BATCH, "schedule-unusable");
    }

    private void setting(boolean on) {
        when(settings.of(INSTITUTE)).thenReturn(new CentreSettings.Values(false, BigDecimal.ZERO, on));
    }

    private static EnrollInvite invite(String id, String subOrgId) {
        EnrollInvite invite = new EnrollInvite();
        invite.setId(id);
        invite.setInstituteId(INSTITUTE);
        invite.setSubOrgId(subOrgId);
        invite.setCurrency("INR");
        return invite;
    }

    private PaymentOption option(String id, String type, String scheduleId) {
        PaymentOption option = new PaymentOption();
        option.setId(id);
        option.setName(id);
        option.setType(type);
        option.setComplexPaymentOptionId(scheduleId);
        when(options.findById(id)).thenReturn(Optional.of(option));
        allOptionIds.add(id);
        return option;
    }

    private void offer(PaymentOption option, EnrollInvite invite) {
        PackageSessionLearnerInvitationToPaymentOption row = new PackageSessionLearnerInvitationToPaymentOption();
        row.setPaymentOption(option);
        row.setEnrollInvite(invite);
        rows.add(row);
    }

    private static SubOrgEnrollRequestDTO request(String optionId) {
        return SubOrgEnrollRequestDTO.builder().instituteId(INSTITUTE).subOrgId(CENTRE)
                .packageSessionId(BATCH).paymentOptionId(optionId).build();
    }

    /** The option ids an enrolment into the batch may name, each asked of resolve itself. */
    private Set<String> acceptedByResolve() {
        Set<String> accepted = new TreeSet<>();
        for (String id : allOptionIds) {
            try {
                if (enrolment.resolve(request(id), List.of(BATCH), "staff-1") != null) {
                    accepted.add(id);
                }
            } catch (VacademyException refused) {
                // not offered, or a fee schedule that cannot be used
            }
        }
        return accepted;
    }

    @Test
    void withTheSettingOffNothingIsListedAndNothingIsLookedUp() {
        setting(false);

        CentreFeePlanOptionsDTO listed = enrolment.options(INSTITUTE, CENTRE, BATCH);

        assertFalse(listed.isEnabled());
        assertTrue(listed.getOptions().isEmpty());
        verifyNoInteractions(offered, options, cpoValidation, userPlans);
    }

    @Test
    void whatIsListedIsExactlyWhatAnEnrolmentMayName() {
        setting(true);

        CentreFeePlanOptionsDTO listed = enrolment.options(INSTITUTE, CENTRE, BATCH);

        assertTrue(listed.isEnabled());
        Set<String> listedIds = listed.getOptions().stream()
                .map(CentreFeePlanOptionsDTO.Option::getPaymentOptionId)
                .collect(Collectors.toCollection(TreeSet::new));
        assertEquals(acceptedByResolve(), listedIds);
        assertEquals(Set.of("opt-head-office", "opt-own-centre", "opt-both", "opt-schedule"), listedIds);
        assertEquals(listedIds.size(), listed.getOptions().size(), "an option offered twice is listed once");
    }

    @Test
    void eachListedPlanSaysWhoOffersItAndThroughWhichInvite() {
        setting(true);

        Map<String, CentreFeePlanOptionsDTO.Option> byId = enrolment.options(INSTITUTE, CENTRE, BATCH).getOptions()
                .stream().collect(Collectors.toMap(CentreFeePlanOptionsDTO.Option::getPaymentOptionId,
                        Function.identity()));

        CentreFeePlanOptionsDTO.Option headOffice = byId.get("opt-head-office");
        assertEquals("INSTITUTE", headOffice.getOfferedBy());
        assertEquals("invite-head-office", headOffice.getEnrollInviteId());
        assertEquals(1500.0, headOffice.getAmount());
        assertEquals("INR", headOffice.getCurrency());
        assertFalse(headOffice.getIsFeeSchedule());

        assertEquals("CENTRE", byId.get("opt-own-centre").getOfferedBy());
        assertNull(byId.get("opt-own-centre").getAmount(), "no single price to show");

        // offered by both: the centre's own invite is the one used, as when enrolling
        CentreFeePlanOptionsDTO.Option both = byId.get("opt-both");
        assertEquals("CENTRE", both.getOfferedBy());
        assertEquals("invite-own-centre", both.getEnrollInviteId());
        assertEquals("invite-own-centre",
                enrolment.resolve(request("opt-both"), List.of(BATCH), "staff-1").invite().getId());

        CentreFeePlanOptionsDTO.Option schedule = byId.get("opt-schedule");
        assertTrue(schedule.getIsFeeSchedule());
        assertEquals("CPO", schedule.getType());
        assertEquals("schedule-ok", schedule.getComplexPaymentOptionId());
        assertNull(headOffice.getComplexPaymentOptionId());
        assertNull(schedule.getAmount());
    }

    @Test
    void anotherCentresPlanIsNeitherListedNorAccepted() {
        setting(true);

        assertTrue(enrolment.options(INSTITUTE, CENTRE, BATCH).getOptions().stream()
                .noneMatch(o -> "opt-other-centre".equals(o.getPaymentOptionId())));
        assertThrows(VacademyException.class,
                () -> enrolment.resolve(request("opt-other-centre"), List.of(BATCH), "staff-1"));
        // and it is that other centre's to use
        assertTrue(enrolment.options(INSTITUTE, OTHER_CENTRE, BATCH).getOptions().stream()
                .anyMatch(o -> "opt-other-centre".equals(o.getPaymentOptionId())));
    }

    @Test
    void aFreeOptionIsNotListedAndKeepsTheUsualFlow() {
        setting(true);

        assertTrue(enrolment.options(INSTITUTE, CENTRE, BATCH).getOptions().stream()
                .noneMatch(o -> "FREE".equals(o.getType())));
        assertNull(enrolment.resolve(request("opt-free"), List.of(BATCH), "staff-1"));
    }

    @Test
    void aListedPlanIsStillRefusedForMoreThanOneBatch() {
        setting(true);

        VacademyException refused = assertThrows(VacademyException.class,
                () -> enrolment.resolve(request("opt-head-office"), List.of(BATCH, "batch-2"), "staff-1"));
        assertEquals("A fee plan can be attached when enrolling into one batch at a time.", refused.getMessage());
    }

    @Test
    void withTheSettingOffAnEnrolmentNamingAPlanKeepsItsUsualFlow() {
        setting(false);

        assertNull(enrolment.resolve(request("opt-head-office"), List.of(BATCH), "staff-1"));
        verifyNoInteractions(offered);
    }
}
