package vacademy.io.admin_core_service.features.user_subscription.service;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.admin_core_service.features.user_subscription.entity.PaymentLog;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * A pending payment the gateway refunded itself (paid on the QR of a closed checkout) reads
 * GATEWAY_REFUNDED at once, ahead of the 24-hour abandoned rule; a paid one stays paid.
 */
class PaymentLogGatewayRefundedStatusTest {

    private static final String QR_DATA = "{\"originalRequest\":{},\"closed_checkout_qr_payments\":"
            + "[{\"payment_id\":\"pay_T1\",\"refund_status\":\"processed\"}]}";

    private static String status(String paymentStatus, String data, LocalDateTime createdAt) {
        PaymentLogService service = new PaymentLogService();
        ReflectionTestUtils.setField(service, "abandonedAfterHours", 24L);
        PaymentLog log = new PaymentLog();
        log.setPaymentStatus(paymentStatus);
        log.setPaymentSpecificData(data);
        log.setCreatedAt(createdAt);
        return ReflectionTestUtils.invokeMethod(service, "calculateCurrentPaymentStatus", log);
    }

    @Test
    void aRefundedQrCheckoutReadsGatewayRefundedEvenWithinADay() {
        assertEquals("GATEWAY_REFUNDED", status("PAYMENT_PENDING", QR_DATA, LocalDateTime.now().minusMinutes(5)));
        assertEquals("GATEWAY_REFUNDED", status("PAYMENT_PENDING", QR_DATA, LocalDateTime.now().minusDays(3)));
    }

    @Test
    void otherPaymentsKeepTheirStatus() {
        assertEquals("PAYMENT_PENDING", status("PAYMENT_PENDING", "{\"originalRequest\":{}}", LocalDateTime.now()));
        assertEquals("ABANDONED", status("PAYMENT_PENDING", null, LocalDateTime.now().minusDays(3)));
        assertEquals("PAID", status("PAID", QR_DATA, LocalDateTime.now()));
    }
}
