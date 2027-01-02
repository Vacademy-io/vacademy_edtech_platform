package vacademy.io.admin_core_service.features.platform_billing.coupon;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import vacademy.io.admin_core_service.features.product_config.dto.ProductSettingsDTO;
import vacademy.io.admin_core_service.features.product_config.service.PlatformProductService;

import java.util.Collections;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ProductSetupFeeServiceTest {

    private static long due(String leadTag, boolean paidInApp) {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        PlatformProductService products = mock(PlatformProductService.class);
        ProductSettingsDTO settings = new ProductSettingsDTO();
        settings.setSetupFeeInr(5000);
        when(products.find("evalezy")).thenReturn(Optional.of(settings));
        when(jdbc.query(contains("SELECT product"), any(RowMapper.class), eq("inst")))
                .thenReturn(Collections.singletonList("evalezy"));
        when(jdbc.query(contains("SELECT lead_tag"), any(RowMapper.class), eq("inst")))
                .thenReturn(Collections.singletonList(leadTag));
        when(jdbc.queryForObject(contains("platform_payment"), eq(Boolean.class), eq("inst"))).thenReturn(paidInApp);
        return new ProductSetupFeeService(jdbc, products).dueMinor("inst");
    }

    @Test
    void aWorkspaceThatNeverPaidOwesTheSetupCharge() {
        assertEquals(500_000L, due("FREE_TRIAL", false));
        assertEquals(500_000L, due("LEAD", false));
        assertEquals(500_000L, due(null, false));
    }

    @Test
    void aWorkspaceThatPaidInTheAppDoesNotOweItAgain() {
        assertEquals(0L, due("FREE_TRIAL", true));
    }

    @Test
    void aWorkspaceWeMarkedPaidByHandDoesNotOweIt() {
        // Paid outside the app: there is no platform payment, only the tag.
        assertEquals(0L, due("PROD", false));
    }
}
