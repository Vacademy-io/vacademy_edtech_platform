package vacademy.io.admin_core_service.features.nav_preference;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * The signed-in staff member's own left-menu choices ("Hide for me"), per institute.
 * Always the caller's own row (user id from the token): nobody reads or writes
 * another person's preferences. Hiding only ever narrows what the role shows.
 */
@RestController
@RequestMapping("/admin-core-service/nav-preference/v1")
@RequiredArgsConstructor
public class UserNavPreferenceController {

    /** Menu ids are short slugs (CRM, erp-people, …); anything else is dropped. */
    private static final Pattern ID = Pattern.compile("^[A-Za-z0-9_-]{1,80}$");
    private static final int MAX_IDS = 200;

    private final JdbcTemplate jdbcTemplate;
    private final InstituteAccessValidator instituteAccessValidator;

    /** Snake case on the wire, like the rest of the API. */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record NavPreference(List<String> hiddenGroupIds, List<String> hiddenTabIds) {
    }

    @GetMapping("/institutes/{instituteId}")
    public ResponseEntity<NavPreference> get(
            @PathVariable String instituteId,
            @RequestAttribute("user") CustomUserDetails user) {
        instituteAccessValidator.guardStaff("navPreference.get", user, instituteId);
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT hidden_group_ids, hidden_tab_ids FROM user_nav_preference "
                        + "WHERE user_id = ? AND institute_id = ?",
                user.getUserId(), instituteId);
        if (rows.isEmpty()) return ResponseEntity.ok(new NavPreference(List.of(), List.of()));
        Map<String, Object> row = rows.get(0);
        return ResponseEntity.ok(new NavPreference(
                split((String) row.get("hidden_group_ids")),
                split((String) row.get("hidden_tab_ids"))));
    }

    @PutMapping("/institutes/{instituteId}")
    public ResponseEntity<NavPreference> save(
            @PathVariable String instituteId,
            @RequestBody NavPreference request,
            @RequestAttribute("user") CustomUserDetails user) {
        instituteAccessValidator.guardStaff("navPreference.save", user, instituteId);
        List<String> groups = clean(request.hiddenGroupIds());
        List<String> tabs = clean(request.hiddenTabIds());
        jdbcTemplate.update(
                "INSERT INTO user_nav_preference (user_id, institute_id, hidden_group_ids, hidden_tab_ids, updated_at) "
                        + "VALUES (?, ?, ?, ?, now()) "
                        + "ON CONFLICT (user_id, institute_id) DO UPDATE SET "
                        + "hidden_group_ids = EXCLUDED.hidden_group_ids, "
                        + "hidden_tab_ids = EXCLUDED.hidden_tab_ids, updated_at = now()",
                user.getUserId(), instituteId, String.join(",", groups), String.join(",", tabs));
        return ResponseEntity.ok(new NavPreference(groups, tabs));
    }

    /** Reset: back to the role's institute default. */
    @DeleteMapping("/institutes/{instituteId}")
    public ResponseEntity<Void> reset(
            @PathVariable String instituteId,
            @RequestAttribute("user") CustomUserDetails user) {
        instituteAccessValidator.guardStaff("navPreference.reset", user, instituteId);
        jdbcTemplate.update(
                "DELETE FROM user_nav_preference WHERE user_id = ? AND institute_id = ?",
                user.getUserId(), instituteId);
        return ResponseEntity.noContent().build();
    }

    private static List<String> split(String csv) {
        if (csv == null || csv.isBlank()) return List.of();
        return Arrays.stream(csv.split(",")).filter(s -> !s.isBlank()).toList();
    }

    private static List<String> clean(List<String> ids) {
        if (ids == null) return List.of();
        return ids.stream()
                .filter(s -> s != null && ID.matcher(s).matches())
                .distinct()
                .limit(MAX_IDS)
                .toList();
    }
}
