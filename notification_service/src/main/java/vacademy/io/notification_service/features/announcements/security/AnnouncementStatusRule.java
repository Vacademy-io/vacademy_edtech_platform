package vacademy.io.notification_service.features.announcements.security;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.notification_service.features.announcements.dto.CreateAnnouncementRequest;
import vacademy.io.notification_service.features.announcements.dto.InstituteAnnouncementSettingsResponse;
import vacademy.io.notification_service.features.announcements.entity.Announcement;
import vacademy.io.notification_service.features.announcements.enums.AnnouncementStatus;
import vacademy.io.notification_service.features.announcements.enums.ScheduleType;
import vacademy.io.notification_service.features.announcements.repository.AnnouncementRepository;
import vacademy.io.notification_service.features.announcements.repository.RecipientMessageRepository;
import vacademy.io.notification_service.features.announcements.service.InstituteAnnouncementSettingsService;

import java.util.function.Function;

import static vacademy.io.notification_service.config.OpenStaffAddresses.logId;

/**
 * What staff who are not an ADMIN of the institute may do to the status of an announcement. An
 * ADMIN may do everything below; approving and rejecting are for an ADMIN anyway
 * ({@link AnnouncementAccessGuard#requireAdminForAnnouncement}).
 *
 * <ul>
 *   <li>{@code PUT /{id}/status}: switch it off (INACTIVE, EXPIRED), and switch it on again
 *       (INACTIVE to ACTIVE) if it was delivered. The status is the only record that an
 *       announcement awaits approval or was rejected, so one with such a status stays as it is.</li>
 *   <li>{@code POST /{id}/deliver}: send one that is scheduled or was delivered before.</li>
 *   <li>{@code PUT /{id}}: edit one that awaits approval.</li>
 * </ul>
 * The last two have no limit in an institute that does not ask for approval of what these staff
 * announce. An announcement was delivered if it has recipient messages: only a delivery makes them.
 *
 * <p>{@code announcement.status.mode} (env ANNOUNCEMENT_STATUS_MODE), read at startup: {@code off}
 * checks nothing, {@code log} (default) writes a line for any other request, {@code enforce} writes
 * the line and answers 403 before anything is stored. Any other value is {@code log}. The line is
 * {@code ANNOUNCEMENT_STATUS_WOULD_REFUSE user= institute= announcement= from= to= mode=}, where
 * {@code to} is the status after the request; a scheduled announcement that is edited and stays
 * scheduled has {@code from=SCHEDULED to=SCHEDULED}. With {@code log}, a check that fails writes
 * {@code ANNOUNCEMENT_STATUS_NOT_CHECKED} and the request goes on.
 */
@Slf4j
@Component
public class AnnouncementStatusRule {

    public static final String PROPERTY = "announcement.status.mode";

    private final AnnouncementRuleMode mode;
    private final AnnouncementAccessGuard accessGuard;
    private final AnnouncementRepository announcementRepository;
    private final RecipientMessageRepository recipientMessageRepository;
    private final InstituteAnnouncementSettingsService settingsService;

    public AnnouncementStatusRule(@Value("${announcement.status.mode:log}") String mode,
                                  AnnouncementAccessGuard accessGuard,
                                  AnnouncementRepository announcementRepository,
                                  RecipientMessageRepository recipientMessageRepository,
                                  InstituteAnnouncementSettingsService settingsService) {
        this.mode = AnnouncementRuleMode.parse(mode);
        this.accessGuard = accessGuard;
        this.announcementRepository = announcementRepository;
        this.recipientMessageRepository = recipientMessageRepository;
        this.settingsService = settingsService;
        log.info("Status of an announcement, staff who are not an ADMIN: {}={}.", PROPERTY, this.mode.word());
    }

    /** Before {@code PUT /{id}/status} stores the status {@code to}. */
    public void checkStatusChange(CustomUserDetails user, String clientId, String announcementId, AnnouncementStatus to) {
        check(user, clientId, announcementId, announcement -> to, announcement -> staffMaySet(announcement, to));
    }

    /** Before {@code POST /{id}/deliver}, which sends the announcement and makes it ACTIVE. */
    public void checkDelivery(CustomUserDetails user, String clientId, String announcementId) {
        check(user, clientId, announcementId, announcement -> AnnouncementStatus.ACTIVE, this::staffMayDeliver);
    }

    /** Before {@code PUT /{id}} stores the edited announcement and its schedule. */
    public void checkEdit(CustomUserDetails user, String clientId, String announcementId,
                          CreateAnnouncementRequest request) {
        check(user, clientId, announcementId, announcement -> statusAfterEdit(announcement, request),
                this::staffMayEdit);
    }

    private boolean staffMaySet(Announcement announcement, AnnouncementStatus to) {
        AnnouncementStatus from = announcement.getStatus();
        if (from == to) {
            return true;
        }
        return switch (from) {
            case PENDING_APPROVAL, REJECTED -> false;
            case INACTIVE -> to == AnnouncementStatus.EXPIRED
                    || (to == AnnouncementStatus.ACTIVE && wasDelivered(announcement));
            default -> to == AnnouncementStatus.INACTIVE || to == AnnouncementStatus.EXPIRED;
        };
    }

    private boolean staffMayDeliver(Announcement announcement) {
        return switch (announcement.getStatus()) {
            // Nothing is sent for the last three (AnnouncementProcessingService).
            case SCHEDULED, PENDING_APPROVAL, REJECTED, ACTIVE -> true;
            default -> !approvalAskedFor(announcement) || wasDelivered(announcement);
        };
    }

    /** An edit is stored for these three only (AnnouncementService#updateAnnouncement). */
    private boolean staffMayEdit(Announcement announcement) {
        return switch (announcement.getStatus()) {
            case SCHEDULED, DRAFT -> !approvalAskedFor(announcement);
            default -> true;
        };
    }

    private static AnnouncementStatus statusAfterEdit(Announcement announcement, CreateAnnouncementRequest request) {
        if (request.getScheduling() == null) {
            return announcement.getStatus();
        }
        return request.getScheduling().getScheduleType() == ScheduleType.IMMEDIATE
                ? AnnouncementStatus.ACTIVE : AnnouncementStatus.SCHEDULED;
    }

    private boolean wasDelivered(Announcement announcement) {
        return recipientMessageRepository.existsByAnnouncementId(announcement.getId());
    }

    /** The setting that makes a new announcement of these staff await approval. */
    private boolean approvalAskedFor(Announcement announcement) {
        InstituteAnnouncementSettingsResponse settings =
                settingsService.getSettingsByInstituteId(announcement.getInstituteId());
        return settings != null && settings.getSettings() != null && settings.getSettings().getGeneral() != null
                && Boolean.TRUE.equals(settings.getSettings().getGeneral().getAnnouncementApprovalRequired());
    }

    private void check(CustomUserDetails user, String clientId, String announcementId,
                       Function<Announcement, AnnouncementStatus> after, Function<Announcement, Boolean> staffMay) {
        if (mode == AnnouncementRuleMode.OFF) {
            return;
        }
        try {
            Announcement announcement = announcementRepository.findById(announcementId).orElseThrow();
            if (accessGuard.isAdmin(user, clientId, announcement.getInstituteId()) || staffMay.apply(announcement)) {
                return;
            }
            log.warn("ANNOUNCEMENT_STATUS_WOULD_REFUSE user={} institute={} announcement={} from={} to={} mode={}",
                    logId(user.getUserId()), logId(announcement.getInstituteId()), logId(announcement.getId()),
                    announcement.getStatus(), after.apply(announcement), mode.word());
            if (mode == AnnouncementRuleMode.ENFORCE) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "ADMIN_REQUIRED");
            }
        } catch (RuntimeException e) {
            if (mode == AnnouncementRuleMode.ENFORCE) {
                throw e;
            }
            log.warn("ANNOUNCEMENT_STATUS_NOT_CHECKED announcement={} error={} mode={}",
                    logId(announcementId), e.getClass().getSimpleName(), mode.word());
        }
    }
}
