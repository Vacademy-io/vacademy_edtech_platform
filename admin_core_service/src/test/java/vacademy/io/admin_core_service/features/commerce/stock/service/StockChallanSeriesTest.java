package vacademy.io.admin_core_service.features.commerce.stock.service;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.PlatformTransactionManager;
import vacademy.io.admin_core_service.features.commerce.document.dto.DocumentSeriesDTO;
import vacademy.io.admin_core_service.features.commerce.document.repository.CommerceDocumentSeriesRepository;
import vacademy.io.admin_core_service.features.commerce.document.service.CommerceDocumentSeriesService;
import vacademy.io.admin_core_service.features.commerce.security.CommerceApproverDirectory;
import vacademy.io.admin_core_service.features.commerce.stock.dto.StockOpsDtos;
import vacademy.io.admin_core_service.features.commerce.stock.repository.StockLocationRepository;
import vacademy.io.admin_core_service.features.commerce.stock.repository.StockOpsReadRepository;
import vacademy.io.common.exceptions.ResourceNotFoundException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Challan series: the create goes through the series setup rules (a start above 1 needs a reason, current year
 * only) and its reason reaches the series; close and reopen act on delivery-challan series only.
 */
class StockChallanSeriesTest {

    private static final String INST = "inst-1";

    private final CommerceDocumentSeriesService seriesService = mock(CommerceDocumentSeriesService.class);
    private final StockOverviewService service = new StockOverviewService(mock(StockOpsReadRepository.class),
            mock(StockLocationRepository.class), mock(CommerceApproverDirectory.class),
            mock(CommerceDocumentSeriesRepository.class), seriesService, mock(PlatformTransactionManager.class));

    @Test
    void theCreateUsesTheSetupRulesAndPassesTheReason() {
        service.createChallanSeries(INST, "manager-1", new StockOpsDtos.ChallanSeriesRequest("DC/", "loc-1", 40L,
                null, "Continuing the paper challan book"));
        ArgumentCaptor<DocumentSeriesDTO> asked = ArgumentCaptor.forClass(DocumentSeriesDTO.class);
        verify(seriesService).createFromSetup(eq(INST), eq("manager-1"), asked.capture());
        verify(seriesService, never()).create(anyString(), anyString(), any());
        assertEquals("DELIVERY_CHALLAN", asked.getValue().getDocumentType());
        assertEquals(40L, asked.getValue().getNextValue());
        assertEquals("Continuing the paper challan book", asked.getValue().getReason());
    }

    @Test
    void onlyADeliveryChallanSeriesIsClosedOrReopenedHere() {
        when(seriesService.get(INST, "dc-1")).thenReturn(DocumentSeriesDTO.builder().id("dc-1")
                .documentType("DELIVERY_CHALLAN").locationId("loc-1").build());
        when(seriesService.get(INST, "inv-1")).thenReturn(DocumentSeriesDTO.builder().id("inv-1")
                .documentType("TAX_INVOICE").locationId("loc-1").build());
        assertEquals("loc-1", service.challanSeriesLocation(INST, "dc-1"));
        service.setChallanSeriesStatus(INST, "manager-1", "dc-1", "CLOSED");
        verify(seriesService).setStatus(INST, "manager-1", "dc-1", "CLOSED");
        assertThrows(ResourceNotFoundException.class,
                () -> service.setChallanSeriesStatus(INST, "manager-1", "inv-1", "CLOSED"));
        verify(seriesService, never()).setStatus(INST, "manager-1", "inv-1", "CLOSED");
    }
}
