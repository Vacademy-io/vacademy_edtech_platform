package vacademy.io.admin_core_service.features.learner.service;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vacademy.io.admin_core_service.features.common.enums.CustomFieldValueSourceTypeEnum;
import vacademy.io.admin_core_service.features.common.repository.CustomFieldValuesRepository;
import vacademy.io.admin_core_service.features.institute_learner.dto.batch_enrollment.EnrollmentNumberRowDto;
import vacademy.io.admin_core_service.features.institute_learner.entity.Student;
import vacademy.io.admin_core_service.features.institute_learner.repository.InstituteStudentRepository;
import vacademy.io.admin_core_service.features.institute_learner.repository.StudentSessionInstituteGroupMappingRepository;
import vacademy.io.admin_core_service.features.learner.dto.LearnerExportFieldsDTO;

import java.text.SimpleDateFormat;
import java.util.*;
import java.util.function.Function;

/**
 * Learner profile columns for assessment_service's CSV exports: the system fields from the
 * learner's student row (City, Father's Name, …), the institute enrollment number, and the
 * answers to the institute's custom fields.
 *
 * <p>Built to stay cheap on a big sheet. The caller sends at most one chunk of user ids per
 * call, and only the keys the admin ticked; each call is a fixed handful of indexed
 * {@code IN (...)} reads, run read-only so they go to the replica. The custom-field read is
 * driven from the learners' own value rows, never from the institute's field list, so it
 * cannot fan out across every field definition the way the old Student List query did.
 *
 * <p>Everything is scoped to the institute: profile fields only for learners who have a
 * mapping row there, custom fields only for fields the institute still has ACTIVE.
 */
@Service
public class LearnerExportFieldsService {

    /** Enrollment number lives on the batch mapping, not the student row. */
    public static final String ENROLLMENT_NUMBER_KEY = "INSTITUTE_ENROLLMENT_ID";

    /** Several enrolments can carry different numbers; they share one cell. */
    private static final String MULTI_VALUE_SEPARATOR = "; ";

    /** Any real enrolment, past or present — a learner whose batch expired still has a roll number. */
    private static final List<String> ENROLLMENT_STATUSES = List.of("ACTIVE", "INACTIVE", "EXPIRED", "TERMINATED");

    /**
     * System-field key -> how to read it from the student row. Keys are the ones Settings →
     * Custom Fields uses, so the admin dashboard can label each column the institute's way.
     * Name / email / phone / username are not here: the export already has those columns,
     * taken from the learner's own registration for the test.
     */
    private static final Map<String, Function<Student, String>> STUDENT_FIELDS = Map.ofEntries(
            Map.entry("GENDER", Student::getGender),
            Map.entry("DATE_OF_BIRTH", st -> formatDate(st.getDateOfBirth())),
            Map.entry("LINKED_INSTITUTE_NAME", Student::getLinkedInstituteName),
            Map.entry("FATHER_NAME", Student::getFatherName),
            Map.entry("MOTHER_NAME", Student::getMotherName),
            Map.entry("PARENTS_MOBILE_NUMBER", Student::getParentsMobileNumber),
            Map.entry("PARENTS_EMAIL", Student::getParentsEmail),
            Map.entry("PARENTS_TO_MOTHER_MOBILE_NUMBER", Student::getParentToMotherMobileNumber),
            Map.entry("PARENTS_TO_MOTHER_EMAIL", Student::getParentsToMotherEmail),
            Map.entry("ADDRESS_LINE", Student::getAddressLine),
            Map.entry("CITY", Student::getCity),
            Map.entry("REGION", Student::getRegion),
            Map.entry("PIN_CODE", Student::getPinCode),
            Map.entry("COUNTRY", Student::getCountry));

    @Autowired
    private StudentSessionInstituteGroupMappingRepository mappingRepository;

    @Autowired
    private InstituteStudentRepository instituteStudentRepository;

    @Autowired
    private CustomFieldValuesRepository customFieldValuesRepository;

    @Transactional(readOnly = true)
    public LearnerExportFieldsDTO getExportFields(String instituteId, List<String> userIds,
                                                  List<String> systemFieldKeys, List<String> customFieldIds) {
        List<String> ids = userIds == null ? List.of() : userIds.stream()
                .filter(Objects::nonNull)
                .map(String::trim)
                .filter(id -> !id.isEmpty())
                .distinct()
                .toList();
        if (instituteId == null || instituteId.isBlank() || ids.isEmpty()) {
            return new LearnerExportFieldsDTO(Map.of(), Map.of());
        }
        Set<String> keys = systemFieldKeys == null ? Set.of() : new HashSet<>(systemFieldKeys);
        Set<String> fieldIds = customFieldIds == null ? Set.of() : new HashSet<>(customFieldIds);

        return new LearnerExportFieldsDTO(
                systemFields(instituteId, ids, keys),
                customFields(instituteId, ids, fieldIds));
    }

    private Map<String, Map<String, String>> systemFields(String instituteId, List<String> ids, Set<String> keys) {
        Map<String, Map<String, String>> result = new LinkedHashMap<>();
        if (keys.isEmpty()) {
            return result;
        }

        List<String> studentKeys = STUDENT_FIELDS.keySet().stream().filter(keys::contains).toList();
        if (!studentKeys.isEmpty()) {
            List<String> inInstitute = mappingRepository.findUserIdsInInstitute(instituteId, ids);
            if (!inInstitute.isEmpty()) {
                // A user can have more than one student row; the most recently updated one
                // wins, and an older row only fills a field the newer one left blank.
                List<Student> students = new ArrayList<>(instituteStudentRepository.findByUserIdIn(inInstitute));
                students.sort(Comparator.comparing(Student::getUpdatedAt,
                        Comparator.nullsLast(Comparator.reverseOrder())));
                for (Student st : students) {
                    if (st.getUserId() == null) continue;
                    Map<String, String> fields = result.computeIfAbsent(st.getUserId(), k -> new LinkedHashMap<>());
                    for (String key : studentKeys) {
                        putIfPresent(fields, key, STUDENT_FIELDS.get(key).apply(st));
                    }
                }
            }
        }

        if (keys.contains(ENROLLMENT_NUMBER_KEY)) {
            // Already institute-scoped: the query reads only this institute's mappings.
            List<EnrollmentNumberRowDto> rows = mappingRepository.findEnrollmentNumbersForUsers(
                    ids, instituteId, ENROLLMENT_STATUSES);
            for (EnrollmentNumberRowDto row : rows) {
                String number = row.getInstituteEnrollmentNumber();
                if (row.getUserId() == null || number == null || number.isBlank()) continue;
                Map<String, String> fields = result.computeIfAbsent(row.getUserId(), k -> new LinkedHashMap<>());
                fields.merge(ENROLLMENT_NUMBER_KEY, number.trim(), LearnerExportFieldsService::joinDistinct);
            }
        }

        result.values().removeIf(Map::isEmpty);
        return result;
    }

    private Map<String, Map<String, String>> customFields(String instituteId, List<String> ids, Set<String> fieldIds) {
        Map<String, Map<String, String>> result = new LinkedHashMap<>();
        if (fieldIds.isEmpty()) {
            return result;
        }
        // Row: [sourceId, customFieldId, fieldKey, fieldName, fieldType, value, sourceType],
        // newest first per learner — so the first non-blank value seen for a field is the
        // current answer.
        List<Object[]> rows = customFieldValuesRepository.findActiveInstituteCustomFieldsByUserIds(
                CustomFieldValueSourceTypeEnum.USER.name(), ids, instituteId);
        for (Object[] row : rows) {
            String userId = (String) row[0];
            String fieldId = (String) row[1];
            String value = (String) row[5];
            if (userId == null || fieldId == null || !fieldIds.contains(fieldId)
                    || value == null || value.isBlank()) {
                continue;
            }
            result.computeIfAbsent(userId, k -> new LinkedHashMap<>()).putIfAbsent(fieldId, value.trim());
        }
        return result;
    }

    private static void putIfPresent(Map<String, String> fields, String key, String value) {
        if (value != null && !value.isBlank()) {
            fields.putIfAbsent(key, value.trim());
        }
    }

    private static String joinDistinct(String existing, String incoming) {
        if (Arrays.asList(existing.split(MULTI_VALUE_SEPARATOR)).contains(incoming)) {
            return existing;
        }
        return existing + MULTI_VALUE_SEPARATOR + incoming;
    }

    /** Date of birth as "05 Mar 2008"; the JDBC date was materialised in this JVM's zone, so format in it too. */
    private static String formatDate(Date date) {
        return date == null ? null : new SimpleDateFormat("dd MMM yyyy").format(date);
    }
}
