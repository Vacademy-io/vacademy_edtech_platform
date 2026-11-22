package vacademy.io.admin_core_service.features.commerce.order.payment;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import vacademy.io.admin_core_service.features.capabilities.service.CapabilityResolver;
import vacademy.io.admin_core_service.features.commerce.order.cod.CommerceCodAvailability;
import vacademy.io.admin_core_service.features.commerce.order.enums.TenderMode;
import vacademy.io.admin_core_service.features.commerce.pos.service.PosSettingsService;
import vacademy.io.admin_core_service.features.commerce.security.CommerceAccessDeniedException;
import vacademy.io.admin_core_service.features.commerce.security.CommerceAccessGuard;
import vacademy.io.admin_core_service.features.commerce.security.repository.CommerceStaffLocationRepository;
import vacademy.io.admin_core_service.features.institute.repository.InstitutePaymentGatewayMappingRepository;
import vacademy.io.admin_core_service.features.institute.service.InstitutePaymentGatewayMappingService;
import vacademy.io.admin_core_service.features.institute.service.setting.InstituteSettingService;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

/**
 * Who may read {@code GET /payment-setup}, through the real guard: store manager or accountant
 * with the orders module, store manager with the counter module; a cashier, warehouse staff,
 * another institute's staff and a learner never; the modules off = FEATURE_DISABLED.
 */
class CommercePaymentSetupControllerTest {

    private static final String INST = "inst-1";

    private final CapabilityResolver capabilities = mock(CapabilityResolver.class);
    private final InstitutePaymentGatewayMappingRepository mappings =
            mock(InstitutePaymentGatewayMappingRepository.class);
    private final PosSettingsService posSettings = mock(PosSettingsService.class);
    private CommercePaymentSetupController controller;

    @BeforeEach
    void setUp() {
        CommercePaymentSetupService service = new CommercePaymentSetupService(
                new CommerceAccessGuard(capabilities, mock(CommerceStaffLocationRepository.class)), mappings,
                mock(InstitutePaymentGatewayMappingService.class), mock(InstituteSettingService.class),
                CommerceCodAvailability.off(), posSettings);
        controller = new CommercePaymentSetupController(service);
        lenient().when(mappings.findAllByInstituteIdAndStatusIn(eq(INST), anyList())).thenReturn(List.of());
        lenient().when(posSettings.tenders(INST)).thenReturn(new PosSettingsService.Tenders(
                Set.copyOf(TenderMode.STAFF_RECEIVED), false));
        clientId(INST);
    }

    @AfterEach
    void clear() {
        RequestContextHolder.resetRequestAttributes();
    }

    private static void clientId(String institute) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("clientId", institute);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    private void modules(boolean orders, boolean pos) {
        lenient().when(capabilities.isFeatureGranted(INST, "commerce.orders")).thenReturn(orders);
        lenient().when(capabilities.isFeatureGranted(INST, "commerce.pos")).thenReturn(pos);
    }

    private static CustomUserDetails user(String id, String... authorities) {
        UserServiceDTO dto = new UserServiceDTO();
        dto.setUserId(id);
        dto.setUsername(id);
        dto.setAuthorities(List.of(authorities));
        return new CustomUserDetails(dto);
    }

    private static String code(Executable call) {
        return assertThrows(CommerceAccessDeniedException.class, call).getCode();
    }

    private final CustomUserDetails manager = user("m-1", "COMMERCE_STORE_MANAGER");
    private final CustomUserDetails accountant = user("ac-1", "COMMERCE_ACCOUNTANT");
    private final CustomUserDetails cashier = user("c-1", "COMMERCE_POS_CASHIER");
    private final CustomUserDetails warehouse = user("w-1", "COMMERCE_WAREHOUSE_STAFF");
    private final CustomUserDetails admin = user("a-1", "ADMIN");

    @Test
    void bothModulesOnManagerAccountantAndAdminRead() {
        modules(true, true);
        for (CustomUserDetails reader : List.of(manager, accountant, admin)) {
            assertEquals(200, controller.get(INST, reader).getStatusCode().value());
        }
    }

    @Test
    void aCashierAndWarehouseStaffAreRefused() {
        modules(true, true);
        assertEquals("ROLE_NOT_ALLOWED", code(() -> controller.get(INST, cashier)));
        assertEquals("ROLE_NOT_ALLOWED", code(() -> controller.get(INST, warehouse)));
    }

    @Test
    void aCounterOnlyShopsManagerReadsButItsAccountantDoesNot() {
        modules(false, true);
        assertEquals(200, controller.get(INST, manager).getStatusCode().value());
        // The orders refusal is the one thrown when neither passes.
        assertEquals("FEATURE_DISABLED", code(() -> controller.get(INST, accountant)));
    }

    @Test
    void bothModulesOffIsFeatureDisabled() {
        modules(false, false);
        assertEquals("FEATURE_DISABLED", code(() -> controller.get(INST, admin)));
    }

    @Test
    void anotherInstitutesStaffAndALearnerAreRefused() {
        modules(true, true);
        clientId("inst-other");
        assertEquals("ACCESS_DENIED", code(() -> controller.get(INST, admin)));
        clientId(INST);
        assertEquals("ROLE_NOT_ALLOWED", code(() -> controller.get(INST, user("l-1", "STUDENT"))));
    }
}
