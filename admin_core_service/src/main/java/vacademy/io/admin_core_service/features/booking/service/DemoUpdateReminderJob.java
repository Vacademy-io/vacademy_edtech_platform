package vacademy.io.admin_core_service.features.booking.service;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.util.HtmlUtils;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.notification_service.service.NotificationService;
import vacademy.io.common.auth.dto.UserDTO;

import vacademy.io.admin_core_service.features.engagement.entity.EngagementEngine;
import vacademy.io.admin_core_service.features.engagement.service.EngagementAutomationSettings;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * N2.3/N2.4/N2.5: no demo stays un-updated, no post-demo lead stays without a next step.
 *
 * <ul>
 *   <li>Every hour: a demo that ended an hour ago with no result recorded gets one reminder to its host:
 *       "Update demo result".</li>
 *   <li>Every morning: one list per host of their demos still waiting for a result and their post-demo
 *       leads with no next step (no open follow-up). Admins also get the demos waiting more than 3 days.</li>
 * </ul>
 * A demo "has a result" when its booking is no longer CONFIRMED or PENDING (the outcome screen moves it to
 * COMPLETED, NO_SHOW, CANCELLED or RESCHEDULED) or a meeting outcome was logged on the lead's timeline (the
 * AI assistant's way). Nothing here goes to the lead. Stateless: the hour window and the daily run decide
 * who is told, so no state is stored.
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class DemoUpdateReminderJob {

    static final Duration FIRST_AFTER = Duration.ofHours(1);
    static final Duration ESCALATE_AFTER = Duration.ofDays(3);
    static final Duration LOOK_BACK = Duration.ofDays(30);
    static final Duration POST_DEMO_WINDOW = Duration.ofDays(60);
    private static final int MAX_LINES = 25;
    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("EEE d MMM, h:mm a", Locale.ENGLISH);
    private static final String ACTOR = "DEMO_UPDATE_REMINDER";

    private final NotificationService notificationService;
    private final AuthService authService;

    @PersistenceContext
    private EntityManager em;

    /** One demo waiting for a result: [booking id, institute, host, lead row, lead name, start, end]. */
    record Pending(String bookingId, String instituteId, String hostId, String leadRowId, String leadName,
                   Instant start, Instant end, String engineId, String leadUserId) {}

    /** A post-demo lead with no next step: [institute, host, lead row, lead name, demo start]. */
    record NoNextStep(String instituteId, String hostId, String leadRowId, String leadName, Instant demoAt,
                      String engineId, String leadUserId) {}

    /** Master switch for the platform. A lead is reminded about only if its engine switched demo reminders on. */
    @org.springframework.beans.factory.annotation.Value("${booking.demo-update.enabled:true}")
    private boolean enabled;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    @org.springframework.context.annotation.Lazy
    private vacademy.io.admin_core_service.features.engagement.repository.EngagementEngineRepository engineRepository;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    @org.springframework.context.annotation.Lazy
    private EngagementAutomationSettings automationSettings;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    @org.springframework.context.annotation.Lazy
    private vacademy.io.admin_core_service.features.engagement.service.EngagementPointsOfContact pointsOfContact;

    @Scheduled(cron = "${booking.demo-update.hourly-cron:0 10 * * * *}")
    @SchedulerLock(name = "DemoUpdateFirstReminder", lockAtMostFor = "PT10M", lockAtLeastFor = "PT1M")
    public void firstReminders() {
        if (!enabled) return;
        Instant now = Instant.now();
        for (Pending p : pending(now.minus(FIRST_AFTER).minus(Duration.ofHours(1)), now.minus(FIRST_AFTER))) {
            String who = remindee(p.engineId(), p.instituteId(), p.hostId(), p.leadUserId());
            if (who == null) continue;
            tell(p.instituteId(), List.of(who), "Update the demo result: " + p.leadName(),
                    "Your demo with " + p.leadName() + " (" + WHEN.format(p.start().atZone(IST)) + ") has ended. "
                            + "Record how it went, the lead's status and the next step: open the lead, then "
                            + "Meetings, then \"Record result\".", p.leadRowId());
        }
    }

    @Scheduled(cron = "${booking.demo-update.daily-cron:0 0 9 * * *}", zone = "Asia/Kolkata")
    @SchedulerLock(name = "DemoUpdateDailyList", lockAtMostFor = "PT30M", lockAtLeastFor = "PT1M")
    public void dailyLists() {
        if (!enabled) return;
        Instant now = Instant.now();
        List<Pending> waiting = pending(now.minus(LOOK_BACK), now.minus(FIRST_AFTER));
        List<NoNextStep> noNext = withoutNextStep(now.minus(POST_DEMO_WINDOW));
        Map<String, Map<String, List<String>>> perHost = new LinkedHashMap<>(); // institute|host -> section -> lines
        for (Pending p : waiting) {
            String who = remindee(p.engineId(), p.instituteId(), p.hostId(), p.leadUserId());
            if (who == null) continue;
            perHost.computeIfAbsent(p.instituteId() + "|" + who, k -> new LinkedHashMap<>())
                    .computeIfAbsent("waiting", k -> new ArrayList<>())
                    .add(p.leadName() + ": demo on " + WHEN.format(p.start().atZone(IST)));
        }
        for (NoNextStep n : noNext) {
            String who = remindee(n.engineId(), n.instituteId(), n.hostId(), n.leadUserId());
            if (who == null) continue;
            perHost.computeIfAbsent(n.instituteId() + "|" + who, k -> new LinkedHashMap<>())
                    .computeIfAbsent("noNext", k -> new ArrayList<>())
                    .add(n.leadName() + ": demo on " + WHEN.format(n.demoAt().atZone(IST)) + ", no next step set");
        }
        perHost.forEach((key, sections) -> {
            String[] k = key.split("\\|", 2);
            tell(k[0], List.of(k[1]), "Your demo updates for today", digest(sections), null);
        });
        // N2.3: a demo still without a result after the engine's chosen days goes to the people it chose
        // (admins and/or its contacts); 0 days or nobody chosen means no escalation.
        Map<String, List<String>> late = new LinkedHashMap<>();
        Map<String, EngagementEngine> engineOf = new LinkedHashMap<>();
        for (Pending p : waiting) {
            EngagementEngine engine = engine(p.engineId());
            if (engine == null) continue;
            int days = EngagementAutomationSettings.setting(engine, EngagementAutomationSettings.DEMO_REMINDERS)
                    .path("escalateDays").asInt(3);
            if (days <= 0 || p.end().isAfter(now.minus(Duration.ofDays(days)))) continue;
            engineOf.put(engine.getId(), engine);
            late.computeIfAbsent(engine.getId(), k -> new ArrayList<>())
                    .add(p.leadName() + ": demo on " + WHEN.format(p.start().atZone(IST)) + ", host "
                            + nameOf(p.hostId()));
        }
        late.forEach((engineId, lines) -> {
            EngagementEngine engine = engineOf.get(engineId);
            List<String> to = automationSettings.recipients(engine, EngagementAutomationSettings.DEMO_REMINDERS,
                    "escalateAdmins", "escalateContacts");
            if (to.isEmpty()) return;
            tell(engine.getInstituteId(), to, "Demos with no result (" + lines.size() + ")",
                    "These demos ended a while ago and nobody has recorded how they went:\n- "
                            + String.join("\n- ", lines.subList(0, Math.min(lines.size(), MAX_LINES)))
                            + (lines.size() > MAX_LINES ? "\n…and " + (lines.size() - MAX_LINES) + " more" : ""), null);
        });
    }

    /** Who is reminded, as the engine chose: the meeting host (default) or the lead's counsellor. */
    private String remindee(String engineId, String instituteId, String hostId, String leadUserId) {
        EngagementEngine engine = engine(engineId);
        if (engine == null) return null;
        String notify = EngagementAutomationSettings.setting(engine, EngagementAutomationSettings.DEMO_REMINDERS)
                .path("notify").asText("HOST");
        if ("COUNSELLOR".equalsIgnoreCase(notify) && pointsOfContact != null) {
            String counsellor = pointsOfContact.counsellorOf(instituteId, leadUserId);
            return counsellor != null ? counsellor : hostId;
        }
        return hostId;
    }

    private EngagementEngine engine(String engineId) {
        if (engineId == null || engineRepository == null) return null;
        return engineRepository.findById(engineId).orElse(null);
    }

    static String digest(Map<String, List<String>> sections) {
        StringBuilder sb = new StringBuilder();
        List<String> waiting = sections.getOrDefault("waiting", List.of());
        List<String> noNext = sections.getOrDefault("noNext", List.of());
        if (!waiting.isEmpty()) {
            sb.append("Demos waiting for a result (").append(waiting.size()).append("):\n- ")
              .append(String.join("\n- ", waiting.subList(0, Math.min(waiting.size(), MAX_LINES)))).append("\n\n");
        }
        if (!noNext.isEmpty()) {
            sb.append("Leads after a demo with no next step (").append(noNext.size()).append("):\n- ")
              .append(String.join("\n- ", noNext.subList(0, Math.min(noNext.size(), MAX_LINES)))).append("\n\n");
        }
        sb.append("Open each lead to record the result or set the next step. Nothing is sent to the leads.");
        return sb.toString();
    }

    /** Demos that ended between from and to with no result recorded, for leads. */
    @SuppressWarnings("unchecked")
    List<Pending> pending(Instant endedFrom, Instant endedTo) {
        List<Object[]> rows = em.createNativeQuery("""
                SELECT b.id, b.institute_id, b.host_user_id, b.audience_response_id,
                       COALESCE(NULLIF(ar.parent_name, ''), b.invitee_name, 'A lead'),
                       b.scheduled_start_utc, b.scheduled_end_utc, eng.engine_id, ar.user_id
                FROM booking_instance b
                LEFT JOIN audience_response ar ON ar.id = b.audience_response_id
                JOIN LATERAL (SELECT m.engine_id
                                FROM engagement_member m
                                JOIN engagement_engine e ON e.id = m.engine_id
                               WHERE m.audience_response_id = b.audience_response_id
                                 AND e.status <> 'ARCHIVED'
                                 AND e.channels -> 'automations' -> 'demoReminders' ->> 'on' = 'true'
                               ORDER BY m.updated_at DESC NULLS LAST
                               LIMIT 1) eng ON true
                WHERE b.status IN ('CONFIRMED', 'PENDING')
                  AND b.audience_response_id IS NOT NULL
                  AND b.scheduled_end_utc >= :fromTs AND b.scheduled_end_utc < :toTs
                  AND NOT EXISTS (SELECT 1 FROM timeline_event t
                                   WHERE t.type = 'AUDIENCE_RESPONSE' AND t.type_id = b.audience_response_id
                                     AND t.action_type = 'MEETING'
                                     AND t.metadata_json ->> 'booking_instance_id' = b.id)
                ORDER BY b.scheduled_end_utc
                """)
                .setParameter("fromTs", Timestamp.from(endedFrom))
                .setParameter("toTs", Timestamp.from(endedTo))
                .getResultList();
        List<Pending> out = new ArrayList<>();
        for (Object[] r : rows) {
            out.add(new Pending((String) r[0], (String) r[1], (String) r[2], (String) r[3], r[4].toString(),
                    ((Timestamp) r[5]).toInstant(), ((Timestamp) r[6]).toInstant(), (String) r[7], (String) r[8]));
        }
        return out;
    }

    /** N2.4: leads whose demo was held, still open in the pipeline, with no open follow-up (no next step). */
    @SuppressWarnings("unchecked")
    List<NoNextStep> withoutNextStep(Instant heldSince) {
        List<Object[]> rows = em.createNativeQuery("""
                SELECT DISTINCT ON (b.audience_response_id) b.institute_id, b.host_user_id, b.audience_response_id,
                       COALESCE(NULLIF(ar.parent_name, ''), b.invitee_name, 'A lead'), b.scheduled_start_utc,
                       eng.engine_id, ar.user_id
                FROM booking_instance b
                JOIN audience_response ar ON ar.id = b.audience_response_id
                JOIN LATERAL (SELECT m.engine_id
                                FROM engagement_member m
                                JOIN engagement_engine e ON e.id = m.engine_id
                               WHERE m.audience_response_id = b.audience_response_id
                                 AND e.status <> 'ARCHIVED'
                                 AND e.channels -> 'automations' -> 'demoReminders' ->> 'on' = 'true'
                               ORDER BY m.updated_at DESC NULLS LAST
                               LIMIT 1) eng ON true
                LEFT JOIN lead_status ls ON ls.id = ar.lead_status_id
                WHERE b.status = 'COMPLETED'
                  AND b.scheduled_start_utc >= :since
                  AND ar.audience_status = 'ACTIVE'
                  AND COALESCE(ls.group_key, '') NOT IN ('CONVERTED', 'LOST', 'NOT_INTERESTED')
                  AND NOT EXISTS (SELECT 1 FROM lead_followup f
                                   WHERE f.audience_response_id = b.audience_response_id AND f.is_closed = false)
                  AND NOT EXISTS (SELECT 1 FROM timeline_event t
                                   WHERE t.type = 'AUDIENCE_RESPONSE' AND t.type_id = b.audience_response_id
                                     AND t.action_type = 'MEETING'
                                     AND t.metadata_json ->> 'booking_instance_id' = b.id
                                     AND t.metadata_json ->> 'result' = 'NOT_INTERESTED')
                  AND NOT EXISTS (SELECT 1 FROM booking_instance later
                                   WHERE later.audience_response_id = b.audience_response_id
                                     AND later.status IN ('CONFIRMED', 'PENDING')
                                     AND later.scheduled_start_utc > b.scheduled_start_utc)
                ORDER BY b.audience_response_id, b.scheduled_start_utc DESC
                """)
                .setParameter("since", Timestamp.from(heldSince))
                .getResultList();
        List<NoNextStep> out = new ArrayList<>();
        for (Object[] r : rows) {
            out.add(new NoNextStep((String) r[0], (String) r[1], (String) r[2], r[3].toString(),
                    ((Timestamp) r[4]).toInstant(), (String) r[5], (String) r[6]));
        }
        return out;
    }

    private void tell(String instituteId, List<String> userIds, String title, String body, String leadRowId) {
        try {
            notificationService.createSystemAlertAnnouncement(instituteId, userIds, title, body, ACTOR,
                    "Meetings", "ADMIN", null, leadRowId != null ? "AUDIENCE_RESPONSE" : null, leadRowId);
        } catch (Exception e) {
            log.warn("Demo update bell failed in institute {}: {}", instituteId, e.getMessage());
        }
        try {
            String html = "<p>" + HtmlUtils.htmlEscape(body).replace("\n", "<br>") + "</p>";
            for (UserDTO user : authService.getUsersFromAuthServiceByUserIds(userIds)) {
                if (user.getEmail() == null || user.getEmail().isBlank()) continue;
                notificationService.sendHtmlEmailViaUnified(user.getEmail(), title, html, instituteId,
                        null, null, "UTILITY_EMAIL", "DEMO_UPDATE_REMINDER");
            }
        } catch (Exception e) {
            log.warn("Demo update email failed in institute {}: {}", instituteId, e.getMessage());
        }
    }

    private String nameOf(String userId) {
        try {
            List<UserDTO> users = authService.getUsersFromAuthServiceByUserIds(List.of(userId));
            return users.isEmpty() || users.get(0) == null || users.get(0).getFullName() == null
                    ? "unknown" : users.get(0).getFullName();
        } catch (RuntimeException e) {
            return "unknown";
        }
    }
}
