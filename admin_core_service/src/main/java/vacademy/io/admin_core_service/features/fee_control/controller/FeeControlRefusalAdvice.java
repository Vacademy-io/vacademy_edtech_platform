package vacademy.io.admin_core_service.features.fee_control.controller;

import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import vacademy.io.admin_core_service.features.fee_control.service.FeeControlRefusal;

import java.util.Date;

/**
 * Answers a {@link FeeControlRefusal} with the platform's usual error body and one more field,
 * {@code code}. Handles that one exception type only: every other error, on every route, is
 * still answered by the shared handler exactly as before. Not tied to the fee control
 * controllers, because the date rules refuse on the payment routes too.
 */
@Slf4j
@Order(Ordered.HIGHEST_PRECEDENCE)
@RestControllerAdvice
public class FeeControlRefusalAdvice {

    /** The shared error body ({@code url, ex, responseCode, date}) with {@code code} added. */
    public record RefusalInfo(String url, String ex, String responseCode, Date date, String code) {
    }

    @ExceptionHandler(FeeControlRefusal.class)
    public ResponseEntity<RefusalInfo> refused(HttpServletRequest request, FeeControlRefusal refusal) {
        log.info("Request refused ({} {}): {}", refusal.getStatus().value(), refusal.getCode(), refusal.getMessage());
        return ResponseEntity.status(refusal.getStatus()).body(new RefusalInfo(request.getRequestURL().toString(),
                refusal.getLocalizedMessage(), String.valueOf(refusal.getStatus()), new Date(), refusal.getCode()));
    }
}
