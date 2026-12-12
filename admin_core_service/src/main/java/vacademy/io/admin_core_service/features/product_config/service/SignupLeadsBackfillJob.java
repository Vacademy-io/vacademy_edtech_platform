package vacademy.io.admin_core_service.features.product_config.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * Adds a product's earlier sign-ups to its sign-up lead list ({@link ProductDemoLeadService#backfill}) once,
 * when a migration asks for it with a marker row {@code signup_leads_backfill.<product_key>} in
 * ai_platform_settings (V834 for Telleo). The marker is deleted first, so of several pods starting
 * together exactly one does the work, and it never runs twice. Runs off the startup thread and never
 * throws: a failure is logged, and the super-admin backfill endpoint can redo it (people already in
 * the list are skipped).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SignupLeadsBackfillJob {

    static final String MARKER_PREFIX = "signup_leads_backfill.";

    private final JdbcTemplate jdbcTemplate;
    private final ProductDemoLeadService demoLeads;

    @EventListener(ApplicationReadyEvent.class)
    public void onReady() {
        Thread t = new Thread(this::runPending, "signup-leads-backfill");
        t.setDaemon(true);
        t.start();
    }

    void runPending() {
        try {
            List<String> markers = jdbcTemplate.queryForList(
                    "SELECT setting_key FROM ai_platform_settings WHERE setting_key LIKE 'signup\\_leads\\_backfill.%'",
                    String.class);
            for (String marker : markers) {
                String productKey = marker.substring(MARKER_PREFIX.length());
                // Claim: only the pod whose delete removes the row goes on.
                if (jdbcTemplate.update("DELETE FROM ai_platform_settings WHERE setting_key = ?", marker) != 1) continue;
                backfillAll(productKey);
            }
        } catch (Exception e) {
            log.warn("[demo-leads] sign-up backfill not run: {}", e.getMessage(), e);
        }
    }

    void backfillAll(String productKey) {
        List<String> ids = jdbcTemplate.queryForList("SELECT id FROM institutes WHERE product = ? ORDER BY id",
                String.class, productKey);
        int added = 0;
        for (int from = 0; from < ids.size(); from += ProductDemoLeadService.MAX_BACKFILL) {
            List<String> batch = ids.subList(from, Math.min(ids.size(), from + ProductDemoLeadService.MAX_BACKFILL));
            try {
                for (Map<String, String> row : demoLeads.backfill(productKey, batch)) {
                    String result = row.get("result");
                    if (result != null && result.matches("^[A-Za-z0-9-]{32,36}$")) added++;
                }
            } catch (Exception e) {
                log.warn("[demo-leads] {}: backfill batch from {} failed: {}", productKey, from, e.getMessage());
            }
        }
        log.info("[demo-leads] {}: sign-up backfill done, {} institutes, {} new leads", productKey, ids.size(), added);
    }
}
