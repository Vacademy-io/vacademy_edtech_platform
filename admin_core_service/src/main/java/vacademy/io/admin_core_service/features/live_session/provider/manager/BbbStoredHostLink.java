package vacademy.io.admin_core_service.features.live_session.provider.manager;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.admin_core_service.features.live_session.entity.LiveSession;
import vacademy.io.admin_core_service.features.live_session.entity.SessionSchedule;
import vacademy.io.admin_core_service.features.live_session.repository.LiveSessionRepository;
import vacademy.io.admin_core_service.features.live_session.repository.SessionScheduleRepository;
import vacademy.io.admin_core_service.features.live_session.util.SharedClassRoom;
import vacademy.io.common.institute.entity.Institute;

/**
 * The generic moderator link saved when a Vacademy Meet room is created
 * ({@code session_schedules.provider_host_url}) has none of the {@link BbbHostView} rules: whoever
 * opens it joins as host and sees every student. No screen opens it for these classes (hosts join
 * through {@code /meeting/join}), so it is left out of staff responses for a class that hides
 * anything from its host. Other providers, and classes that hide nothing, keep their link.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BbbStoredHostLink {

    private final LiveSessionRepository liveSessionRepository;
    private final InstituteRepository instituteRepository;
    private final SessionScheduleRepository scheduleRepository;

    /** The check for one class's dates; loads the class and its institute at most once. */
    public ForSession forSession(String sessionId) {
        return new ForSession(sessionId);
    }

    /**
     * For one date by id: {@code hostUrl}, or null when it is the Meet link of a class that hides
     * students from its host. The date's own link type decides (else its class's);
     * {@code linkTypeOverride}, when given, is used instead (the provider that just answered).
     */
    public String visibleOrNullForSchedule(String hostUrl, String scheduleId, String linkTypeOverride) {
        if (hostUrl == null || hostUrl.isBlank() || scheduleId == null) {
            return hostUrl;
        }
        SessionSchedule schedule;
        try {
            schedule = loadSchedule(scheduleId);
        } catch (Exception e) {
            log.warn("[BBB] host link check: date {} not read: {}", scheduleId, e.getMessage());
            return hostUrl;
        }
        if (schedule == null) {
            return hostUrl;
        }
        String linkType = linkTypeOverride != null ? linkTypeOverride : schedule.getLinkType();
        return forSession(schedule.getSessionId()).visibleOrNull(hostUrl, linkType);
    }

    /** Loads the date (null when missing). */
    SessionSchedule loadSchedule(String scheduleId) {
        return scheduleRepository.findById(scheduleId).orElse(null);
    }

    /** Loads the class (null when missing). */
    LiveSession loadSession(String sessionId) {
        return liveSessionRepository.findById(sessionId).orElse(null);
    }

    /** The institute's setting JSON (null when missing). */
    String loadInstituteSetting(String instituteId) {
        return instituteId == null ? null
                : instituteRepository.findById(instituteId).map(Institute::getSetting).orElse(null);
    }

    public final class ForSession {
        private final String sessionId;
        private boolean sessionLoaded;
        private LiveSession session;
        private Boolean hides;

        private ForSession(String sessionId) {
            this.sessionId = sessionId;
        }

        /** {@code hostUrl}, or null when it is the Vacademy Meet link of a class that hides students from its host. */
        public String visibleOrNull(String hostUrl, String scheduleLinkType) {
            if (hostUrl == null || hostUrl.isBlank() || sessionId == null) {
                return hostUrl;
            }
            // "UNKNOWN" is the placeholder of a date created before its link existed: no type of its own.
            if ("UNKNOWN".equalsIgnoreCase(scheduleLinkType == null ? null : scheduleLinkType.trim())) {
                scheduleLinkType = null;
            }
            // A date with its own non-Meet type (Zoom, Zoho, ...) needs no lookup.
            if (scheduleLinkType != null && !scheduleLinkType.isBlank()
                    && !SharedClassRoom.isBbb(scheduleLinkType, null)) {
                return hostUrl;
            }
            LiveSession liveSession = session();
            if (liveSession == null || !SharedClassRoom.isBbb(scheduleLinkType, liveSession.getLinkType())) {
                return hostUrl;
            }
            return hides(liveSession) ? null : hostUrl;
        }

        private LiveSession session() {
            if (!sessionLoaded) {
                sessionLoaded = true;
                try {
                    session = loadSession(sessionId);
                } catch (Exception e) {
                    log.warn("[BBB] host link check: class {} not read: {}", sessionId, e.getMessage());
                }
            }
            return session;
        }

        private boolean hides(LiveSession liveSession) {
            if (hides == null) {
                try {
                    hides = BbbHostView.resolveStored(liveSession.getBbbConfigJson(),
                            loadInstituteSetting(liveSession.getInstituteId())).hidesAnything();
                } catch (Exception e) {
                    // No screen uses this link for a Meet class, so leaving it out is the safe side.
                    log.warn("[BBB] host link check: setting of class {} not read: {}", sessionId, e.getMessage());
                    hides = true;
                }
            }
            return hides;
        }
    }
}
