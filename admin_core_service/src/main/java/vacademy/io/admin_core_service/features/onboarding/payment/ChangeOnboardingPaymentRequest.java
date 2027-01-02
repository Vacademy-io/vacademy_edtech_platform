package vacademy.io.admin_core_service.features.onboarding.payment;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;

@Data
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class ChangeOnboardingPaymentRequest {
    private BigDecimal amount;
    private LocalDate dueDate;
}
