package vacademy.io.admin_core_service.features.engagement.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.util.HtmlUtils;
import vacademy.io.admin_core_service.features.audience.dto.LeadSlaConfigDTO;
import vacademy.io.admin_core_service.features.audience.service.LeadSlaConfigService;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.engagement.entity.EngagementAction;
import vacademy.io.admin_core_service.features.engagement.entity.EngagementEngine;
import vacademy.io.admin_core_service.features.engagement.repository.EngagementActionRepository;
import vacademy.io.admin_core_service.features.engagement.repository.EngagementEngineRepository;
import vacademy.io.admin_core_service.features.notification_service.service.NotificationService;
import vacademy.io.common.auth.dto.UserDTO;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * O6: an interested lead handed to a counsellor must be contacted within a set time (default 2
 * hours, the engine's {@code channels.interestedContactMinutes}). The watch reads the
 * hand-over notes ({@link EngagementInterestHandover#MARKER}) and, while nobody has contacted the lead:
 * <ul>
 *   <li>at the limit, reminds the counsellor (bell and email);</li>
 *   <li>every 24 hours after that, reminds them again;</li>
 *   <li>a day after the hand-over, tells the institute admins and the engine's contacts, once.</li>
 * </ul>
 * Contact is anything a person logged on the lead after the hand-over: a call, a note, a message,
 * a meeting, a status change. The engine's own rows and automatic ones do not count, nor a follow-up
 * merely scheduled (the AI call files one in the counsellor's name at the hand-over). A lead that
 * was contacted, left the list, or was handed over more than {@link #WATCH_DAYS} days ago is no
 * longer watched. Progress is kept on the note itself, so no table is needed.
 *
 * <p>The clock is the one the lead list and the TAT reminders use (lead_sla_due_at): a hand-over
 * inside working hours is due after the limit, one outside them the limit after the next opening.
 * Working hours are the institute's lead working hours (Lead SLA settings) when set, else Monday to
 * Saturday 09:00 to 18:00 India time.
 */
@Component
@Slf4j
public class EngagementHandoverWatchJob {

    /** Root key of the engine's channels JSON: minutes a counsellor has to contact an interested lead. */
    public static final String SETTING = "interestedContactMinutes";
    static final int DEFAULT_MINUTES = 120;
    static final int WATCH_DAYS = 7;
    static final Duration DAILY = Duration.ofHours(24);
    static final Duration ESCALATE_AFTER = Duration.ofHours(24);
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String ACTOR = "ENGAGEMENT_ENGINE";

    @PersistenceContext
    private EntityManager em;

    private final EngagementActionRepository actionRepository;
    private final EngagementEngineRepository engineRepository;
    private final EngagementCoordinationDao coordinationDao;
    private final NotificationService notificationService;
    private final AuthService authService;

    /** S12: the interested list's pool and the lead's owner, to give the lead to another counsellor. Optional. */
    @Autowired(required = false)
    @org.springframework.context.annotation.Lazy
    private vacademy.io.admin_core_service.features.counselor_pool.service.CounselorAssignmentService counselorAssignment;

    @Autowired(required = false)
    @org.springframework.context.annotation.Lazy
    private vacademy.io.admin_core_service.features.audience.service.UserLeadProfileService userLeadProfileService;

    @Autowired(required = false)
    private LeadSlaConfigService leadSlaConfigService;

    @Autowired(required = false)
    private EngagementTeamAlertService teamAlertService;

    /** Master switch for S12 reassignment. Each engine still has to switch its own reassignment on. */
    @Value("${engagement.handover-watch.reassign-enabled:true}")
    private boolean reassignEnabled;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    @org.springframework.context.annotation.Lazy
    private vacademy.io.admin_core_service.features.engagement.repository.EngagementEngineRepository automationEngines;

    /** S12: the engine chose to give unworked interested leads to the next counsellor. Off by default. */
    boolean reassignOn(String engineId) {
        if (engineId == null || automationEngines == null) return false;
        return automationEngines.findById(engineId)
                .map(e -> EngagementAutomationSettings.on(e, EngagementAutomationSettings.REASSIGN))
                .orElse(false);
    }

    @Value("${engagement.handover-watch.enabled:true}")
    private boolean enabled = true;

    public EngagementHandoverWatchJob(EngagementActionRepository actionRepository,
                                      EngagementEngineRepository engineRepository,
                                      EngagementCoordinationDao coordinationDao,
                                      NotificationService notificationService,
                                      AuthService authService) {
        this.actionRepository = actionRepository;
        this.engineRepository = engineRepository;
        this.coordinationDao = coordinationDao;
        this.notificationService = notificationService;
        this.authService = authService;
    }

    @Scheduled(fixedDelayString = "${engagement.handover-watch.delay-ms:600000}",
            initialDelayString = "${engagement.handover-watch.initial-delay-ms:120000}")
    @SchedulerLock(name = "EngagementHandoverWatch", lockAtMostFor = "PT9M", lockAtLeastFor = "PT30S")
    public void run() {
        if (!enabled) return;
        Instant now = Instant.now();
        int reminded = 0;
        for (String noteId : openHandoverNotes(now)) {
            try {
                if (check(noteId, now)) reminded++;
            } catch (RuntimeException e) {
                log.warn("Hand-over watch failed for note {}: {}", noteId, e.getMessage());
            }
        }
        if (reminded > 0) log.info("Hand-over watch: {} reminder(s) or escalation(s) sent", reminded);
    }

    /**
     * Hand-over notes of the last WATCH_DAYS days whose lead nobody has contacted yet. Read per engine
     * that hands leads over (the engine_id, created_at index), so the action table is not scanned.
     */
    @SuppressWarnings("unchecked")
    List<String> openHandoverNotes(Instant now) {
        List<String> engines = new ArrayList<>();
        for (Object id : em.createNativeQuery("""
                SELECT e.id FROM engagement_engine e
                 WHERE e.status NOT IN ('ARCHIVED', 'DRAFT')
                   AND COALESCE(e.channels ->> 'interestedListId', '') <> ''
                """).getResultList()) {
            engines.add(id.toString());
        }
        if (engines.isEmpty()) return List.of();
        List<Object> rows = em.createNativeQuery("""
                SELECT a.id FROM engagement_action a
                 WHERE a.engine_id IN (:engines)
                   AND a.created_at >= :since
                   AND a.kind = 'NO_OP'
                   AND a.variables_json ->> '_handover' = '1'
                   AND COALESCE(a.variables_json ->> 'contactedAt', '') = ''
                   AND COALESCE(a.variables_json ->> 'closed', '') = ''
                 ORDER BY a.created_at
                 LIMIT 5000
                """)
                .setParameter("engines", engines)
                .setParameter("since", java.sql.Timestamp.from(now.minus(Duration.ofDays(WATCH_DAYS))))
                .getResultList();
        List<String> out = new ArrayList<>();
        for (Object r : rows) out.add(r.toString());
        return out;
    }

    /** One hand-over: stop watching, remind, or escalate. Returns true when someone was told. */
    boolean check(String noteId, Instant now) {
        EngagementAction note = actionRepository.findById(noteId).orElse(null);
        if (note == null || note.getVariablesJson() == null) return false;
        ObjectNode vars = read(note.getVariablesJson());
        String leadRowId = vars.path("leadRowId").asText(null);
        if (leadRowId == null) return false;
        Instant handedAt = parse(vars.path("handedAt").asText(null), note.getCreatedAt());
        if (handedAt == null) return false;

        Object[] lead = leadState(note.getInstituteId(), leadRowId);
        if (lead == null || !Boolean.TRUE.equals(lead[2])) {
            // Gone, deleted, or no longer in an interested-leads list (moved on, converted elsewhere).
            vars.put("closed", "left the interested-leads list");
            save(note, vars);
            return false;
        }
        if (contactedSince(note.getId(), leadRowId)) {
            vars.put("contactedAt", now.toString());
            save(note, vars);
            return false;
        }

        EngagementEngine engine = engineRepository.findById(note.getEngineId()).orElse(null);
        int minutes = contactMinutes(engine);
        if (!dueHasPassed(note.getId(), note.getInstituteId(), minutes)) return false;

        String leadName = lead[0] != null && !lead[0].toString().isBlank() ? lead[0].toString() : "A lead";
        String contact = lead[1] != null ? " (" + lead[1] + ")" : "";
        String counsellorId = coordinationDao.leadOwnerUserId(note.getInstituteId(), leadRowId);
        String counsellorName = nameOf(counsellorId);
        boolean told = false;

        Instant lastReminder = parse(vars.path("remindedAt").asText(null), null);
        if (lastReminder == null || !now.isBefore(lastReminder.plus(DAILY))) {
            boolean first = lastReminder == null;
            if (counsellorId != null) {
                String title = (first ? "Contact your interested lead now: " : "Still not contacted: ") + leadName;
                String body = leadName + contact + " showed interest and was handed to you "
                        + ago(handedAt, now) + " ago. Nobody has called, written or updated the lead since. "
                        + "Please contact them now and update the lead's status.";
                tell(note.getInstituteId(), List.of(counsellorId), title, body, leadRowId);
            } else {
                log.info("Hand-over {}: lead {} not contacted and has no counsellor; waiting for the escalation",
                        noteId, leadRowId);
            }
            vars.put("remindedAt", now.toString());
            told = counsellorId != null;
        }

        if (!vars.hasNonNull("escalatedAt") && !now.isBefore(handedAt.plus(ESCALATE_AFTER))) {
            // S12: a day with no contact, and the list's pool has another counsellor: the lead goes to them,
            // with a fresh contact deadline. Once per hand-over, so a lead never bounces back and forth.
            // S12: only when the engine that handed the lead over switched reassignment on.
            String reassignedTo = reassignOn(note.getEngineId())
                    ? reassign(note.getInstituteId(), leadRowId, counsellorId, leadName + contact, handedAt, now) : null;
            if (reassignedTo != null) {
                vars.put("reassignedTo", reassignedTo);
                vars.put("reassignedFrom", counsellorId == null ? "" : counsellorId);
            }
            Set<String> ids = new LinkedHashSet<>();
            try {
                ids.addAll(authService.getActiveUserIdsByRoles(note.getInstituteId(), List.of("ADMIN")));
            } catch (RuntimeException e) {
                log.warn("Hand-over {}: admins not read: {}", noteId, e.getMessage());
            }
            if (engine != null && teamAlertService != null) {
                ids.addAll(teamAlertService.withAccess(note.getInstituteId(), notifyIds(engine)));
            }
            if (counsellorId != null) ids.remove(counsellorId);
            ids.removeIf(i -> i == null || i.isBlank());
            if (!ids.isEmpty()) {
                String title = "Interested lead not contacted for a day: " + leadName;
                String body = leadName + contact + " showed interest " + ago(handedAt, now) + " ago and "
                        + (counsellorId != null ? "was handed to " + (counsellorName != null ? counsellorName : "a counsellor")
                           : "has no counsellor (the list's pool could not assign one)")
                        + ", but nobody has contacted them yet. "
                        + (reassignedTo != null
                           ? "The lead has been given to " + Optional.ofNullable(nameOf(reassignedTo)).orElse("another counsellor")
                             + ", who has been asked to call them now."
                           : "Please make sure someone calls them today, or give the lead to another counsellor.");
                tell(note.getInstituteId(), List.copyOf(ids), title, body, leadRowId);
                told = true;
            }
            vars.put("escalatedAt", now.toString());
        }
        save(note, vars);
        return told;
    }

    /**
     * S12: give a not-contacted lead to the next counsellor of its list's pool, never the current owner,
     * and tell both. Null when there is nobody else, the lead has no account to hold an owner, or anything
     * fails (the escalation alert still goes out).
     */
    String reassign(String instituteId, String leadRowId, String currentId, String who, Instant handedAt, Instant now) {
        if (!reassignEnabled || counselorAssignment == null || userLeadProfileService == null) return null;
        try {
            @SuppressWarnings("unchecked")
            List<Object[]> rows = em.createNativeQuery(
                    "SELECT ar.audience_id, ar.user_id FROM audience_response ar WHERE ar.id = :id")
                    .setParameter("id", leadRowId).getResultList();
            if (rows.isEmpty() || rows.get(0)[0] == null || rows.get(0)[1] == null) return null;
            String audienceId = rows.get(0)[0].toString();
            String userId = rows.get(0)[1].toString();
            Set<String> exclude = currentId == null ? Set.of() : Set.of(currentId);
            String next = counselorAssignment.pickAnotherCounselor(audienceId, exclude).orElse(null);
            if (next == null || next.equals(currentId)) return null;
            String nextName = nameOf(next);
            userLeadProfileService.reassignCounselor(userId, instituteId, next, nextName);
            tell(instituteId, List.of(next), "New interested lead for you: " + who,
                    who + " showed interest " + ago(handedAt, now) + " ago and nobody has contacted them yet. "
                            + "The lead is now yours: please call them now and update the lead's status.", leadRowId);
            if (currentId != null) {
                tell(instituteId, List.of(currentId), "Lead moved to another counsellor: " + who,
                        who + " was not contacted for a day after showing interest, so the lead has been given to "
                                + (nextName != null ? nextName : "another counsellor") + ".", leadRowId);
            }
            log.info("Hand-over: lead {} not contacted by {}, given to {}", leadRowId, currentId, next);
            return next;
        } catch (Exception e) {
            log.warn("Hand-over: reassigning lead {} failed: {}", leadRowId, e.getMessage());
            return null;
        }
    }

    /** The engine's limit in minutes (channels.interestedContactMinutes), else 2 hours. */
    static int contactMinutes(EngagementEngine engine) {
        if (engine == null || engine.getChannels() == null || engine.getChannels().isBlank()) return DEFAULT_MINUTES;
        try {
            JsonNode n = JSON.readTree(engine.getChannels()).path(SETTING);
            int m = n.isNumber() ? n.asInt() : n.isTextual() ? Integer.parseInt(n.asText().trim()) : DEFAULT_MINUTES;
            return m >= 5 && m <= 7 * 24 * 60 ? m : DEFAULT_MINUTES;
        } catch (Exception e) {
            return DEFAULT_MINUTES;
        }
    }

    /** [parent_name, phone or email, still in an interested-leads list] for an ACTIVE lead row, else null. */
    Object[] leadState(String instituteId, String leadRowId) {
        @SuppressWarnings("unchecked")
        List<Object[]> rows = em.createNativeQuery("""
                SELECT ar.parent_name, COALESCE(NULLIF(ar.parent_mobile, ''), ar.parent_email),
                       EXISTS (SELECT 1 FROM engagement_engine e
                                WHERE e.institute_id = :instituteId
                                  AND e.status NOT IN ('ARCHIVED', 'DRAFT')
                                  AND e.channels ->> 'interestedListId' = ar.audience_id)
                  FROM audience_response ar
                 WHERE ar.id = :id AND ar.audience_status = 'ACTIVE'
                """)
                .setParameter("instituteId", instituteId)
                .setParameter("id", leadRowId)
                .getResultList();
        return rows.isEmpty() ? null : rows.get(0);
    }

    /**
     * Whether a person logged anything on the lead after the hand-over note: an activity (call, note,
     * meeting, follow-up), a message or a status change. Rows by the engine or the system do not count.
     * One EXISTS per way a timeline row names the lead, so each is an index probe.
     */
    boolean contactedSince(String noteId, String leadRowId) {
        Object r = em.createNativeQuery("""
                WITH h AS (SELECT a.created_at AS at FROM engagement_action a WHERE a.id = :noteId),
                     l AS (SELECT ar.id, ar.user_id FROM audience_response ar WHERE ar.id = :leadRowId)
                SELECT EXISTS (
                           SELECT 1 FROM timeline_event te, h, l
                            WHERE te.type IN ('AUDIENCE_RESPONSE', 'LEAD') AND te.type_id = l.id
                              AND te.created_at > h.at
                              AND te.actor_id IS NOT NULL
                              AND COALESCE(te.actor_type, 'SYSTEM') NOT IN ('SYSTEM', 'ENGAGEMENT_ENGINE')
                              AND COALESCE(te.action_type, '') <> 'FOLLOWUP_SCHEDULED'
                              AND (te.category = 'ACTIVITY'
                                   OR te.action_type IN ('REACHOUT', 'STATUS_CHANGED', 'LEAD_CONVERTED', 'LEAD_LOST')))
                    OR EXISTS (
                           SELECT 1 FROM timeline_event te, h, l
                            WHERE l.user_id IS NOT NULL AND te.student_user_id = l.user_id
                              AND te.created_at > h.at
                              AND te.actor_id IS NOT NULL
                              AND COALESCE(te.actor_type, 'SYSTEM') NOT IN ('SYSTEM', 'ENGAGEMENT_ENGINE')
                              AND COALESCE(te.action_type, '') <> 'FOLLOWUP_SCHEDULED'
                              AND (te.category = 'ACTIVITY'
                                   OR te.action_type IN ('REACHOUT', 'STATUS_CHANGED', 'LEAD_CONVERTED', 'LEAD_LOST')))
                """)
                .setParameter("noteId", noteId)
                .setParameter("leadRowId", leadRowId)
                .getSingleResult();
        return Boolean.TRUE.equals(r);
    }

    /** Whether the limit has passed, from the note (lead_sla_due_at, the rule the TAT reminders use). */
    boolean dueHasPassed(String noteId, String instituteId, int minutes) {
        Object r = em.createNativeQuery("""
                SELECT lead_sla_due_at(a.created_at, CAST(:minutes AS integer), CAST(:rule AS jsonb)) <= LOCALTIMESTAMP
                  FROM engagement_action a WHERE a.id = :noteId
                """)
                .setParameter("minutes", minutes)
                .setParameter("rule", workingHoursRule(instituteId, minutes))
                .setParameter("noteId", noteId)
                .getSingleResult();
        return Boolean.TRUE.equals(r);
    }

    /** The institute's lead working hours, else Monday to Saturday 09:00 to 18:00 India time. */
    String workingHoursRule(String instituteId, int minutes) {
        if (leadSlaConfigService != null) {
            try {
                LeadSlaConfigDTO cfg = leadSlaConfigService.getSchedulerConfig(instituteId);
                String rule = cfg != null && cfg.getTatReminder() != null ? cfg.getTatReminder().getWorkingHoursRule() : null;
                if (rule != null && !rule.isBlank()) return rule;
            } catch (RuntimeException e) {
                log.debug("Lead working hours of institute {} not read: {}", instituteId, e.getMessage());
            }
        }
        // Outside hours the clock starts at opening: due the limit after 09:00.
        int off = Math.min(9 * 60 + minutes, 17 * 60 + 59);
        return String.format("{\"tz\":\"Asia/Kolkata\",\"days\":[1,2,3,4,5,6],\"start\":\"09:00\",\"end\":\"18:00\","
                + "\"off\":\"%02d:%02d\"}", off / 60, off % 60);
    }

    private List<String> notifyIds(EngagementEngine engine) {
        try {
            List<String> ids = JSON.readValue(engine.getNotifyUserIds() == null ? "[]" : engine.getNotifyUserIds(),
                    new com.fasterxml.jackson.core.type.TypeReference<List<String>>() {});
            return ids != null ? ids : List.of();
        } catch (Exception e) {
            return List.of();
        }
    }

    private void tell(String instituteId, List<String> userIds, String title, String body, String leadRowId) {
        try {
            notificationService.createSystemAlertAnnouncement(instituteId, userIds, title, body, ACTOR,
                    "Engagement Engine", "ADMIN", null, "AUDIENCE_RESPONSE", leadRowId);
        } catch (Exception e) {
            log.warn("Hand-over reminder bell failed for lead {}: {}", leadRowId, e.getMessage());
        }
        try {
            String html = "<p>" + HtmlUtils.htmlEscape(body).replace("\n", "<br>") + "</p>";
            for (UserDTO user : authService.getUsersFromAuthServiceByUserIds(userIds)) {
                if (user.getEmail() == null || user.getEmail().isBlank()) continue;
                notificationService.sendHtmlEmailViaUnified(user.getEmail(), title, html, instituteId,
                        null, null, "UTILITY_EMAIL", "ENGAGEMENT_TEAM_ALERT");
            }
        } catch (Exception e) {
            log.warn("Hand-over reminder email failed for lead {}: {}", leadRowId, e.getMessage());
        }
    }

    private String nameOf(String userId) {
        if (userId == null) return null;
        try {
            List<UserDTO> users = authService.getUsersFromAuthServiceByUserIds(List.of(userId));
            return users.isEmpty() || users.get(0) == null ? null : users.get(0).getFullName();
        } catch (RuntimeException e) {
            return null;
        }
    }

    private void save(EngagementAction note, ObjectNode vars) {
        note.setVariablesJson(vars.toString());
        actionRepository.save(note);
    }

    static String ago(Instant from, Instant now) {
        long minutes = Math.max(0, Duration.between(from, now).toMinutes());
        if (minutes < 120) return minutes + " minutes";
        long hours = minutes / 60;
        if (hours < 48) return hours + " hours";
        return (hours / 24) + " days";
    }

    private static ObjectNode read(String json) {
        try {
            JsonNode n = JSON.readTree(json);
            return n instanceof ObjectNode o ? o : JSON.createObjectNode();
        } catch (Exception e) {
            return JSON.createObjectNode();
        }
    }

    private static Instant parse(String s, Instant fallback) {
        if (s == null || s.isBlank()) return fallback;
        try {
            return Instant.parse(s);
        } catch (Exception e) {
            return fallback;
        }
    }
}
