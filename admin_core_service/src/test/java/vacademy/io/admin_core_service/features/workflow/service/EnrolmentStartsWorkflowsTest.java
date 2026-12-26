package vacademy.io.admin_core_service.features.workflow.service;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.util.ReflectionUtils;
import vacademy.io.admin_core_service.features.enroll_invite.entity.EnrollInvite;
import vacademy.io.admin_core_service.features.enroll_invite.entity.PackageSessionLearnerInvitationToPaymentOption;
import vacademy.io.admin_core_service.features.enroll_invite.repository.PackageSessionLearnerInvitationToPaymentOptionRepository;
import vacademy.io.admin_core_service.features.enroll_invite.service.EnrollInviteService;
import vacademy.io.admin_core_service.features.enrollment_policy.service.ReenrollmentGapValidationService;
import vacademy.io.admin_core_service.features.institute_learner.service.LearnerEnrollmentEntryService;
import vacademy.io.admin_core_service.features.learner.service.LearnerEnrollRequestService;
import vacademy.io.admin_core_service.features.learner_payment_option_operation.service.PaymentOptionOperationFactory;
import vacademy.io.admin_core_service.features.learner_payment_option_operation.service.PaymentOptionOperationStrategy;
import vacademy.io.admin_core_service.features.packages.repository.PackageSessionRepository;
import vacademy.io.admin_core_service.features.product_page.service.ProductPageEnrollmentService;
import vacademy.io.admin_core_service.features.user_subscription.entity.PaymentOption;
import vacademy.io.admin_core_service.features.user_subscription.entity.UserPlan;
import vacademy.io.admin_core_service.features.user_subscription.enums.PaymentOptionType;
import vacademy.io.admin_core_service.features.user_subscription.service.PaymentOptionService;
import vacademy.io.admin_core_service.features.user_subscription.service.UserPlanService;
import vacademy.io.admin_core_service.features.workflow.engine.WorkflowRun;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.auth.dto.learner.LearnerEnrollRequestDTO;
import vacademy.io.common.auth.dto.learner.LearnerEnrollResponseDTO;
import vacademy.io.common.auth.dto.learner.LearnerPackageSessionsEnrollDTO;
import vacademy.io.common.institute.entity.session.PackageSession;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * An enrolment starts the workflows its batch lists. The person who enrolled is one of the institute they
 * enrolled in for the runs of that institute's workflows, and for no other: {@link WorkflowRun#forPeople}.
 */
class EnrolmentStartsWorkflowsTest {

    /** The batch lists a workflow of the institute, and one of another institute. */
    private static final Map<String, String> INSTITUTE_OF = Map.of("wf-1", "inst-1", "wf-2", "inst-2");
    private static final List<WorkflowRun> EXPECTED = List.of(
            new WorkflowRun("wf-1", "inst-1", Set.of("user-1")), new WorkflowRun("wf-2", "inst-2"));

    private final PackageSession batch = new PackageSession();
    private final List<WorkflowRun> runs = new ArrayList<>();
    private final List<Map<String, Object>> contexts = new ArrayList<>();

    private static <T> T withMocks(T service) throws Exception {
        for (Field field : service.getClass().getDeclaredFields()) {
            if (field.isAnnotationPresent(Autowired.class) && !Modifier.isFinal(field.getType().getModifiers())) {
                field.setAccessible(true);
                field.set(service, mock(field.getType()));
            }
        }
        return service;
    }

    private static <T> T given(Object service, Class<T> type) {
        Field field = ReflectionUtils.findField(service.getClass(), null, type);
        ReflectionUtils.makeAccessible(field);
        return type.cast(ReflectionUtils.getField(field, service));
    }

    /** The batch, the workflows it lists, and an engine that notes what each run starts with. */
    private void listWorkflows(Object service) {
        batch.setId("ps-1");
        when(given(service, PackageSessionRepository.class).findById("ps-1")).thenReturn(Optional.of(batch));
        LearnerEnrollmentEntryService entries = given(service, LearnerEnrollmentEntryService.class);
        when(entries.hasWorkflowConfiguration(batch)).thenReturn(true);
        when(entries.getWorkflowIds(batch)).thenReturn(List.of("wf-1", "wf-2"));
        when(given(service, WorkflowEngineService.class).run(anyString(), anyMap())).thenAnswer(call -> {
            String workflowId = call.getArgument(0);
            runs.add(WorkflowRun.starting(workflowId, INSTITUTE_OF.get(workflowId)));
            contexts.add(call.getArgument(1));
            return Map.of();
        });
    }

    private static UserDTO learner() {
        UserDTO user = new UserDTO();
        user.setId("user-1");
        user.setFullName("Asha Rao");
        user.setEmail("asha.rao@example.com");
        user.setMobileNumber("919999999999");
        return user;
    }

    private void theRunsKnowTheLearner() {
        assertEquals(EXPECTED, runs);
        for (Map<String, Object> context : contexts) {
            assertEquals("inst-1", context.get("instituteIdForWhatsapp"));
            assertEquals("user-1", ((Map<?, ?>) ((List<?>) context.get("users")).get(0)).get("user_id"));
        }
    }

    @Test
    void aFreeEnrolmentThroughAnInvite() throws Exception {
        LearnerEnrollRequestService service = withMocks(new LearnerEnrollRequestService());
        listWorkflows(service);
        EnrollInvite invite = new EnrollInvite();
        invite.setId("invite-1");
        invite.setInstituteId("inst-1");
        when(given(service, EnrollInviteService.class).findById("invite-1")).thenReturn(invite);
        PaymentOption free = new PaymentOption();
        free.setId("option-1");
        free.setType(PaymentOptionType.FREE.name());
        when(given(service, PaymentOptionService.class).findById("option-1")).thenReturn(free);
        PackageSessionLearnerInvitationToPaymentOption link = new PackageSessionLearnerInvitationToPaymentOption();
        link.setPackageSession(batch);
        when(given(service, PackageSessionLearnerInvitationToPaymentOptionRepository.class)
                .findByEnrollInvite_IdInAndPaymentOption_IdInAndPackageSession_IdInAndStatusIn(any(), any(), any(), any()))
                .thenReturn(List.of(link));
        when(given(service, ReenrollmentGapValidationService.class).validateGapForPackageSessions(any(), any(), any(), any()))
                .thenReturn(ReenrollmentGapValidationService.GapValidationResult.builder().allowed(true).build());
        UserPlan plan = new UserPlan();
        plan.setId("plan-1");
        plan.setStatus("ACTIVE");
        when(given(service, UserPlanService.class).createUserPlan(any(), any(), any(), any(), any(), any(), any(), any(),
                any(), any(), any(), anyInt())).thenReturn(plan);
        PaymentOptionOperationStrategy enrol = mock(PaymentOptionOperationStrategy.class);
        when(enrol.enrollLearnerToBatch(any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(new LearnerEnrollResponseDTO());
        when(given(service, PaymentOptionOperationFactory.class).getStrategy(PaymentOptionType.FREE)).thenReturn(enrol);

        LearnerPackageSessionsEnrollDTO enrolment = new LearnerPackageSessionsEnrollDTO();
        enrolment.setEnrollInviteId("invite-1");
        enrolment.setPaymentOptionId("option-1");
        enrolment.setPackageSessionIds(new ArrayList<>(List.of("ps-1")));
        LearnerEnrollRequestDTO request = new LearnerEnrollRequestDTO();
        request.setInstituteId("inst-1");
        request.setUser(learner());
        request.setLearnerPackageSessionEnroll(enrolment);

        assertEquals("plan-1", service.recordLearnerRequest(request, new HashMap<>()).getUserPlanId());

        theRunsKnowTheLearner();
    }

    @Test
    void anEnrolmentThroughAProductPage() throws Exception {
        ProductPageEnrollmentService service = withMocks(new ProductPageEnrollmentService());
        listWorkflows(service);

        ReflectionTestUtils.invokeMethod(service, "triggerPostEnrollmentActions",
                learner(), "inst-1", List.of(), List.of("ps-1"), true);

        theRunsKnowTheLearner();
    }
}
