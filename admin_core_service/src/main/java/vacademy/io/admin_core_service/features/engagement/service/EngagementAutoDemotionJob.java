package vacademy.io.admin_core_service.features.engagement.service;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import vacademy.io.admin_core_service.features.engagement.entity.EngagementEngine;
import vacademy.io.admin_core_service.features.engagement.repository.EngagementEngineRepository;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * C5: Autopilot steps down by itself when people push back. An engine sending on its own whose last 24
 * hours show many opt-outs or complaints against what it sent (at least {@code minSends} sends and
 * {@code maxBadPct}% of them answered with a STOP, an opt-out or a complaint) has its automatic sending
 * switched off, the engine's existing kill switch: every message becomes a draft a person approves. The
 * institute's contacts are told why, and a person turns Autopilot back on when the brief is fixed.
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class EngagementAutoDemotionJob {

    private final EngagementEngineRepository engineRepository;
    private final EngagementPointsOfContact pointsOfContact;

    @PersistenceContext
    private EntityManager em;

    @Value("${engagement.autopilot.demote.min-sends:20}")
    private int minSends = 20;

    @Value("${engagement.autopilot.demote.max-bad-pct:5}")
    private double maxBadPct = 5;

    static final Duration WINDOW = Duration.ofHours(24);

    /** One engine's last day: messages it sent on its own, opt-outs and complaints that came back. */
    record Day(String engineId, long sends, long optOuts, long complaints) {
        long bad() {
            return optOuts + complaints;
        }
    }

    /** Whether this day calls for stepping down. */
    static boolean tooMuchPushback(Day d, int minSends, double maxBadPct) {
        return d.sends() >= minSends && d.bad() * 100.0 >= maxBadPct * d.sends();
    }

    @Scheduled(cron = "${engagement.autopilot.demote.cron:0 20 * * * *}")
    @SchedulerLock(name = "EngagementAutoDemotion", lockAtMostFor = "PT10M", lockAtLeastFor = "PT1M")
    public void run() {
        Instant since = Instant.now().minus(WINDOW);
        List<Day> days;
        try {
            days = lastDay(since);
        } catch (Exception e) {
            log.warn("Autopilot step-down check failed: {}", e.getMessage());
            return;
        }
        for (Day d : days) {
            if (!tooMuchPushback(d, minSends, maxBadPct)) continue;
            try {
                demote(d);
            } catch (Exception e) {
                log.warn("Autopilot step-down of engine {} failed: {}", d.engineId(), e.getMessage());
            }
        }
    }

    void demote(Day d) {
        EngagementEngine engine = engineRepository.findById(d.engineId()).orElse(null);
        if (engine == null || Boolean.TRUE.equals(engine.getAutoSendKilled()) || engine.isSystemManaged()) return;
        // A supervised engine sends nothing on its own: a person approved each message, so there is
        // nothing to step down from.
        if (!sendsOnItsOwn(engine.getChannels())) return;
        engine.setAutoSendKilled(true);
        engineRepository.save(engine);
        long pct = Math.round(d.bad() * 100.0 / Math.max(d.sends(), 1));
        String why = d.optOuts() + " opt-out(s) and " + d.complaints() + " complaint(s) against " + d.sends()
                + " messages sent automatically in the last 24 hours (" + pct + "%).";
        log.warn("Engine {}: Autopilot stepped down: {}", engine.getId(), why);
        pointsOfContact.alert(engine.getInstituteId(), null,
                "Autopilot paused on \"" + engine.getName() + "\"",
                "<p>Automatic sending on <b>" + EngagementPointsOfContact.esc(engine.getName()) + "</b> was paused: "
                        + EngagementPointsOfContact.esc(why) + "</p>"
                        + "<p>New messages now wait in the inbox for a person to approve. Check what the engine "
                        + "sent and its brief, then turn automatic sending back on from the engine page.</p>",
                "ENGINE_AUTOPILOT_PAUSED", engine.getId());
    }

    /** Whether any enabled channel of this engine sends without a person approving it. */
    static boolean sendsOnItsOwn(String channelsJson) {
        try {
            JsonNode channels = JSON.readTree(channelsJson == null ? "{}" : channelsJson);
            var it = channels.fields();
            while (it.hasNext()) {
                JsonNode cfg = it.next().getValue();
                if (cfg.path("enabled").asBoolean(false) && cfg.path("auto").asBoolean(false)) return true;
            }
        } catch (Exception ignored) {
            // unreadable settings: treat as supervised
        }
        return false;
    }

    private static final ObjectMapper JSON = new ObjectMapper();

    /** Per engine that sends on its own: its last day's automatic sends, opt-outs and complaints. */
    List<Day> lastDay(Instant since) {
        List<?> rows = em.createNativeQuery("""
                SELECT e.id,
                       (SELECT count(*) FROM engagement_action a
                         WHERE a.engine_id = e.id AND a.created_at >= :created
                           AND a.kind = 'SEND' AND a.status = 'SENT' AND a.dispatched_at >= :since),
                       (SELECT count(*) FROM engagement_member m
                         WHERE m.engine_id = e.id AND m.status = 'OPTED_OUT' AND m.updated_at >= :since
                           AND EXISTS (SELECT 1 FROM engagement_action s
                                        WHERE s.member_id = m.id AND s.kind = 'SEND' AND s.status = 'SENT'
                                          AND s.dispatched_at >= :created)),
                       (SELECT count(*) FROM engagement_action r
                         WHERE r.engine_id = e.id AND r.kind = 'REPLY' AND r.created_at >= :since
                           AND r.variables_json ->> '_label' IN ('complaint', 'refund_or_legal'))
                FROM engagement_engine e
                WHERE e.status = 'ACTIVE' AND e.auto_send_killed = false
                  AND COALESCE(e.created_by, '') <> 'SYSTEM_AI_CALL'
                """)
                .setParameter("since", since)
                // A send goes out at most a week after it was decided: this bound lets the engine/created index work.
                .setParameter("created", since.minus(Duration.ofDays(8)))
                .getResultList();
        return rows.stream().map(o -> {
            Object[] r = (Object[]) o;
            return new Day((String) r[0], ((Number) r[1]).longValue(), ((Number) r[2]).longValue(),
                    ((Number) r[3]).longValue());
        }).toList();
    }
}
