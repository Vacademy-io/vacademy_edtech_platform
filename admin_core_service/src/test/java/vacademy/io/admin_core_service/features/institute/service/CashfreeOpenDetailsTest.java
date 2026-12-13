package vacademy.io.admin_core_service.features.institute.service;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The public gateway details for Cashfree: the environment only, never a credential. */
class CashfreeOpenDetailsTest {

    @Test
    void productionWhenBaseUrlIsProductionOrUnset() {
        assertEquals(Map.of("environment", "production"),
                InstitutePaymentGatewayMappingService.cashfreePaymentGatewayOpenDetails(Map.of(
                        "baseUrl", "https://api.cashfree.com/pg", "clientId", "id", "clientSecret", "secret")));
        assertEquals(Map.of("environment", "production"),
                InstitutePaymentGatewayMappingService.cashfreePaymentGatewayOpenDetails(Map.of()));
        assertEquals(Map.of("environment", "production"),
                InstitutePaymentGatewayMappingService.cashfreePaymentGatewayOpenDetails(null));
    }

    @Test
    void sandboxWhenBaseUrlIsSandbox() {
        assertEquals(Map.of("environment", "sandbox"),
                InstitutePaymentGatewayMappingService.cashfreePaymentGatewayOpenDetails(Map.of(
                        "baseUrl", "https://sandbox.cashfree.com/pg", "clientSecret", "secret")));
    }
}
