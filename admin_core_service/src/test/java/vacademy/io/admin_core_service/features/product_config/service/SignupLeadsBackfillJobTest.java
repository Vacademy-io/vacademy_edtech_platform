package vacademy.io.admin_core_service.features.product_config.service;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class SignupLeadsBackfillJobTest {

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final ProductDemoLeadService demoLeads = mock(ProductDemoLeadService.class);
    private final SignupLeadsBackfillJob job = new SignupLeadsBackfillJob(jdbc, demoLeads);

    private void marker(String key) {
        when(jdbc.queryForList(startsWith("SELECT setting_key"), eq(String.class))).thenReturn(List.of(key));
    }

    @Test
    void theClaimingPodAddsEveryInstituteOfTheProductInBatches() {
        marker("signup_leads_backfill.telleo");
        when(jdbc.update(anyString(), eq("signup_leads_backfill.telleo"))).thenReturn(1);
        List<String> ids = IntStream.range(0, 120).mapToObj(i -> "inst-" + i).toList();
        when(jdbc.queryForList(startsWith("SELECT id FROM institutes"), eq(String.class), eq("telleo"))).thenReturn(ids);
        when(demoLeads.backfill(eq("telleo"), anyList())).thenReturn(List.of(Map.of("result", "already captured")));

        job.runPending();

        verify(demoLeads).backfill("telleo", ids.subList(0, 50));
        verify(demoLeads).backfill("telleo", ids.subList(50, 100));
        verify(demoLeads).backfill("telleo", ids.subList(100, 120));
    }

    @Test
    void aPodThatLosesTheClaimDoesNothing() {
        marker("signup_leads_backfill.telleo");
        when(jdbc.update(anyString(), eq("signup_leads_backfill.telleo"))).thenReturn(0);
        job.runPending();
        verifyNoInteractions(demoLeads);
    }

    @Test
    void aFailingBatchDoesNotStopTheRest() {
        marker("signup_leads_backfill.telleo");
        when(jdbc.update(anyString(), anyString())).thenReturn(1);
        List<String> ids = IntStream.range(0, 60).mapToObj(i -> "inst-" + i).toList();
        when(jdbc.queryForList(startsWith("SELECT id FROM institutes"), eq(String.class), eq("telleo"))).thenReturn(ids);
        when(demoLeads.backfill("telleo", ids.subList(0, 50))).thenThrow(new RuntimeException("auth down"));
        job.runPending();
        verify(demoLeads).backfill("telleo", ids.subList(50, 60));
    }
}
