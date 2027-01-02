package vacademy.io.admin_core_service.features.absence_followup.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.notification_service.service.NotificationService;
import vacademy.io.common.auth.dto.UserDTO;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Who gets an absence alert, and the alerts that need no template: the in-app bell, push and email.
 * Recipients come from the settings: the teachers of the learner's batch (the class's instructors and
 * the batch's assigned faculty), named users, and every user with one of the named roles.
 */
@Slf4j
@Component
public class AbsenceStaffNotifier {

    @Autowired private JdbcTemplate jdbc;
    @Autowired private AuthService authService;
    @Autowired private NotificationService notificationService;

    /** Instructors of each class (live session). */
    public Map<String, List<String>> teachersBySession(Collection<String> sessionIds) {
        Map<String, List<String>> out = new HashMap<>();
        if (sessionIds == null || sessionIds.isEmpty()) return out;
        String in = String.join(",", sessionIds.stream().map(x -> "?").toList());
        jdbc.query("SELECT session_id, user_id FROM live_session_instructors WHERE session_id IN (" + in + ") "
                        + "AND COALESCE(status, 'ACTIVE') <> 'DELETED'",
                rs -> {
                    List<String> l = out.computeIfAbsent(rs.getString("session_id"), k -> new ArrayList<>());
                    if (!l.contains(rs.getString("user_id"))) l.add(rs.getString("user_id"));
                }, sessionIds.toArray());
        return out;
    }

    /** Faculty assigned to the batch. */
    List<String> batchFaculty(String packageSessionId) {
        return jdbc.queryForList("SELECT DISTINCT user_id FROM faculty_subject_package_session_mapping "
                + "WHERE package_session_id = ? AND COALESCE(status, 'ACTIVE') = 'ACTIVE' AND user_id IS NOT NULL",
                String.class, packageSessionId);
    }

    /** Everyone the settings name for this learner's batch, with contact details. */
    public List<UserDTO> recipients(String instituteId, AbsenceFollowupSettings s, String packageSessionId, String sessionId) {
        Set<String> ids = new LinkedHashSet<>();
        if (s.batchTeachers()) {
            if (sessionId != null) ids.addAll(teachersBySession(List.of(sessionId)).getOrDefault(sessionId, List.of()));
            try {
                ids.addAll(batchFaculty(packageSessionId));
            } catch (Exception e) {
                log.debug("[absence] batch faculty lookup failed: {}", e.getMessage());
            }
        }
        ids.addAll(s.staffUserIds());
        Map<String, UserDTO> byId = new LinkedHashMap<>();
        if (!s.staffRoles().isEmpty()) {
            try {
                for (UserDTO u : authService.requireUsersByInstituteAndRoles(instituteId, s.staffRoles())) {
                    if (u != null && u.getId() != null) byId.put(u.getId(), u);
                }
            } catch (Exception e) {
                log.warn("[absence] role lookup failed for institute {}: {}", instituteId, e.getMessage());
            }
        }
        ids.removeAll(byId.keySet());
        List<String> rest = new ArrayList<>(ids);
        for (int i = 0; i < rest.size(); i += 200) {
            try {
                for (UserDTO u : authService.getUsersFromAuthServiceByUserIds(rest.subList(i, Math.min(rest.size(), i + 200)))) {
                    if (u != null && u.getId() != null) byId.put(u.getId(), u);
                }
            } catch (Exception e) {
                log.warn("[absence] staff lookup failed: {}", e.getMessage());
            }
        }
        return new ArrayList<>(byId.values());
    }

    /** The bell (an in-app alert announcement), push and email, as switched on in the settings. Each channel on its own: one failing does not stop the rest. */
    public void deliver(String instituteId, AbsenceFollowupSettings s, List<UserDTO> to, AbsenceMessages.Filled m, String followupId) {
        List<String> ids = to.stream().map(UserDTO::getId).toList();
        if (s.bell()) {
            try {
                // The admin app's bell lists SYSTEM_ALERT announcements (the unified SYSTEM_ALERT channel
                // is only a flagged push), so the alert is posted as one, tagged with the follow-up.
                Map<String, Object> settings = new HashMap<>();
                settings.put("priority", 2);
                settings.put("isDismissible", true);
                settings.put("showBadge", true);
                settings.put("isActive", true);
                notificationService.createSystemAlertAnnouncement(instituteId, ids, m.subject(), m.text(), "system",
                        "Absence follow-up", "ADMIN", settings, "ABSENCE_FOLLOWUP", followupId);
            } catch (Exception e) {
                log.warn("[absence] bell alert failed for {}: {}", followupId, e.getMessage());
            }
        }
        if (s.push()) {
            try {
                notificationService.sendPushViaUnified(instituteId, ids, m.subject(), m.text(),
                        Map.of("type", "ABSENCE_FOLLOWUP", "followupId", followupId));
            } catch (Exception e) {
                log.warn("[absence] push alert failed for {}: {}", followupId, e.getMessage());
            }
        }
        if (s.email()) {
            for (UserDTO u : to) {
                if (u.getEmail() == null || u.getEmail().isBlank()) continue;
                try {
                    notificationService.sendHtmlEmailViaUnified(u.getEmail(), m.subject(), m.html(), instituteId,
                            null, null, "UTILITY_EMAIL", "absence-followup");
                } catch (Exception e) {
                    log.warn("[absence] email alert to {} failed for {}: {}", u.getId(), followupId, e.getMessage());
                }
            }
        }
    }
}
