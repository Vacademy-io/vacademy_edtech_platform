package vacademy.io.admin_core_service.features.audience.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.audience.entity.AudienceResponse;
import vacademy.io.admin_core_service.features.common.entity.CustomFieldValues;
import vacademy.io.admin_core_service.features.common.entity.CustomFields;
import vacademy.io.admin_core_service.features.common.repository.CustomFieldRepository;
import vacademy.io.admin_core_service.features.common.repository.CustomFieldValuesRepository;
import vacademy.io.admin_core_service.features.timeline.enums.LeadJourneyActionType;
import vacademy.io.admin_core_service.features.timeline.service.TimelineEventService;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Someone already in a lead list filled its form again, with other answers. No new lead row is
 * made for them, so their new answers would be lost. This puts them on the lead they have, and
 * writes what each answer was before in the lead's journey.
 *
 * <p>A name, phone or email that differs is written in the journey but not put on the lead: the
 * form is public, and these are how staff reach the person and how repeats are matched. An empty
 * one is filled in. An answer left empty this time never clears the earlier one.
 *
 * <p>Acts only for institutes with {@code dedup.repeatLead.reattempt.updateAnswers} on.
 */
@Service
@RequiredArgsConstructor
public class RepeatEnquiryAnswersService {

    private static final String SOURCE_TYPE = "AUDIENCE_RESPONSE";

    private final CustomFieldValuesRepository valuesRepository;
    private final CustomFieldRepository fieldRepository;
    private final TimelineEventService timelineEventService;

    /** In its own transaction: if this fails, the caller's enquiry is still accepted. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void apply(AudienceResponse lead, Map<String, String> answersByFieldId, String sourceType) {
        Map<String, CustomFields> fields = new HashMap<>();
        fieldRepository.findAllById(answersByFieldId.keySet()).forEach(f -> fields.put(f.getId(), f));
        Map<String, List<CustomFieldValues>> saved = valuesRepository
                .findBySourceTypeAndSourceId(SOURCE_TYPE, lead.getId()).stream()
                .collect(Collectors.groupingBy(CustomFieldValues::getCustomFieldId));

        List<CustomFieldValues> toSave = new ArrayList<>();
        List<Map<String, Object>> changes = new ArrayList<>();
        answersByFieldId.forEach((fieldId, answer) -> {
            CustomFields field = fields.get(fieldId);
            if (field == null || !StringUtils.hasText(answer)) return;
            // A field can hold more than one row; readers show the last, so all of them follow.
            List<CustomFieldValues> rows = saved.getOrDefault(fieldId, List.of());
            String before = rows.isEmpty() ? null : rows.get(rows.size() - 1).getValue();
            boolean empty = !StringUtils.hasText(before);
            if (!empty && same(field, before, answer)) return;

            boolean keepBefore = !empty && isContact(field);
            if (!keepBefore) {
                if (rows.isEmpty()) {
                    toSave.add(CustomFieldValues.builder().sourceType(SOURCE_TYPE).sourceId(lead.getId())
                            .customFieldId(fieldId).value(answer).build());
                } else {
                    rows.forEach(row -> row.setValue(answer));
                    toSave.addAll(rows);
                }
            }
            Map<String, Object> change = new LinkedHashMap<>();
            change.put("field_id", fieldId);
            change.put("field", field.getFieldName());
            change.put("before", empty ? "" : before);
            change.put("now", answer);
            change.put("applied", !keepBefore);
            changes.add(change);
        });
        if (changes.isEmpty()) return;
        if (!toSave.isEmpty()) valuesRepository.saveAll(toSave);

        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("response_id", lead.getId());
        metadata.put("source_type", sourceType == null ? "" : sourceType);
        metadata.put("changes", changes);
        timelineEventService.logJourneyEvent(SOURCE_TYPE, lead.getId(), LeadJourneyActionType.ANSWERS_UPDATED,
                "SYSTEM", null, "Lead form", "New answers on a repeat enquiry",
                changes.stream().map(RepeatEnquiryAnswersService::line).collect(Collectors.joining("\n")),
                metadata, lead.getUserId() != null ? lead.getUserId() : lead.getStudentUserId());
    }

    private static String line(Map<String, Object> change) {
        String field = change.get("field") + ": ";
        if (Boolean.FALSE.equals(change.get("applied"))) {
            return field + change.get("now") + " given this time, " + change.get("before") + " kept";
        }
        return "".equals(change.get("before")) ? field + change.get("now")
                : field + change.get("before") + " → " + change.get("now");
    }

    private static boolean same(CustomFields field, String a, String b) {
        if (isType(field, "PHONE")) return lastTenDigits(a).equals(lastTenDigits(b));
        return isContact(field) ? a.trim().equalsIgnoreCase(b.trim()) : a.trim().equals(b.trim());
    }

    /** Field keys are the default ones, for some institutes followed by "_inst_" and their id. */
    private static boolean isContact(CustomFields field) {
        if (isType(field, "PHONE") || isType(field, "EMAIL")) return true;
        String key = field.getFieldKey() == null ? "" : field.getFieldKey().toLowerCase().split("_inst_")[0];
        return switch (key) {
            case "full_name", "name", "first_name", "last_name", "email", "phone", "phone_number", "mobile",
                    "mobile_number" -> true;
            default -> false;
        };
    }

    private static boolean isType(CustomFields field, String type) {
        return type.equalsIgnoreCase(field.getFieldType());
    }

    private static String lastTenDigits(String phone) {
        String digits = phone.replaceAll("\\D", "");
        return digits.length() > 10 ? digits.substring(digits.length() - 10) : digits;
    }
}
