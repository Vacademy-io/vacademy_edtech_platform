package vacademy.io.admin_core_service.features.ai_plans_billing.webhook;

import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.platform_billing.entity.PlatformPaymentItem;
import vacademy.io.admin_core_service.features.platform_billing.enums.PlatformPaymentItemKind;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The plans service is told only the plan's share of a first payment that also carries the setup charge. */
class ChargeShareTest {

    private static PlatformPaymentItem item(PlatformPaymentItemKind kind, long total) {
        PlatformPaymentItem i = new PlatformPaymentItem();
        i.setItemKind(kind);
        i.setTotalAmountMinor(total);
        return i;
    }

    @Test
    void theSetupLineIsNotPartOfTheCharge() {
        // Starter Rs 25,000 + 18% = 29,500; setup Rs 5,000 + 18% = 5,900
        List<PlatformPaymentItem> items = List.of(item(PlatformPaymentItemKind.AI_SUBSCRIPTION, 2_950_000),
                item(PlatformPaymentItemKind.SETUP_FEE, 590_000));
        assertEquals(2_950_000, AiSubscriptionPaymentHandler.chargeShare(3_540_000, items));
    }

    @Test
    void aRenewalWithoutSetupIsUnchanged() {
        assertEquals(2_950_000, AiSubscriptionPaymentHandler.chargeShare(2_950_000,
                List.of(item(PlatformPaymentItemKind.AI_SUBSCRIPTION, 2_950_000))));
        assertEquals(100, AiSubscriptionPaymentHandler.chargeShare(100, null));
    }
}
