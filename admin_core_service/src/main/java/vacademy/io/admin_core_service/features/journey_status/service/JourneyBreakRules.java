package vacademy.io.admin_core_service.features.journey_status.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import vacademy.io.admin_core_service.features.enrolment_break.entity.EnrolmentBreak;
import vacademy.io.admin_core_service.features.enrolment_break.service.EnrolmentBreakService;
import vacademy.io.admin_core_service.features.enrolment_break.service.EnrolmentBreakSettings;

import java.util.List;

/**
 * Enforces "What each status keeps" (JourneyStatusRules) through Breaks and holds. Called by
 * {@link JourneyStatusService#apply} after every status change, inside the same transaction.
 *
 * <ul>
 *   <li>Only breaks marked JOURNEY_STATUS are ever changed or ended here; a break staff created is
 *       never touched. While a staff break covers the batch, the rules add nothing (the staff
 *       break's own settings apply) and the result says so.</li>
 *   <li>A journey break that already does what the new status asks is kept; otherwise it is ended
 *       (a pause resumes with the institute's default resume choice) and the new one starts today,
 *       open ended, until the status changes again.</li>
 *   <li>Breaks and holds switched off for the institute: the status still changes, nothing new is
 *       created (the result is BREAKS_OFF, shown as a hint), but a journey break left from before
 *       is still ended when the new status needs none, so nobody stays stuck on one.</li>
 *   <li>The rules not set (no status_rules saved): nothing happens at all.</li>
 * </ul>
 * Journey breaks never move the status themselves (EnrolmentBreakService skips the pause hooks
 * for them), so there is no loop. Nothing here sends a message.
 */
@Slf4j
@Service
public class JourneyBreakRules {

    public enum Outcome { NOT_SET, NOTHING, KEPT, CREATED, ENDED, STAFF_BREAK, BREAKS_OFF, SKIPPED }

    @Autowired private EnrolmentBreakService breakService;
    @Autowired private EnrolmentBreakSettings breakSettings;

    public Outcome reconcile(String instituteId, JourneyStatusConfig cfg, String userId, String packageSessionId,
                             String toKey, String actorId) {
        JourneyStatusRules.Rule rule = cfg.ruleFor(toKey);
        if (rule == null || packageSessionId == null) return Outcome.NOT_SET;
        JourneyStatusRules.Effect want = JourneyStatusRules.effect(rule);
        String label = cfg.labelOf(toKey);
        EnrolmentBreakService.JourneySpec spec = want.none() ? null : new EnrolmentBreakService.JourneySpec(
                want.kind(), want.stopClassReminders(), want.stopFeeReminders(), want.removeAccess(),
                want.materials(), want.recordings(), "Journey status: " + label);

        List<EnrolmentBreak> live = breakService.liveBreaksFor(instituteId, userId, packageSessionId);
        boolean ended = false, kept = false, staff = false;
        for (EnrolmentBreak b : live) {
            if (!b.isJourneyOwned()) {
                staff = true;
                continue;
            }
            if (!packageSessionId.equals(b.getPackageSessionId())) continue;
            if (spec != null && !kept && EnrolmentBreakService.matches(b, spec)) {
                kept = true;
                continue;
            }
            breakService.endForJourney(b, "Journey status changed to " + label);
            ended = true;
        }
        if (spec == null) return ended ? Outcome.ENDED : Outcome.NOTHING;
        if (kept) return Outcome.KEPT;
        if (staff) return Outcome.STAFF_BREAK;
        if (!breakSettings.isEnabled(instituteId)) return Outcome.BREAKS_OFF;
        String[] why = new String[1];
        EnrolmentBreak created = breakService.createForJourney(instituteId, userId, packageSessionId, spec, actorId, why);
        if (created == null) {
            log.info("[journey-status] rule for '{}' not applied to {}|{}: {}", toKey, userId, packageSessionId, why[0]);
            return Outcome.SKIPPED;
        }
        return Outcome.CREATED;
    }
}
