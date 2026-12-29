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

    @Value("${engagement.health-alerts.enabled:false}")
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
        for (Object[] r : dao.enginePulse(instituteId, now)) {
            String engineId = (String) r[0];
            String name = (String) r[1];
            long due = num(r[4]);
            Instant lastDecision = EngagementActionCenterService.instant(r[5]);
            Instant oldestOverdue = EngagementActionCenterService.instant(r[6]);
            long waSends = num(r[8]);
            long waFailed = num(r[9]);
            if (due > 0 && crossed(lastDecision, EngagementActionCenterService.STALL, now)) {
                tellTeam(instituteId, engineId, "\"" + name + "\" has stopped deciding",
                        "<p>" + due + " people are due on <b>" + esc(name) + "</b>, but it has decided nothing for 6 hours.</p>"
                                + "<p>Usual causes: AI credits used up, a data source failing, or no active brief. "
                                + "Open the engine to see its last error.</p>", "ENGINE_STALLED_DECIDING");
            }
            // The oldest send still waiting 6 hours after its time: alert in the run where it got there.
            if (crossed(oldestOverdue, EngagementActionCenterService.STALL, now)) {
                tellTeam(instituteId, engineId, "\"" + name + "\" is not sending",
                        "<p>Messages on <b>" + esc(name) + "</b> that should have gone out on their own are 6 hours late.</p>"
                                + "<p>Usual causes: automatic sending paused, no approved WhatsApp template, a usage "
                                + "limit, or sends being refused. Check the engine's failed actions.</p>", "ENGINE_STALLED_SENDING");
            }
            if (hour == 10 && minute < 15 && waSends >= 20 && waFailed * 5 > waSends) {
                tellTeam(instituteId, engineId, "WhatsApp messages failing on \"" + name + "\"",
                        "<p>" + waFailed + " of " + waSends + " WhatsApp messages on <b>" + esc(name)
                                + "</b> failed in the last day.</p><p>Check whether Meta paused or rejected a template, "
                                + "and the number's quality rating.</p>", "ENGINE_WHATSAPP_FAILING");
            }
        }

        if (hour >= 10 && hour < 19) {
            Object[] calls = dao.stuckCalls(instituteId, now);
            Instant oldest = calls == null ? null : EngagementActionCenterService.instant(calls[0]);
            // stuckCalls already keeps only calls waiting 2 hours or more: alert when the oldest just got there.
            if (oldest != null && crossed(oldest, Duration.ofHours(2), now)) {
                String error = calls[2] == null ? "" : "<p>Last error: " + esc(String.valueOf(calls[2])) + "</p>";
                pointsOfContact.alertTeam(instituteId, List.of(), "AI calls are not being placed",
                        "<p>" + num(calls[1]) + " AI calls have waited more than 2 hours to be dialled.</p>" + error
                                + "<p>Usual causes: the calling account is out of balance, no calling line is set up, "
                                + "or the number is refused.</p>", "ENGINE_AI_CALLS_STUCK", instituteId + ":" + oldest);
            }
        }

        // H5: an interested reply waiting 2 hours goes to the lead's owner (and the admins), once: the
        // replies that arrived in the 15 minutes that are now 2 hours old.
        List<String> engines = dao.engineIds(instituteId);
        Instant arrivedTo = now.minus(EngagementActionCenterService.ANSWER_WITHIN);
        List<Object[]> late = dao.interestedRepliesArrived(engines, arrivedTo.minus(WINDOW), arrivedTo);
        Set<String> members = new HashSet<>();
        for (Object[] r : late) members.add((String) r[2]);
        if (late.isEmpty()) return;
        Map<String, Object[]> leads = dao.leadsOfMembers(members);
        if (late.size() > 3) {
            // A burst: one note to the team with the names, not one email per reply.
            StringBuilder names = new StringBuilder("<ul>");
            for (Object[] r : late.subList(0, Math.min(late.size(), 15))) {
                Object[] lead = leads.get((String) r[2]);
                names.append("<li>").append(esc(lead != null && lead[2] != null ? (String) lead[2] : "A lead"))
                        .append(" (").append(esc(String.valueOf(r[3]).toLowerCase())).append(")</li>");
            }
            names.append("</ul>");
            pointsOfContact.alertTeam(instituteId, List.of(), late.size() + " interested replies waiting 2 hours",
                    "<p>These people replied showing interest and nobody has answered for 2 hours:</p>" + names
                            + "<p>Answer them from the engagement inbox.</p>",
                    "ENGAGEMENT_REPLY_WAITING", instituteId + ":" + now);
            return;
        }
        for (Object[] r : late) {
            Object[] lead = leads.get((String) r[2]);
            String leadUserId = lead == null ? null : (String) lead[1];
            String who = lead != null && lead[2] != null ? (String) lead[2] : "A lead";
            pointsOfContact.alert(instituteId, leadUserId, "Interested reply waiting 2 hours: " + who,
                    "<p><b>" + esc(who) + "</b> replied on " + esc(String.valueOf(r[3]).toLowerCase())
                            + " showing interest (" + esc(String.valueOf(r[4]).replace('_', ' '))
                            + ") and nobody has answered yet.</p><p>Answer from the engagement inbox.</p>",
                    "ENGAGEMENT_REPLY_WAITING", (String) r[0]);
        }
    }

    private void tellTeam(String instituteId, String engineId, String title, String html, String kind) {
        EngagementEngine engine = engineRepository.findById(engineId).orElse(null);
        List<String> contacts = List.of();
        if (engine != null && engine.getNotifyUserIds() != null) {
            try {
                contacts = objectMapper.readValue(engine.getNotifyUserIds(), new TypeReference<List<String>>() {});
            } catch (Exception ignored) {
                // no extra contacts
            }
        }
        pointsOfContact.alertTeam(instituteId, contacts, title, html, kind, engineId);
    }

    private static long num(Object o) {
        return o == null ? 0 : ((Number) o).longValue();
    }
}
