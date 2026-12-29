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
import vacademy.io.admin_core_service.features.engagement.service.EngagementPointsOfContact;
import vacademy.io.admin_core_service.features.institute.service.InstituteTimezoneService;

import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Stage 7, plan H3 / M7: at 09:00 in each institute's time zone, its admins and the people chosen on
 * its engines get the Action Center of the last 24 hours by email (and on the bell). Nothing is sent
 * on a day with no activity and nothing waiting. OFF unless engagement.daily-email.enabled=true: who gets it
 * must become an engagement setting before it is switched on.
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

    @Value("${engagement.daily-email.enabled:false}")
    private boolean enabled;

    @Value("${engagement.daily-email.hour:9}")
    private int hour;

    @Value("${engagement.approval-digest.default-host:dash.vacademy.io}")
    private String defaultHost;

    @Scheduled(cron = "${engagement.daily-email.cron:0 15 * * * *}")
    @SchedulerLock(name = "EngagementDailyEmail", lockAtMostFor = "PT40M", lockAtLeastFor = "PT20M")
    public void run() {
        if (!enabled) return;
        Instant now = Instant.now();
        int sent = 0;
        for (String instituteId : memberRepository.institutesWithLiveEngines()) {
            try {
                if (now.atZone(timezoneService.getZone(instituteId)).getHour() != hour) continue;
                if (sendFor(instituteId, now)) sent++;
            } catch (Exception e) {
                log.warn("Daily engagement email failed for institute {}: {}", instituteId, e.getMessage());
            }
        }
        if (sent > 0) log.info("Daily engagement email: sent for {} institute(s)", sent);
    }

    boolean sendFor(String instituteId, Instant now) {
        EngagementActionCenter ac = actionCenter.build(instituteId, 1, true);
        String host = digestDao.adminPortalHost(instituteId);
        if (host == null || host.isBlank()) host = defaultHost;
        String url = (host.startsWith("http") ? host : "https://" + host).replaceAll("/+$", "")
                + "/engagement-engines/dashboard";
        EngagementDailyEmail.Mail mail = EngagementDailyEmail.build(null, ac, url);
        if (mail == null) return false;
        Set<String> contacts = new LinkedHashSet<>();
        for (EngagementEngine e : engineRepository.findByInstituteIdOrderByCreatedAtDesc(instituteId)) {
            if ("ARCHIVED".equals(e.getStatus()) || "DRAFT".equals(e.getStatus())) continue;
            try {
                contacts.addAll(objectMapper.readValue(e.getNotifyUserIds() == null ? "[]" : e.getNotifyUserIds(),
                        new TypeReference<List<String>>() {}));
            } catch (Exception ignored) {
                // an engine with unreadable contacts adds nobody
            }
        }
        pointsOfContact.alertTeam(instituteId, contacts, mail.title(), mail.html(), "ENGAGEMENT_DAILY_REPORT",
                instituteId + ":" + now.atZone(timezoneService.getZone(instituteId)).toLocalDate());
        return true;
    }
}
