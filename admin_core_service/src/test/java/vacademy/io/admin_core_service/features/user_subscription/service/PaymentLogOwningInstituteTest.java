package vacademy.io.admin_core_service.features.user_subscription.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.admin_core_service.features.enroll_invite.entity.EnrollInvite;
import vacademy.io.admin_core_service.features.user_subscription.entity.PaymentLog;
import vacademy.io.admin_core_service.features.user_subscription.entity.UserPlan;
import vacademy.io.admin_core_service.features.user_subscription.repository.PaymentLogRepository;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The institute a Cashfree log belongs to, as the sweep and the status check resolve it before
 * asking the gateway: plan → enrolment invite, else the institute stored with the request.
 * And the status read the check relies on.
 */
class PaymentLogOwningInstituteTest {

    private PaymentLogRepository repository;
    private PaymentLogService service;

    @BeforeEach
    void setUp() {
        repository = mock(PaymentLogRepository.class);
        service = new PaymentLogService();
        ReflectionTestUtils.setField(service, "paymentLogRepository", repository);
    }

    @Test
    void planLogResolvesThroughItsEnrolmentInvite() {
        EnrollInvite invite = new EnrollInvite();
        invite.setInstituteId("inst-plan");
        UserPlan plan = new UserPlan();
        plan.setEnrollInvite(invite);
        PaymentLog log = new PaymentLog();
        log.setId("pl-1");
        log.setUserPlan(plan);
        log.setPaymentSpecificData("{\"originalRequest\":{\"institute_id\":\"inst-other\"}}");

        assertEquals("inst-plan", service.resolveOwningInstituteId(log));
    }

    @Test
    void logWithoutPlanUsesTheStoredRequestInstitute() {
        PaymentLog snake = new PaymentLog();
        snake.setId("pl-2");
        snake.setPaymentSpecificData("{\"originalRequest\":{\"institute_id\":\"inst-1\"}}");
        PaymentLog camel = new PaymentLog();
        camel.setId("pl-3");
        camel.setPaymentSpecificData("{\"originalRequest\":{\"instituteId\":\"inst-2\"}}");

        assertEquals("inst-1", service.resolveOwningInstituteId(snake));
        assertEquals("inst-2", service.resolveOwningInstituteId(camel));
    }

    @Test
    void nothingStoredResolvesToNull() {
        PaymentLog log = new PaymentLog();
        log.setId("pl-4");
        assertNull(service.resolveOwningInstituteId(log));
    }

    @Test
    void currentStatusIsReadFromTheDatabase() {
        when(repository.findPaymentStatusById("pl-1")).thenReturn(List.of("PAYMENT_PENDING"));
        when(repository.findPaymentStatusById("pl-x")).thenReturn(List.of());
        when(repository.findPaymentStatusById("pl-n")).thenReturn(Arrays.asList((String) null));

        assertEquals("PAYMENT_PENDING", service.findCurrentPaymentStatus("pl-1"));
        assertNull(service.findCurrentPaymentStatus("pl-x"));
        assertNull(service.findCurrentPaymentStatus("pl-n"));
        assertNull(service.findCurrentPaymentStatus(""));
    }
}
