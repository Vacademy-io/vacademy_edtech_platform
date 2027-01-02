package vacademy.io.admin_core_service.features.search_log;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.nav_preference.UserNavPreferenceController;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The admin app sends snake_case; these records must read and write it. */
class SearchAndNavPreferenceJsonTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void searchLogReadsSnakeCase() throws Exception {
        var req = mapper.readValue(
                "{\"query\":\"fees\",\"picked_type\":\"page\",\"picked_label\":\"Fee Management\","
                        + "\"page_hits\":3,\"record_hits\":1,\"page_path\":\"/dashboard\"}",
                AdminSearchLogController.SearchLogRequest.class);
        assertEquals("page", req.pickedType());
        assertEquals("Fee Management", req.pickedLabel());
        assertEquals(3, req.pageHits());
        assertEquals(1, req.recordHits());
        assertEquals("/dashboard", req.pagePath());
    }

    @Test
    void navPreferenceReadsAndWritesSnakeCase() throws Exception {
        var pref = mapper.readValue(
                "{\"hidden_group_ids\":[\"ERP\"],\"hidden_tab_ids\":[\"erp-payroll\"]}",
                UserNavPreferenceController.NavPreference.class);
        assertEquals(List.of("ERP"), pref.hiddenGroupIds());
        assertEquals(List.of("erp-payroll"), pref.hiddenTabIds());
        String json = mapper.writeValueAsString(pref);
        assertEquals("{\"hidden_group_ids\":[\"ERP\"],\"hidden_tab_ids\":[\"erp-payroll\"]}", json);
    }
}
