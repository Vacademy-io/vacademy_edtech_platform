package vacademy.io.admin_core_service.features.name_split;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.common.dto.request.CustomFieldValueDto;
import vacademy.io.admin_core_service.features.common.entity.CustomFields;
import vacademy.io.admin_core_service.features.common.repository.CustomFieldRepository;
import vacademy.io.admin_core_service.features.common.service.CustomFieldValueService;
import vacademy.io.common.auth.dto.UserDTO;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * One place that knows a person's first and last name.
 *
 * <ul>
 *   <li>{@link #resolve} - first/last for a user, for eWay, emails, LMS sync and certificates.
 *       Uses the user's stored Last Name answer when the institute has split names on;
 *       otherwise splits the full name at its first space (what every caller did before).</li>
 *   <li>{@link #composeFromAnswers} / {@link #applyToUser} - with split names on, builds
 *       "First Last" from a form's First Name and Last Name answers, so the account name is
 *       right even when a client sent only the first name.</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PersonNameService {

    private static final Pattern UUID_LIKE = Pattern.compile(
            "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$");

    /*
     * Latest non-blank answer to the Last Name field for one user, whichever form it came
     * from - the account itself, an enrolment, or a lead form. UNION ALL keeps each branch
     * on its own index instead of an OR across columns.
     */
    private static final String LAST_NAME_SQL = """
            SELECT v.value FROM (
                SELECT cfv.value, cfv.updated_at FROM custom_field_values cfv
                 WHERE cfv.custom_field_id = :fieldId AND cfv.source_type = 'USER' AND cfv.source_id = :userId
                UNION ALL
                SELECT cfv.value, cfv.updated_at FROM custom_field_values cfv
                  JOIN student_session_institute_group_mapping m ON m.id = cfv.source_id
                 WHERE cfv.custom_field_id = :fieldId
                   AND cfv.source_type IN ('STUDENT_SESSION_INSTITUTE_GROUP_MAPPING', 'STUDENT_SESSION_MAPPING')
                   AND m.user_id = :userId
                UNION ALL
                SELECT cfv.value, cfv.updated_at FROM custom_field_values cfv
                  JOIN audience_response ar ON ar.id = cfv.source_id
                 WHERE cfv.custom_field_id = :fieldId AND cfv.source_type = 'AUDIENCE_RESPONSE'
                   AND ar.user_id = :userId
            ) v
            WHERE btrim(coalesce(v.value, '')) <> ''
              AND lower(btrim(v.value)) NOT IN ('n/a', 'na', '-', '.', 'none', 'null')
            ORDER BY v.updated_at DESC NULLS LAST
            LIMIT 1
            """;

    private final NameSplitSettingService nameSplitSettingService;
    private final CustomFieldRepository customFieldRepository;
    private final NamedParameterJdbcTemplate jdbc;
    private final CustomFieldValueService customFieldValueService;

    public boolean isSplitEnabled(String instituteId) {
        return nameSplitSettingService.getSetting(instituteId).isEnabled();
    }

    /**
     * First and last name of a user. Never throws: a lookup failure falls back to splitting
     * the full name.
     */
    public NameParts resolve(String userId, String instituteId, String fullName) {
        try {
            NameSplitSetting setting = nameSplitSettingService.getSetting(instituteId);
            if (setting.isEnabled() && StringUtils.hasText(userId)
                    && StringUtils.hasText(setting.getLastNameFieldId())) {
                List<String> found = jdbc.queryForList(LAST_NAME_SQL, new MapSqlParameterSource()
                        .addValue("fieldId", setting.getLastNameFieldId())
                        .addValue("userId", userId), String.class);
                if (!found.isEmpty()) {
                    return NameParts.withKnownLast(fullName, found.get(0));
                }
            }
        } catch (Exception e) {
            log.warn("Could not read the stored last name for user {} in institute {}: {}", userId, instituteId,
                    e.getMessage());
        }
        return NameParts.splitFullName(fullName);
    }

    /**
     * Same as {@link #resolve(String, String, String)} for callers that do not know the
     * institute (LMS sync): uses the first institute the user is enrolled in that has split
     * names on, else the plain split.
     */
    public NameParts resolveForAnyInstitute(String userId, String fullName) {
        try {
            if (StringUtils.hasText(userId)) {
                List<String> institutes = jdbc.queryForList(
                        "SELECT DISTINCT institute_id FROM student_session_institute_group_mapping WHERE user_id = :userId",
                        new MapSqlParameterSource("userId", userId), String.class);
                for (String instituteId : institutes) {
                    if (isSplitEnabled(instituteId)) {
                        return resolve(userId, instituteId, fullName);
                    }
                }
            }
        } catch (Exception e) {
            log.warn("Could not find the institute for user {}: {}", userId, e.getMessage());
        }
        return NameParts.splitFullName(fullName);
    }

    /*
     * Latest non-blank Last Name answer per user for many users in one round trip.
     */
    private static final String LAST_NAME_BATCH_SQL = """
            SELECT DISTINCT ON (v.user_id) v.user_id, v.value FROM (
                SELECT cfv.source_id AS user_id, cfv.value, cfv.updated_at FROM custom_field_values cfv
                 WHERE cfv.custom_field_id = :fieldId AND cfv.source_type = 'USER' AND cfv.source_id IN (:userIds)
                UNION ALL
                SELECT m.user_id, cfv.value, cfv.updated_at FROM custom_field_values cfv
                  JOIN student_session_institute_group_mapping m ON m.id = cfv.source_id
                 WHERE cfv.custom_field_id = :fieldId
                   AND cfv.source_type IN ('STUDENT_SESSION_INSTITUTE_GROUP_MAPPING', 'STUDENT_SESSION_MAPPING')
                   AND m.user_id IN (:userIds)
                UNION ALL
                SELECT ar.user_id, cfv.value, cfv.updated_at FROM custom_field_values cfv
                  JOIN audience_response ar ON ar.id = cfv.source_id
                 WHERE cfv.custom_field_id = :fieldId AND cfv.source_type = 'AUDIENCE_RESPONSE'
                   AND ar.user_id IN (:userIds)
            ) v
            WHERE btrim(coalesce(v.value, '')) <> ''
              AND lower(btrim(v.value)) NOT IN ('n/a', 'na', '-', '.', 'none', 'null')
            ORDER BY v.user_id, v.updated_at DESC NULLS LAST
            """;

    /**
     * First and last name for many users of one institute with a single lookup (bulk sends).
     * Keyed by user id; users missing from {@code fullNames} are skipped.
     */
    public Map<String, NameParts> resolveAll(String instituteId, Map<String, String> fullNames) {
        Map<String, NameParts> out = new HashMap<>();
        if (fullNames == null || fullNames.isEmpty()) {
            return out;
        }
        Map<String, String> lastByUser = new HashMap<>();
        try {
            NameSplitSetting setting = nameSplitSettingService.getSetting(instituteId);
            if (setting.isEnabled() && StringUtils.hasText(setting.getLastNameFieldId())) {
                List<String> ids = fullNames.keySet().stream().filter(StringUtils::hasText).toList();
                for (int i = 0; i < ids.size(); i += 1000) {
                    List<String> chunk = ids.subList(i, Math.min(ids.size(), i + 1000));
                    jdbc.query(LAST_NAME_BATCH_SQL, new MapSqlParameterSource()
                                    .addValue("fieldId", setting.getLastNameFieldId())
                                    .addValue("userIds", chunk),
                            rs -> {
                                lastByUser.put(rs.getString(1), rs.getString(2));
                            });
                }
            }
        } catch (Exception e) {
            log.warn("Could not read stored last names for institute {}: {}", instituteId, e.getMessage());
        }
        fullNames.forEach((userId, fullName) -> out.put(userId, lastByUser.containsKey(userId)
                ? NameParts.withKnownLast(fullName, lastByUser.get(userId))
                : NameParts.splitFullName(fullName)));
        return out;
    }

    public NameParts resolve(UserDTO user, String instituteId) {
        if (user == null) {
            return new NameParts("", "");
        }
        return resolve(user.getId(), instituteId, user.getFullName());
    }

    /**
     * "First Last" from a form's answers when split names are on and the answers hold a
     * non-blank Last Name. Answers may be keyed by custom field id, field key or label.
     */
    public Optional<String> composeFromAnswers(String instituteId, Map<String, String> answers) {
        if (answers == null || answers.isEmpty() || !isSplitEnabled(instituteId)) {
            return Optional.empty();
        }
        NameSplitSetting setting = nameSplitSettingService.getSetting(instituteId);
        Map<String, CustomFields> byId = loadFieldsKeyedById(answers);
        String first = null;
        String last = null;
        for (Map.Entry<String, String> e : answers.entrySet()) {
            if (!StringUtils.hasText(e.getValue())) {
                continue;
            }
            NameFieldRoles.Role role = roleOfAnswerKey(e.getKey(), byId, setting);
            if (role == NameFieldRoles.Role.FIRST && first == null) {
                first = e.getValue();
            } else if (role == NameFieldRoles.Role.LAST && last == null) {
                last = e.getValue();
            }
        }
        if (NameParts.isPlaceholder(last)) {
            return Optional.empty();
        }
        return Optional.of(NameParts.composeOnce(first, last));
    }

    /**
     * Sets {@code user.fullName} to "First Last" from the form answers carried on the user
     * ({@code usernameFieldValues}, keyed by custom field id) when split names are on.
     */
    public void applyToUser(UserDTO user, String instituteId) {
        if (user == null) {
            return;
        }
        applyToUser(user, instituteId, user.getUsernameFieldValues());
    }

    public void applyToUser(UserDTO user, String instituteId, Map<String, String> answers) {
        if (user == null) {
            return;
        }
        try {
            composeFromAnswers(instituteId, answers).ifPresent(user::setFullName);
        } catch (Exception e) {
            log.warn("Could not compose the full name for institute {}: {}", instituteId, e.getMessage());
        }
    }

    /**
     * Saves the learner's First Name and Last Name answers on their account (source USER) and
     * returns "First Last". Returns null, saving nothing, when split names are off.
     */
    public String saveNameAnswers(String userId, String instituteId, String first, String last) {
        NameSplitSetting setting = nameSplitSettingService.getSetting(instituteId);
        if (!setting.isEnabled() || !StringUtils.hasText(userId)) {
            return null;
        }
        String composed = NameParts.compose(first, last);
        if (!StringUtils.hasText(composed)) {
            return null;
        }
        List<CustomFieldValueDto> rows = new java.util.ArrayList<>();
        addAnswer(rows, setting.getFirstNameFieldId(), userId, first);
        addAnswer(rows, setting.getLastNameFieldId(), userId, last);
        if (!rows.isEmpty()) {
            customFieldValueService.upsertCustomFieldValues(rows);
        }
        return composed;
    }

    /**
     * Saves the First / Last Name answers found in {@code answers} (keyed by custom field id)
     * on the account. Does nothing when split names are off or no Last Name answer is present.
     */
    public void saveNameAnswersFrom(String userId, String instituteId, Map<String, String> answers) {
        try {
            if (answers == null || answers.isEmpty()) {
                return;
            }
            NameSplitSetting setting = nameSplitSettingService.getSetting(instituteId);
            if (!setting.isEnabled() || !StringUtils.hasText(setting.getLastNameFieldId())) {
                return;
            }
            String last = answers.get(setting.getLastNameFieldId());
            if (NameParts.isPlaceholder(last)) {
                return;
            }
            String first = StringUtils.hasText(setting.getFirstNameFieldId())
                    ? answers.get(setting.getFirstNameFieldId()) : null;
            saveNameAnswers(userId, instituteId, first, last);
        } catch (Exception e) {
            log.warn("Could not save the name answers for user {}: {}", userId, e.getMessage());
        }
    }

    private static void addAnswer(List<CustomFieldValueDto> rows, String fieldId, String userId, String value) {
        if (!StringUtils.hasText(fieldId)) {
            return;
        }
        CustomFieldValueDto row = new CustomFieldValueDto();
        row.setCustomFieldId(fieldId);
        row.setSourceType("USER");
        row.setSourceId(userId);
        row.setValue(value == null ? "" : value.trim());
        rows.add(row);
    }

    private Map<String, CustomFields> loadFieldsKeyedById(Map<String, String> answers) {
        List<String> ids = answers.keySet().stream()
                .filter(k -> k != null && UUID_LIKE.matcher(k).matches())
                .toList();
        Map<String, CustomFields> out = new HashMap<>();
        if (!ids.isEmpty()) {
            customFieldRepository.findAllById(ids).forEach(cf -> out.put(cf.getId(), cf));
        }
        return out;
    }

    private static NameFieldRoles.Role roleOfAnswerKey(String key, Map<String, CustomFields> byId,
            NameSplitSetting setting) {
        if (key == null) {
            return NameFieldRoles.Role.NONE;
        }
        if (key.equals(setting.getFirstNameFieldId())) {
            return NameFieldRoles.Role.FIRST;
        }
        if (key.equals(setting.getLastNameFieldId())) {
            return NameFieldRoles.Role.LAST;
        }
        CustomFields cf = byId.get(key);
        if (cf != null) {
            return NameFieldRoles.roleOf(cf.getFieldKey(), cf.getFieldName());
        }
        return NameFieldRoles.roleOf(key);
    }
}
