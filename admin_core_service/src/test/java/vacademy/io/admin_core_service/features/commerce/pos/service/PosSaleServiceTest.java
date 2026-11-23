package vacademy.io.admin_core_service.features.commerce.pos.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.PlatformTransactionManager;
import vacademy.io.admin_core_service.features.commerce.audit.CommerceAuditService;
import vacademy.io.admin_core_service.features.commerce.customer.service.CommerceCustomerService;
import vacademy.io.admin_core_service.features.commerce.document.service.CommerceInvoiceService;
import vacademy.io.admin_core_service.features.commerce.document.service.DocumentClock;
import vacademy.io.admin_core_service.features.commerce.order.checkout.CommerceBuyerResolver;
import vacademy.io.admin_core_service.features.commerce.order.checkout.CommerceOrderWriter;
import vacademy.io.admin_core_service.features.commerce.order.desk.CommerceOrderDeskService;
import vacademy.io.admin_core_service.features.commerce.order.desk.CommerceOrderEvents;
import vacademy.io.admin_core_service.features.commerce.order.desk.CommerceStaffOrderService;
import vacademy.io.admin_core_service.features.commerce.order.desk.CommerceStockShortFlagger;
import vacademy.io.admin_core_service.features.commerce.order.repository.CommerceOrderLineRepository;
import vacademy.io.admin_core_service.features.commerce.order.repository.CommerceOrderRepository;
import vacademy.io.admin_core_service.features.commerce.order.repository.CommerceOrderTenderRepository;
import vacademy.io.admin_core_service.features.commerce.order.service.CommerceOrderService;
import vacademy.io.admin_core_service.features.commerce.pos.dto.PosDtos;
import vacademy.io.admin_core_service.features.commerce.pos.entity.PosRegister;
import vacademy.io.admin_core_service.features.commerce.pos.entity.PosSession;
import vacademy.io.admin_core_service.features.commerce.pos.repository.PosReadRepository;
import vacademy.io.admin_core_service.features.commerce.pos.repository.PosSessionRepository;
import vacademy.io.admin_core_service.features.commerce.returns.service.CommerceExchangeService;
import vacademy.io.admin_core_service.features.commerce.security.CommerceApprovalService;
import vacademy.io.admin_core_service.features.commerce.stock.repository.CommercePieceRepository;
import vacademy.io.admin_core_service.features.commerce.stock.service.CommerceCounterService;
import vacademy.io.admin_core_service.features.commerce.stock.service.StockLedgerService;
import vacademy.io.admin_core_service.features.commerce.stock.service.StockPeriodGuard;
import vacademy.io.admin_core_service.features.commerce.storefront.service.StorefrontSnapshotLoader;
import vacademy.io.admin_core_service.features.commerce.storefront.service.StorefrontSnapshotLoader.CartVariant;
import vacademy.io.admin_core_service.features.stock_hold.service.StockHoldService;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.admin_core_service.features.institute.service.setting.InstituteSettingService;
import vacademy.io.admin_core_service.features.institute.setting_history.InstituteSettingWriter;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * The counter's payment modes: at a live sale a mode the shop switched off is refused with 422
 * {@code TENDER_NOT_ENABLED} before anything is priced or written; a mode that is on goes on to
 * pricing; a paper-bill entry records a payment that already happened and takes any valid mode;
 * with no setting stored every mode is on (today's behaviour).
 */
@SuppressWarnings("unchecked")
class PosSaleServiceTest {

    private static final String INST = "inst-1";

    private final PosAccess access = mock(PosAccess.class);
    private final CommerceOrderService orderService = mock(CommerceOrderService.class);
    private final CommerceOrderWriter writer = mock(CommerceOrderWriter.class);
    private final CommerceOrderRepository orderRepository = mock(CommerceOrderRepository.class);
    private final StorefrontSnapshotLoader variantLoader = mock(StorefrontSnapshotLoader.class);
    private final StockLedgerService ledger = mock(StockLedgerService.class);
    private final StockHoldService holds = mock(StockHoldService.class);
    private final CommerceInvoiceService invoices = mock(CommerceInvoiceService.class);
    private final CommerceCounterService counters = mock(CommerceCounterService.class);
    private final InstituteSettingService instituteSettings = mock(InstituteSettingService.class);
    private PosSaleService service;

    @BeforeEach
    void setUp() {
        PosSettingsService settings = new PosSettingsService(instituteSettings, mock(InstituteRepository.class),
                mock(InstituteSettingWriter.class), mock(CommerceAuditService.class), access);
        service = new PosSaleService(access, mock(PosSessionRepository.class), mock(PosReadRepository.class),
                settings, mock(PosWalkInUsers.class), mock(PosReceiptService.class),
                orderService, writer, orderRepository, mock(CommerceOrderLineRepository.class),
                mock(CommerceOrderTenderRepository.class), mock(CommerceOrderDeskService.class),
                mock(CommerceStaffOrderService.class), mock(CommerceOrderEvents.class),
                mock(CommerceBuyerResolver.class), mock(CommerceCustomerService.class), counters, variantLoader,
                ledger, holds, mock(CommercePieceRepository.class), mock(CommerceStockShortFlagger.class), invoices,
                mock(CommerceApprovalService.class), mock(CommerceAuditService.class), new DocumentClock(),
                mock(ObjectProvider.class), mock(ObjectProvider.class), mock(PlatformTransactionManager.class));

        PosSession session = new PosSession();
        session.setId("s-1");
        session.setStatus("OPEN");
        session.setLocationId("loc-1");
        session.setRegisterId("reg-1");
        when(access.session(any(), eq(INST), eq("s-1"))).thenReturn(session);
        PosRegister register = new PosRegister();
        register.setStatus("ACTIVE");
        when(access.readRegister(INST, "reg-1")).thenReturn(register);
        when(orderRepository.findByInstituteIdAndClientRequestId(eq(INST), anyString())).thenReturn(Optional.empty());
        when(variantLoader.cartVariants(eq(INST), any(), any())).thenReturn(Map.of("ps-linen",
                PosSaleStepTest.linen()));
        when(orderService.priceCart(eq(INST), any(), isNull(), any())).thenThrow(new IllegalStateException("priced"));
    }

    private void tendersOn(String... modes) {
        when(instituteSettings.getSettingByInstituteIdAndKey(INST, "COMMERCE_SETTING"))
                .thenReturn(Map.of("pos", Map.of("tenders", List.of(modes))));
    }

    private static CustomUserDetails manager() {
        UserServiceDTO dto = new UserServiceDTO();
        dto.setUserId("manager-1");
        dto.setUsername("manager-1");
        dto.setAuthorities(List.of("COMMERCE_STORE_MANAGER"));
        return new CustomUserDetails(dto);
    }

    private static PosDtos.Tender tender(String mode) {
        return new PosDtos.Tender(mode, new BigDecimal("50.00"), null, "CASH".equals(mode) ? null : "REF 0001");
    }

    private static PosDtos.SaleRequest sale(String mode) {
        return new PosDtos.SaleRequest("pos-tender-1", "s-1",
                List.of(new PosDtos.SaleLine("L1", "ps-linen", 25, null, null, new BigDecimal("20.00"))),
                null, null, List.of(tender(mode)), null, null, null, null, null);
    }

    private static PosDtos.SaleRequest paperBill(String mode) {
        return new PosDtos.SaleRequest("pos-tender-2", "s-1",
                List.of(new PosDtos.SaleLine("L1", "ps-linen", 25, null, null, new BigDecimal("20.00"))),
                null, null, List.of(tender(mode)), null, null, null, "123", new DocumentClock().today(INST).toString());
    }

    private static void refused(String mode, org.junit.jupiter.api.function.Executable call) {
        VacademyException e = assertThrows(VacademyException.class, call);
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, e.getStatus());
        assertTrue(e.getMessage().startsWith("TENDER_NOT_ENABLED: " + mode), e.getMessage());
    }

    @Test
    void anOffModeIsRefusedOnASaleBeforeAnythingIsPricedOrWritten() {
        tendersOn("CASH", "UPI");
        refused("CARD", () -> service.sale(manager(), INST, sale("CARD")));
        refused("CHEQUE", () -> service.sale(manager(), INST, sale("CHEQUE")));
        verifyNoInteractions(orderService, writer, ledger, holds, invoices, counters);
    }

    @Test
    void aPaperBillEntryTakesAModeSwitchedOffAfterThePaperBillWasWritten() {
        // A cheque paper bill written before CHEQUE was switched off is still keyed in as a cheque.
        tendersOn("CASH", "UPI");
        assertEquals("priced", assertThrows(IllegalStateException.class,
                () -> service.billBook(manager(), INST, paperBill("CHEQUE"))).getMessage());
        assertEquals("priced", assertThrows(IllegalStateException.class,
                () -> service.billBook(manager(), INST, paperBill("CARD"))).getMessage());
    }

    @Test
    void anOnModeGoesOnToPricing() {
        tendersOn("CASH", "UPI");
        assertEquals("priced", assertThrows(IllegalStateException.class,
                () -> service.sale(manager(), INST, sale("UPI"))).getMessage());
        assertEquals("priced", assertThrows(IllegalStateException.class,
                () -> service.billBook(manager(), INST, paperBill("CASH"))).getMessage());
    }

    @Test
    void withNoSettingEveryCounterModeIsOn() {
        for (String mode : List.of("CASH", "UPI", "CARD", "BANK_TRANSFER", "CHEQUE")) {
            assertEquals("priced", assertThrows(IllegalStateException.class,
                    () -> service.sale(manager(), INST, sale(mode))).getMessage(), mode);
        }
    }
}
