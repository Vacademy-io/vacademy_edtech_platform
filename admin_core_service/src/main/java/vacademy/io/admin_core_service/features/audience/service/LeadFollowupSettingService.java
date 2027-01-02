package vacademy.io.admin_core_service.features.audience.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;

/**
 * The follow-up behaviour switches an institute sets in Lead settings →
 * Follow-up fields:
 *
 * <pre>
 * institute.setting → setting → LEAD_SETTING → data → followUpFields → {
 *     allowEditing: false, ...
 * }
 * </pre>
 *
 * Off unless the institute turned it on, and off means the old behaviour. Not
 * cached: it is read only when someone edits a follow-up, and a switch flipped
 * in Settings has to take effect on the next save, on every pod.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LeadFollowupSettingService {

    private final InstituteRepository instituteRepository;
    private final ObjectMapper objectMapper;

    /** May a closed follow-up's note, closing note and interest level be edited? */
    public boolean allowEditing(String instituteId) {
        return flag(instituteId, "allowEditing");
    }

    /**
     * Does a follow-up's interest level also set the lead's own interest level (tier)?
     * Applies when a follow-up is created with one, and when the lead's latest
     * follow-up has it edited.
     */
    public boolean syncInterestToLead(String instituteId) {
        return flag(instituteId, "syncInterestToLead");
    }

    /**
     * Is a follow-up overdue by DATE rather than time? On: one due today counts as Today
     * all day and turns overdue only once its date has passed. Off: overdue the moment
     * its time passes, as before.
     */
    public boolean overdueByDate(String instituteId) {
        return flag(instituteId, "overdueByDate");
    }

    /**
     * Does logging a follow-up close the enquiry's other open follow-ups? On: the newer one
     * replaces them, so they stop showing as due in the reminders. Off: they stay open until
     * someone marks each one done, as before.
     */
    public boolean replaceEarlierFollowUps(String instituteId) {
        return flag(instituteId, "replaceEarlierFollowUps");
    }

    /**
     * Are reminders dropped for people who are lost or converted overall, even when this
     * enquiry still sits on another stage? Off: only the enquiry's own status counts, as before.
     */
    public boolean hideRemindersForClosedPeople(String instituteId) {
        return flag(instituteId, "hideRemindersForClosedPeople");
    }

    /**
     * Do reminders follow the lead's current counsellor? On: a user is reminded about open
     * follow-ups on leads assigned to them, plus the ones they scheduled on unassigned leads.
     * Off: about the follow-ups they scheduled themselves, as before.
     */
    public boolean remindAssignedCounsellor(String instituteId) {
        return flag(instituteId, "remindAssignedCounsellor");
    }

    /**
     * When a person converts, are their other enquiries in the institute closed with them (open
     * follow-ups closed, live enquiries moved to Converted)? Unlike the switches above this one
     * is ON unless the institute turned it off:
     *
     * <pre>
     * institute.setting → setting → LEAD_SETTING → data → closeOtherEnquiriesOnConversion: false
     * </pre>
     */
    public boolean closeOtherEnquiriesOnConversion(String instituteId) {
        if (instituteId == null || instituteId.isBlank()) return false;
        try {
            String settingJson = instituteRepository.findById(instituteId)
                    .map(i -> i.getSetting())
                    .orElse(null);
            if (settingJson == null || settingJson.isBlank()) return true;
            JsonNode value = objectMapper.readTree(settingJson)
                    .path("setting").path("LEAD_SETTING").path("data").path(CLOSE_ON_CONVERSION);
            return !value.isBoolean() || value.asBoolean();
        } catch (Exception e) {
            log.warn("Failed to read {} for institute {}, it stays on: {}",
                    CLOSE_ON_CONVERSION, instituteId, e.getMessage());
            return true;
        }
    }

    static final String CLOSE_ON_CONVERSION = "closeOtherEnquiriesOnConversion";

    private boolean flag(String instituteId, String name) {
        if (instituteId == null || instituteId.isBlank()) return false;
        try {
            String settingJson = instituteRepository.findById(instituteId)
                    .map(i -> i.getSetting())
                    .orElse(null);
            if (settingJson == null || settingJson.isBlank()) return false;
            JsonNode fields = objectMapper.readTree(settingJson)
                    .path("setting").path("LEAD_SETTING").path("data").path("followUpFields");
            return fields.path(name).asBoolean(false);
        } catch (Exception e) {
            log.warn("Failed to read follow-up settings for institute {} — {} stays off: {}",
                    instituteId, name, e.getMessage());
            return false;
        }
    }
}
