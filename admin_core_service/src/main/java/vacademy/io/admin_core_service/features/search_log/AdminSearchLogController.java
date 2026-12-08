package vacademy.io.admin_core_service.features.search_log;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.web.bind.annotation.*;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.Set;
import java.util.UUID;

/**
 * What staff type into the admin global search (top bar / ⌘K), one row per search,
 * so the team can see what people look for and what search fails to find.
 * Write-only from the app; read with SQL on admin_search_log.
 */
@RestController
@RequestMapping("/admin-core-service/search-log/v1")
@RequiredArgsConstructor
@Slf4j
public class AdminSearchLogController {

    private static final Set<String> PICKED_TYPES = Set.of(
            "page", "setting", "recent", "learner", "lead", "course", "staff", "assistant", "none");

    private final JdbcTemplate jdbcTemplate;
    private final InstituteAccessValidator instituteAccessValidator;

    /** Snake case on the wire, like the rest of the API. */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record SearchLogRequest(
            String query,
            String pickedType,
            String pickedLabel,
            Integer pageHits,
            Integer recordHits,
            String pagePath) {
    }

    @PostMapping("/institutes/{instituteId}")
    public ResponseEntity<Void> log(
            @PathVariable String instituteId,
            @RequestBody SearchLogRequest request,
            @RequestAttribute("user") CustomUserDetails user) {
        instituteAccessValidator.guardStaff("searchLog.write", user, instituteId);
        String query = clip(request.query(), 200);
        if (query == null || query.isBlank()) return ResponseEntity.noContent().build();
        String type = request.pickedType() != null && PICKED_TYPES.contains(request.pickedType())
                ? request.pickedType()
                : "none";
        try {
            jdbcTemplate.update(
                    "INSERT INTO admin_search_log (id, institute_id, user_id, query, picked_type, picked_label, "
                            + "page_hits, record_hits, page_path) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                    UUID.randomUUID().toString(), instituteId, user.getUserId(), query, type,
                    clip(request.pickedLabel(), 200), request.pageHits(), request.recordHits(),
                    clip(request.pagePath(), 300));
        } catch (Exception e) {
            // A lost log row must never break search.
            log.warn("search log insert failed: {}", e.getMessage());
        }
        return ResponseEntity.noContent().build();
    }

    /** Queries can hold names or phone numbers: keep 180 days. */
    @Scheduled(cron = "0 30 3 * * *", zone = "UTC")
    @SchedulerLock(name = "adminSearchLogCleanup", lockAtMostFor = "PT10M")
    public void cleanup() {
        try {
            int n = jdbcTemplate.update(
                    "DELETE FROM admin_search_log WHERE created_at < now() - INTERVAL '180 days'");
            if (n > 0) log.info("admin_search_log cleanup removed {} rows", n);
        } catch (Exception e) {
            log.warn("admin_search_log cleanup failed: {}", e.getMessage());
        }
    }

    private static String clip(String s, int max) {
        if (s == null) return null;
        String t = s.trim();
        return t.length() > max ? t.substring(0, max) : t;
    }
}
