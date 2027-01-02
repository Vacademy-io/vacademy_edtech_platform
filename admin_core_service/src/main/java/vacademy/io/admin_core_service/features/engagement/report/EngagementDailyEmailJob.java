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
import vacademy.io.admin_core_service.features.engagement.service.EngagementApprovalDigestDao;
import vacademy.io.admin_core_service.features.engagement.service.EngagementAutomationSettings;
import vacademy.io.admin_core_service.features.engagement.service.EngagementPointsOfContact;
import vacademy.io.admin_core_service.features.institute.service.InstituteTimezoneService;

import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Stage 7, plan H3 / M7: at 09:00 in each institute's time zone, its admins and the people chosen on
 * its engines get the Action Center of the last 24 hours by email (and on the bell). Nothing is sent
 * on a day with no activity and nothing waiting. Per engine: only an engine that switched its daily email on
 * (Automations section) sends one, at the hour it chose, to the people it chose.
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class EngagementDailyEmailJob {

    private final EngagementActionCenterService actionCenter;
    private final EngagementMemberRepository memberRepository;
    private final EngagementEngineRepository engineRepository;
    private final EngagementApprovalDigestDao digestDao;
    private final EngagementPointsOfContact pointsOfContact;
    private final InstituteTimezoneService timezoneService;
    private final ObjectMapper objectMapper;

    /** Master switch for the platform. Each engine still has to switch its own daily email on. */
    @Value("${engagement.daily-email.enabled:true}")
    private boolean enabled;

    @Value("${engagement.approval-digest.default-host:dash.vacademy.io}")
    private String defaultHost;

    @org.springframework.beans.factory.annotation.Autowired
    private EngagementAutomationSettings automationSettings;

    @Scheduled(cron = "${engagement.daily-email.cron:0 15 * * * *}")
    @SchedulerLock(name = "EngagementDailyEmail", lockAtMostFor = "PT40M", lockAtLeastFor = "PT20M")
    public void run() {
        if (!enabled) return;
        Instant now = Instant.now();
        int sent = 0;
        for (String instituteId : memberRepository.institutesWithLiveEngines()) {
            try {
                int hour = now.atZone(timezoneService.getZone(instituteId)).getHour();
                for (EngagementEngine engine : EngagementAutomationSettings.withOn(
                        engineRepository.findByInstituteIdOrderByCreatedAtDesc(instituteId),
                        EngagementAutomationSettings.DAILY_EMAIL)) {
                    int wanted = EngagementAutomationSettings.setting(engine, EngagementAutomationSettings.DAILY_EMAIL)
                            .path("hour").asInt(9);
                    if (hour != wanted) continue;
                    if (sendFor(engine, now)) sent++;
                }
            } catch (Exception e) {
                log.warn("Daily engagement email failed for institute {}: {}", instituteId, e.getMessage());
            }
        }
        if (sent > 0) log.info("Daily engagement email: sent for {} engine(s)", sent);
    }

    /** This engine's day, to the people it chose. Nothing when it chose nobody or nothing happened. */
    boolean sendFor(EngagementEngine engine, Instant now) {
        List<String> to = automationSettings.recipients(engine, EngagementAutomationSettings.DAILY_EMAIL);
        if (to.isEmpty()) return false;
        String instituteId = engine.getInstituteId();
        EngagementActionCenter ac = actionCenter.buildForEngine(instituteId, engine.getId(), 1);
        String host = digestDao.adminPortalHost(instituteId);
        if (host == null || host.isBlank()) host = defaultHost;
        String url = (host.startsWith("http") ? host : "https://" + host).replaceAll("/+$", "")
                + "/engagement-engines/dashboard";
        EngagementDailyEmail.Mail mail = EngagementDailyEmail.build(engine.getName(), ac, url);
        if (mail == null) return false;
        pointsOfContact.alertUsers(instituteId, to, mail.title() + " (" + engine.getName() + ")", mail.html(),
                "ENGAGEMENT_DAILY_REPORT",
                engine.getId() + ":" + now.atZone(timezoneService.getZone(instituteId)).toLocalDate());
        return true;
    }
}
