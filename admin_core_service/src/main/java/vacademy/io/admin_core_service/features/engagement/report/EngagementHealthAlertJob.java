package vacademy.io.admin_core_service.features.engagement.report;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import vacademy.io.admin_core_service.features.engagement.entity.EngagementEngine;
import vacademy.io.admin_core_service.features.engagement.repository.EngagementEngineRepository;
import vacademy.io.admin_core_service.features.engagement.repository.EngagementMemberRepository;
import vacademy.io.admin_core_service.features.engagement.service.EngagementAutomationSettings;
import vacademy.io.admin_core_service.features.engagement.service.EngagementPointsOfContact;
import vacademy.io.admin_core_service.features.institute.service.InstituteTimezoneService;

import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static vacademy.io.admin_core_service.features.engagement.service.EngagementPointsOfContact.esc;

/**
 * Stage 7, plan L and H5: tell a person, the moment it happens, when part of the loop stops.
 * <ul>
 *   <li>an engine has people due but has decided nothing for 6 hours;</li>
 *   <li>messages that should have gone out on their own are 6 hours late;</li>
 *   <li>AI calls have waited 2 hours to be dialled (checked in working hours only);</li>
 *   <li>more than a fifth of an engine's WhatsApp messages failed yesterday (once a day, at 10:00);</li>
 *   <li>an interested reply has waited 2 hours for an answer (to the lead's owner).</li>
 * </ul>
 * No state is kept: each run looks at the 15 minutes in which a problem crossed its limit, so one
 * stall gives one alert, and the next stall another. The page shows every open problem all the time.
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class EngagementHealthAlertJob {

    static final Duration WINDOW = Duration.ofMinutes(15);

    private final EngagementActionCenterDao dao;
    private final EngagementMemberRepository memberRepository;
    private final EngagementEngineRepository engineRepository;
    private final EngagementPointsOfContact pointsOfContact;
    private final InstituteTimezoneService timezoneService;
    private final ObjectMapper objectMapper;
    private final EngagementAutomationSettings automationSettings;

    /** Master switch for the platform. Each engine still has to switch its own alerts on. */
    @Value("${engagement.health-alerts.enabled:true}")
    private boolean enabled;

    /** Whether something that started at {@code start} reached its limit {@code after} during this run's window. */
    static boolean crossed(Instant start, Duration after, Instant now) {
        if (start == null) return false;
        Instant due = start.plus(after);
        return !due.isAfter(now) && due.isAfter(now.minus(WINDOW));
    }

    @Scheduled(cron = "${engagement.health-alerts.cron:0 */15 * * * *}")
    @SchedulerLock(name = "EngagementHealthAlerts", lockAtMostFor = "PT10M", lockAtLeastFor = "PT5M")
    public void run() {
        if (!enabled) return;
        Instant now = Instant.now();
        for (String instituteId : memberRepository.institutesWithLiveEngines()) {
            try {
                check(instituteId, now);
            } catch (Exception e) {
                log.warn("Health alerts for institute {} failed: {}", instituteId, e.getMessage());
            }
        }
    }

    void check(String instituteId, Instant now) {
        int hour = now.atZone(timezoneService.getZone(instituteId)).getHour();
        int minute = now.atZone(timezoneService.getZone(instituteId)).getMinute();
        Map<String, EngagementEngine> engines = new java.util.LinkedHashMap<>();
        for (EngagementEngine e : EngagementAutomationSettings.withOn(
                engineRepository.findByInstituteIdOrderByCreatedAtDesc(instituteId), EngagementAutomationSettings.ALERTS)) {
            engines.put(e.getId(), e);
        }
        // Per engine: only an engine that switched alerts on, for the kinds it ticked, to the people it chose.
        if (engines.isEmpty()) return;
        for (Object[] r : dao.enginePulse(instituteId, now)) {
            EngagementEngine engine = engines.get((String) r[0]);
            if (engine == null) continue;
            String name = (String) r[1];
            long due = num(r[4]);
            Instant lastDecision = EngagementActionCenterService.instant(r[5]);
            Instant oldestOverdue = EngagementActionCenterService.instant(r[6]);
            long waSends = num(r[8]);
            long waFailed = num(r[9]);
            if (due > 0 && crossed(lastDecision, EngagementActionCenterService.STALL, now)
                    && EngagementAutomationSettings.alertKindOn(engine, "DECIDING")) {
                tell(engine, "\"" + name + "\" has stopped deciding",
                        "<p>" + due + " people are due on <b>" + esc(name) + "</b>, but it has decided nothing for 6 hours.</p>"
                                + "<p>Usual causes: AI credits used up, a data source failing, or no active brief. "
                                + "Open the engine to see its last error.</p>", "ENGINE_STALLED_DECIDING");
            }
            // The oldest send still waiting 6 hours after its time: alert in the run where it got there.
            if (crossed(oldestOverdue, EngagementActionCenterService.STALL, now)
                    && EngagementAutomationSettings.alertKindOn(engine, "SENDING")) {
                tell(engine, "\"" + name + "\" is not sending",
                        "<p>Messages on <b>" + esc(name) + "</b> that should have gone out on their own are 6 hours late.</p>"
                                + "<p>Usual causes: automatic sending paused, no approved WhatsApp template, a usage "
                                + "limit, or sends being refused. Check the engine's failed actions.</p>", "ENGINE_STALLED_SENDING");
            }
            if (hour == 10 && minute < 15 && waSends >= 20 && waFailed * 5 > waSends
                    && EngagementAutomationSettings.alertKindOn(engine, "WHATSAPP_FAILING")) {
                tell(engine, "WhatsApp messages failing on \"" + name + "\"",
                        "<p>" + waFailed + " of " + waSends + " WhatsApp messages on <b>" + esc(name)
                                + "</b> failed in the last day.</p><p>Check whether Meta paused or rejected a template, "
                                + "and the number's quality rating.</p>", "ENGINE_WHATSAPP_FAILING");
            }
        }

        if (hour >= 10 && hour < 19) {
            java.util.Set<String> callPeople = new java.util.LinkedHashSet<>();
            for (EngagementEngine e : engines.values()) {
                if (EngagementAutomationSettings.alertKindOn(e, "AI_CALLS")) {
                    callPeople.addAll(automationSettings.recipients(e, EngagementAutomationSettings.ALERTS));
                }
            }
            Object[] calls = callPeople.isEmpty() ? null : dao.stuckCalls(instituteId, now);
            Instant oldest = calls == null ? null : EngagementActionCenterService.instant(calls[0]);
            // stuckCalls already keeps only calls waiting 2 hours or more: alert when the oldest just got there.
            if (oldest != null && crossed(oldest, Duration.ofHours(2), now)) {
                String error = calls[2] == null ? "" : "<p>Last error: " + esc(String.valueOf(calls[2])) + "</p>";
                pointsOfContact.alertUsers(instituteId, callPeople, "AI calls are not being placed",
                        "<p>" + num(calls[1]) + " AI calls have waited more than 2 hours to be dialled.</p>" + error
                                + "<p>Usual causes: the calling account is out of balance, no calling line is set up, "
                                + "or the number is refused.</p>", "ENGINE_AI_CALLS_STUCK", instituteId + ":" + oldest);
            }
        }

        // H5: an interested reply waiting 2 hours, for engines that ticked it: the replies that arrived in the
        // 15 minutes that are now 2 hours old, to the engine's chosen people (and the lead's counsellor if chosen).
        List<String> replyEngines = engines.values().stream()
                .filter(e -> EngagementAutomationSettings.alertKindOn(e, "REPLY_WAITING")).map(EngagementEngine::getId).toList();
        if (replyEngines.isEmpty()) return;
        Instant arrivedTo = now.minus(EngagementActionCenterService.ANSWER_WITHIN);
        List<Object[]> late = dao.interestedRepliesArrived(replyEngines, arrivedTo.minus(WINDOW), arrivedTo);
        if (late.isEmpty()) return;
        Set<String> members = new HashSet<>();
        for (Object[] r : late) members.add((String) r[2]);
        Map<String, Object[]> leads = dao.leadsOfMembers(members);
        Map<String, List<Object[]>> byEngine = new java.util.LinkedHashMap<>();
        for (Object[] r : late) byEngine.computeIfAbsent((String) r[1], k -> new java.util.ArrayList<>()).add(r);
        for (Map.Entry<String, List<Object[]>> en : byEngine.entrySet()) {
            EngagementEngine engine = engines.get(en.getKey());
            if (engine == null) continue;
            boolean toCounsellor = EngagementAutomationSettings.setting(engine, EngagementAutomationSettings.ALERTS)
                    .path("counsellor").asBoolean(false);
            List<String> chosen = automationSettings.recipients(engine, EngagementAutomationSettings.ALERTS);
            List<Object[]> rows = en.getValue();
            if (rows.size() > 3) {
                // A burst: one note with the names, not one email per reply.
                StringBuilder names = new StringBuilder("<ul>");
                Set<String> people = new java.util.LinkedHashSet<>(chosen);
                for (Object[] r : rows.subList(0, Math.min(rows.size(), 15))) {
                    Object[] lead = leads.get((String) r[2]);
                    names.append("<li>").append(esc(lead != null && lead[2] != null ? (String) lead[2] : "A lead"))
                            .append(" (").append(esc(String.valueOf(r[3]).toLowerCase())).append(")</li>");
                    if (toCounsellor && lead != null) people.add(pointsOfContact.counsellorOf(instituteId, (String) lead[1]));
                }
                names.append("</ul>");
                pointsOfContact.alertUsers(instituteId, people, rows.size() + " interested replies waiting 2 hours",
                        "<p>These people replied to <b>" + esc(engine.getName()) + "</b> showing interest and nobody has"
                                + " answered for 2 hours:</p>" + names + "<p>Answer them from the engagement inbox.</p>",
                        "ENGAGEMENT_REPLY_WAITING", engine.getId() + ":" + now);
                continue;
            }
            for (Object[] r : rows) {
                Object[] lead = leads.get((String) r[2]);
                String leadUserId = lead == null ? null : (String) lead[1];
                String who = lead != null && lead[2] != null ? (String) lead[2] : "A lead";
                Set<String> people = new java.util.LinkedHashSet<>(chosen);
                if (toCounsellor) people.add(pointsOfContact.counsellorOf(instituteId, leadUserId));
                pointsOfContact.alertUsers(instituteId, people, "Interested reply waiting 2 hours: " + who,
                        "<p><b>" + esc(who) + "</b> replied on " + esc(String.valueOf(r[3]).toLowerCase())
                                + " showing interest (" + esc(String.valueOf(r[4]).replace('_', ' '))
                                + ") and nobody has answered yet.</p><p>Answer from the engagement inbox.</p>",
                        "ENGAGEMENT_REPLY_WAITING", (String) r[0]);
            }
        }
    }

    private void tell(EngagementEngine engine, String title, String html, String kind) {
        pointsOfContact.alertUsers(engine.getInstituteId(),
                automationSettings.recipients(engine, EngagementAutomationSettings.ALERTS), title, html, kind, engine.getId());
    }

    private static long num(Object o) {
        return o == null ? 0 : ((Number) o).longValue();
    }
}
