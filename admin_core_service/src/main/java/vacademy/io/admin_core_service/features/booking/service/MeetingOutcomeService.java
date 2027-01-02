package vacademy.io.admin_core_service.features.booking.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vacademy.io.admin_core_service.features.audience.dto.CreateLeadFollowupRequest;
import vacademy.io.admin_core_service.features.audience.service.LeadFollowupService;
import vacademy.io.admin_core_service.features.audience.service.LeadStatusService;
import vacademy.io.admin_core_service.features.booking.entity.BookingInstance;
import vacademy.io.admin_core_service.features.booking.repository.BookingInstanceRepository;
import vacademy.io.admin_core_service.features.timeline.service.TimelineEventService;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.VacademyException;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * N2.1/N2.2: what happened at a demo, recorded by the person who held it, in one step. The booking's
 * status follows (held: COMPLETED, no-show, cancelled, or rescheduled to a new time), the lead's status
 * moves to the one they pick, the next step becomes a dated follow-up, and the lead's timeline gets a
 * MEETING entry (the same shape the AI assistant writes). Nothing is sent to the lead: the person handles
 * their own emails and calls.
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class MeetingOutcomeService {

    public static final Set<String> HAPPENED = Set.of("HELD", "NO_SHOW", "CANCELLED", "RESCHEDULED");
    public static final Set<String> RESULTS = Set.of("POSITIVE", "NEEDS_TIME", "WANTS_PROPOSAL",
            "NOT_INTERESTED", "NOT_DECISION_MAKER");

    private final BookingInstanceRepository bookingInstanceRepository;

    @Autowired @Lazy private LeadStatusService leadStatusService;
    @Autowired @Lazy private LeadFollowupService leadFollowupService;
    @Autowired @Lazy private TimelineEventService timelineEventService;
    @Autowired @Lazy private PublicBookingService publicBookingService;

    /**
     * @param happened  HELD | NO_SHOW | CANCELLED | RESCHEDULED
     * @param newStart  ISO start of the new time, for RESCHEDULED
     * @param result    for HELD: POSITIVE | NEEDS_TIME | WANTS_PROPOSAL | NOT_INTERESTED | NOT_DECISION_MAKER
     * @param statusId  the lead status to set (the institute's own), or null to leave it
     * @param nextStep  what happens next; required with a date unless the lead is not interested
     * @param nextDate  ISO date-time of the next step
     */
    public record Outcome(String happened, String newStart, String result, String reason, String statusId,
                          String nextStep, String nextDate, String note) {}

    /** What was done, for the screen. */
    public record Recorded(String bookingId, String bookingStatus, boolean statusChanged, String followupId) {}

    @Transactional
    public Recorded record(String bookingId, String instituteId, Outcome o, CustomUserDetails user) {
        BookingInstance b = bookingInstanceRepository.findById(bookingId)
                .filter(x -> instituteId.equals(x.getInstituteId()))
                .orElseThrow(() -> new VacademyException("Meeting not found"));
        if ("CANCELLED".equals(b.getStatus()) || "RESCHEDULED".equals(b.getStatus())) {
            throw new VacademyException("This meeting was already " + b.getStatus().toLowerCase(Locale.ROOT));
        }
        String happened = upper(o.happened());
        if (happened == null || !HAPPENED.contains(happened)) throw new VacademyException("Say whether the meeting happened");
        String result = "HELD".equals(happened) ? upper(o.result()) : null;
        if ("HELD".equals(happened) && (result == null || !RESULTS.contains(result))) {
            throw new VacademyException("Choose how the meeting went");
        }
        boolean closed = "NOT_INTERESTED".equals(result) || "CANCELLED".equals(happened);
        Instant next = parse(o.nextDate());
        if (!closed && !"RESCHEDULED".equals(happened) && (next == null || isBlank(o.nextStep()))) {
            throw new VacademyException("Set the next step and its date");
        }

        String bookingStatus;
        if ("RESCHEDULED".equals(happened)) {
            if (isBlank(o.newStart())) throw new VacademyException("Pick the new time");
            BookingInstance replacement = publicBookingService.rescheduleByStaff(b, o.newStart().trim(), user);
            bookingStatus = "RESCHEDULED";
            if (replacement != null) bookingId = replacement.getId();
        } else if ("CANCELLED".equals(happened)) {
            publicBookingService.cancelByStaff(b, isBlank(o.reason()) ? null : o.reason().trim());
            bookingStatus = "CANCELLED";
        } else {
            bookingStatus = "HELD".equals(happened) ? "COMPLETED" : "NO_SHOW";
            b.setStatus(bookingStatus);
            bookingInstanceRepository.save(b);
        }

        String leadId = b.getAudienceResponseId();
        boolean statusChanged = false;
        if (leadId != null && !isBlank(o.statusId())) {
            leadStatusService.changeLeadStatus(leadId, o.statusId(), user.getUserId(), "MANUAL");
            statusChanged = true;
        }

        String followupId = null;
        if (leadId != null && next != null && !isBlank(o.nextStep())) {
            CreateLeadFollowupRequest f = new CreateLeadFollowupRequest();
            f.setAudienceResponseId(leadId);
            f.setInstituteId(instituteId);
            f.setScheduleTime(Timestamp.from(next));
            f.setContent(o.nextStep().trim());
            f.setNextAction(o.nextStep().trim());
            var created = leadFollowupService.create(f, user, true);
            followupId = created != null ? created.getId() : null;
        }

        if (leadId != null) {
            Map<String, Object> meta = new LinkedHashMap<>();
            meta.put("booking_instance_id", b.getId());
            meta.put("outcome", "HELD".equals(happened) ? "HELD" : happened);
            if (result != null) meta.put("result", result);
            if (!isBlank(o.reason())) meta.put("reason", o.reason().trim());
            if (next != null) meta.put("next_date", next.toString());
            meta.put("via", "DEMO_OUTCOME");
            String title = switch (happened) {
                case "HELD" -> "Meeting held: " + label(result);
                case "NO_SHOW" -> "Meeting: no-show";
                case "CANCELLED" -> "Meeting cancelled";
                default -> "Meeting rescheduled";
            };
            StringBuilder desc = new StringBuilder();
            if (!isBlank(o.reason())) desc.append("Reason: ").append(o.reason().trim()).append(". ");
            if (!isBlank(o.note())) desc.append(o.note().trim()).append(" ");
            if (!isBlank(o.nextStep())) desc.append("Next step: ").append(o.nextStep().trim())
                    .append(next != null ? " (" + next + ")" : "").append(".");
            timelineEventService.logEvent("AUDIENCE_RESPONSE", leadId, "MEETING", "USER", user.getUserId(),
                    user.getFullName(), title, desc.toString().trim(), meta, b.getInviteeUserId());
        }
        log.info("Meeting {} outcome {} {} recorded by {}", b.getId(), happened, result, user.getUserId());
        return new Recorded(bookingId, bookingStatus, statusChanged, followupId);
    }

    static String label(String result) {
        if (result == null) return "";
        return switch (result) {
            case "POSITIVE" -> "positive";
            case "NEEDS_TIME" -> "needs time";
            case "WANTS_PROPOSAL" -> "wants a proposal";
            case "NOT_INTERESTED" -> "not interested";
            case "NOT_DECISION_MAKER" -> "not the decision-maker";
            default -> result.toLowerCase(Locale.ROOT);
        };
    }

    private static Instant parse(String iso) {
        if (isBlank(iso)) return null;
        try {
            return OffsetDateTime.parse(iso.trim()).toInstant();
        } catch (Exception e) {
            try {
                return Instant.parse(iso.trim());
            } catch (Exception e2) {
                throw new VacademyException("The date could not be read");
            }
        }
    }

    private static String upper(String s) {
        return s == null ? null : s.trim().toUpperCase(Locale.ROOT);
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}
