package vacademy.io.admin_core_service.features.engagement.service;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.notification_service.service.NotificationService;
import vacademy.io.common.auth.dto.UserDTO;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The people an institute wants told when its engagement engine needs a human: the admins and the
 * counsellor assigned to the lead. One place, so every engine alert (a callback that could not be
 * placed, a meeting booked, a rejected WhatsApp template) reaches the same people the same way: an
 * email and a bell alert. The per-engine contacts another team is building plug in at
 * {@link #recipients}.
 */
@Service
@Slf4j
public class EngagementPointsOfContact {

    private static final String EMAIL_TYPE = "UTILITY_EMAIL";

    @Autowired @Lazy private AuthService authService;
    @Autowired @Lazy private NotificationService notificationService;
    @Autowired @Lazy private EngagementSettingsService settingsService;
    @PersistenceContext private EntityManager em;

    /** Admins of the institute, plus the counsellor assigned to {@code leadUserId} when given. */
    public List<UserDTO> recipients(String instituteId, String leadUserId) {
        return resolve(instituteId, leadUserId).people();
    }

    /** The people behind an alert and why each is on it: {@code adminIds} are admins, {@code counsellorId} is the lead's own. */
    private record Audience(List<UserDTO> people, java.util.Set<String> adminIds, String counsellorId) {}

    private Audience resolve(String instituteId, String leadUserId) {
        Map<String, UserDTO> byId = new LinkedHashMap<>();
        try {
            for (UserDTO u : authService.requireUsersByInstituteAndRoles(instituteId, List.of("ADMIN"))) {
                if (u != null && u.getId() != null) byId.put(u.getId(), u);
            }
        } catch (Exception e) {
            log.warn("Alert: could not resolve admins of {}: {}", instituteId, e.getMessage());
        }
        java.util.Set<String> adminIds = new java.util.HashSet<>(byId.keySet());
        String counsellor = assignedCounsellor(instituteId, leadUserId);
        if (counsellor != null && !byId.containsKey(counsellor)) {
            try {
                for (UserDTO u : authService.getUsersFromAuthServiceByUserIds(List.of(counsellor))) {
                    if (u != null && u.getId() != null) byId.put(u.getId(), u);
                }
            } catch (Exception e) {
                log.warn("Alert: could not resolve counsellor {}: {}", counsellor, e.getMessage());
            }
        }
        return new Audience(new ArrayList<>(byId.values()), adminIds, counsellor);
    }

    /**
     * Who owns a follow-up for this lead: the assigned counsellor, else the first admin. Null when the
     * institute has neither (nothing can own it).
     */
    public String ownerFor(String instituteId, String leadUserId) {
        String counsellor = assignedCounsellor(instituteId, leadUserId);
        if (counsellor != null) return counsellor;
        List<UserDTO> people = recipients(instituteId, null);
        return people.isEmpty() ? null : people.get(0).getId();
    }

    /**
     * Emails and bell-alerts the points of contact. Best effort per recipient: a failure to reach one
     * person never stops the others, and never fails the caller.
     *
     * @param sourceKind / sourceId  tag on the bell alert, so it can be found later
     */
    public int alert(String instituteId, String leadUserId, String title, String htmlBody,
                     String sourceKind, String sourceId) {
        return send(recipients(instituteId, leadUserId), instituteId, title, htmlBody, sourceKind, sourceId);
    }

    /**
     * The AI callback alerts ("did not connect", "needs a time"). Same people as {@link #alert}, minus whoever the
     * institute has left out: a whole role (admins or the lead's counsellor) or named individuals
     * (see {@link AiCallbackAlertSettings}). Someone left out gets neither the email nor the bell.
     */
    public int alertAiCallback(String instituteId, String leadUserId, String title, String htmlBody,
                               String sourceKind, String sourceId) {
        Audience audience = resolve(instituteId, leadUserId);
        AiCallbackAlertSettings rules = settingsService.aiCallbackAlerts(instituteId);
        List<UserDTO> told = audience.people().stream()
                .filter(u -> rules.tells(u.getId(), audience.adminIds().contains(u.getId()),
                        u.getId().equals(audience.counsellorId())))
                .toList();
        if (told.isEmpty()) {
            log.info("Alert '{}' for institute {}: everyone is muted or switched off, nobody emailed", title, instituteId);
            return 0;
        }
        return send(told, instituteId, title, htmlBody, sourceKind, sourceId);
    }

    /**
     * The same alert for something that is about the institute's engines, not one lead: the admins
     * plus the people chosen on the engines ({@code alsoUserIds}), each told once.
     */
    public int alertTeam(String instituteId, java.util.Collection<String> alsoUserIds, String title, String htmlBody,
                         String sourceKind, String sourceId) {
        Map<String, UserDTO> byId = new LinkedHashMap<>();
        for (UserDTO u : recipients(instituteId, null)) byId.put(u.getId(), u);
        List<String> extra = alsoUserIds == null ? List.of() : alsoUserIds.stream()
                .filter(id -> id != null && !id.isBlank() && !byId.containsKey(id)).distinct().toList();
        if (!extra.isEmpty()) {
            try {
                for (UserDTO u : authService.getUsersFromAuthServiceByUserIds(extra)) {
                    if (u != null && u.getId() != null) byId.putIfAbsent(u.getId(), u);
                }
            } catch (Exception e) {
                log.warn("Alert '{}': could not resolve the engines' contacts: {}", title, e.getMessage());
            }
        }
        return send(new ArrayList<>(byId.values()), instituteId, title, htmlBody, sourceKind, sourceId);
    }

    /**
     * Email and bell to exactly these people (an engine's chosen recipients), nobody else. Nothing is sent
     * when the list is empty.
     */
    public int alertUsers(String instituteId, java.util.Collection<String> userIds, String title, String htmlBody,
                          String sourceKind, String sourceId) {
        List<String> ids = userIds == null ? List.of() : userIds.stream()
                .filter(id -> id != null && !id.isBlank()).distinct().toList();
        if (ids.isEmpty()) return 0;
        List<UserDTO> people = new ArrayList<>();
        try {
            for (UserDTO u : authService.getUsersFromAuthServiceByUserIds(ids)) {
                if (u != null && u.getId() != null) people.add(u);
            }
        } catch (Exception e) {
            log.warn("Alert '{}': could not resolve the chosen people: {}", title, e.getMessage());
            return 0;
        }
        return send(people, instituteId, title, htmlBody, sourceKind, sourceId);
    }

    private int send(List<UserDTO> people, String instituteId, String title, String htmlBody,
                     String sourceKind, String sourceId) {
        if (people.isEmpty()) {
            log.warn("Alert '{}' for institute {}: nobody to tell (no admin or counsellor found)", title, instituteId);
            return 0;
        }
        int emailed = 0;
        for (UserDTO u : people) {
            if (u.getEmail() == null || u.getEmail().isBlank()) continue;
            try {
                notificationService.sendHtmlEmailViaUnified(u.getEmail(), title, htmlBody, instituteId, null, null, EMAIL_TYPE,
                        "ENGAGEMENT_TEAM_ALERT");
                emailed++;
            } catch (Exception e) {
                log.warn("Alert '{}': email to {} failed: {}", title, u.getEmail(), e.getMessage());
            }
        }
        try {
            Map<String, Object> settings = new HashMap<>();
            settings.put("priority", 2);
            settings.put("isDismissible", true);
            settings.put("showBadge", true);
            settings.put("isActive", true);
            notificationService.createSystemAlertAnnouncement(instituteId,
                    people.stream().map(UserDTO::getId).toList(), title, stripTags(htmlBody), "system",
                    "Engagement engine", "ADMIN", settings, sourceKind, sourceId);
        } catch (Exception e) {
            log.warn("Alert '{}': bell alert failed: {}", title, e.getMessage());
        }
        return emailed;
    }

    /** The lead's own counsellor, or null (never an admin in their place). */
    public String counsellorOf(String instituteId, String leadUserId) {
        return assignedCounsellor(instituteId, leadUserId);
    }

    private String assignedCounsellor(String instituteId, String leadUserId) {
        if (leadUserId == null || leadUserId.isBlank()) return null;
        try {
            @SuppressWarnings("unchecked")
            List<Object> rows = em.createNativeQuery("""
                    SELECT assigned_counselor_id FROM user_lead_profile
                     WHERE user_id = :u AND institute_id = :i AND assigned_counselor_id IS NOT NULL LIMIT 1
                    """).setParameter("u", leadUserId).setParameter("i", instituteId).getResultList();
            return rows.isEmpty() ? null : String.valueOf(rows.get(0));
        } catch (Exception e) {
            log.warn("Alert: counsellor lookup failed for {}: {}", leadUserId, e.getMessage());
            return null;
        }
    }

    static String stripTags(String html) {
        return html == null ? "" : html.replaceAll("(?i)<br\\s*/?>|</p>", " ").replaceAll("<[^>]+>", "").replaceAll("\\s+", " ").trim();
    }

    /** Escapes text that comes from a lead (names, their words) before it goes into an email. */
    public static String esc(String s) {
        return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
