package vacademy.io.admin_core_service.core.security;

import jakarta.persistence.EntityManager;
import jakarta.persistence.FlushModeType;
import jakarta.persistence.Query;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.admin_core_service.features.institute.utils.InstituteSettingUtils;
import vacademy.io.common.institute.entity.Institute;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * {@link InstituteAccessValidator#learnersMayCreateCourses}: the institute's settings are read
 * as one plain value, and the answer is the one the settings of the institute record give.
 */
class InstituteAccessValidatorCourseSettingReadTest {

    private static final String INSTITUTE = "inst-1";

    private final EntityManager entityManager = mock(EntityManager.class);
    private final InstituteAccessValidator validator = new InstituteAccessValidator();

    /** The institutes table: settings text by id; a key with a null value is a row without settings. */
    private final Map<String, String> stored = new HashMap<>();
    /** One entry per statement run: its text, its parameters and the flush mode it ran with. */
    private final List<String> statements = new ArrayList<>();
    private RuntimeException failure;

    @BeforeEach
    void setUp() {
        when(entityManager.createNativeQuery(anyString())).thenAnswer(call -> {
            String sql = call.getArgument(0);
            Map<String, Object> parameters = new LinkedHashMap<>();
            FlushModeType[] flushMode = { FlushModeType.AUTO };
            Query query = mock(Query.class);
            when(query.setParameter(anyString(), any())).thenAnswer(set -> {
                parameters.put(set.getArgument(0), set.getArgument(1));
                return query;
            });
            when(query.setFlushMode(any())).thenAnswer(set -> {
                flushMode[0] = set.getArgument(0);
                return query;
            });
            when(query.getResultList()).thenAnswer(run -> {
                statements.add(sql + " " + parameters + " " + flushMode[0]);
                if (failure != null) {
                    throw failure;
                }
                List<Object> rows = new ArrayList<>();
                Object id = parameters.get("id");
                if (stored.containsKey(id)) {
                    rows.add(stored.get(id));
                }
                return rows;
            });
            return query;
        });
        ReflectionTestUtils.setField(validator, "entityManager", entityManager);
    }

    /** What the settings of an institute record answer; no record and no settings text mean yes. */
    private static boolean fromTheRecord(Institute record) {
        return Optional.ofNullable(record)
                .map(Institute::getSetting)
                .map(InstituteSettingUtils::isAllowLearnersToCreateCoursesEnabled)
                .orElse(true);
    }

    private static String course(String data) {
        return "{\"institute_id\":\"inst-1\",\"setting\":{\"COURSE_SETTING\":{\"key\":\"COURSE_SETTING\","
                + "\"name\":\"Course\",\"data\":" + data + "}}}";
    }

    private static Map<String, String> storedValues() {
        Map<String, String> values = new LinkedHashMap<>();
        values.put("no settings text", null);
        values.put("empty text", "");
        values.put("blank text", "  ");
        values.put("empty object", "{}");
        values.put("no settings", "{\"institute_id\":\"inst-1\",\"setting\":{}}");
        values.put("settings null", "{\"institute_id\":\"inst-1\",\"setting\":null}");
        values.put("allowed", course("{\"permissions\":{\"allowLearnersToCreateCourses\":true}}"));
        values.put("allowed, next to other settings", "{\"setting\":{\"NAMING_SETTING\":{\"key\":\"NAMING_SETTING\","
                + "\"name\":\"N\",\"data\":{\"a\":1}},\"COURSE_SETTING\":{\"key\":\"COURSE_SETTING\",\"name\":\"Course\","
                + "\"data\":{\"offerPricing\":{\"rounding\":\"CEIL\"},\"permissions\":{\"allowLearnersToCreateCourses\":true,"
                + "\"other\":false}}}}}");
        values.put("allowed, without key and name", "{\"setting\":{\"COURSE_SETTING\":{\"data\":{\"permissions\":"
                + "{\"allowLearnersToCreateCourses\":true}}}}}");
        values.put("not allowed", course("{\"permissions\":{\"allowLearnersToCreateCourses\":false}}"));
        values.put("text true", course("{\"permissions\":{\"allowLearnersToCreateCourses\":\"true\"}}"));
        values.put("text TRUE", course("{\"permissions\":{\"allowLearnersToCreateCourses\":\"TRUE\"}}"));
        values.put("number 1", course("{\"permissions\":{\"allowLearnersToCreateCourses\":1}}"));
        values.put("number 0", course("{\"permissions\":{\"allowLearnersToCreateCourses\":0}}"));
        values.put("null flag", course("{\"permissions\":{\"allowLearnersToCreateCourses\":null}}"));
        values.put("flag missing", course("{\"permissions\":{\"other\":true}}"));
        values.put("permissions missing", course("{\"offerPricing\":{\"rounding\":\"CEIL\"}}"));
        values.put("permissions null", course("{\"permissions\":null}"));
        values.put("permissions is a list", course("{\"permissions\":[{\"allowLearnersToCreateCourses\":true}]}"));
        values.put("flag outside permissions", course("{\"allowLearnersToCreateCourses\":true}"));
        values.put("data null", course("null"));
        values.put("data is text holding json", course("\"{\\\"permissions\\\":{\\\"allowLearnersToCreateCourses\\\":true}}\""));
        values.put("data is a list", course("[{\"permissions\":{\"allowLearnersToCreateCourses\":true}}]"));
        values.put("flag in another setting", "{\"setting\":{\"NAMING_SETTING\":{\"key\":\"NAMING_SETTING\",\"name\":\"N\","
                + "\"data\":{\"permissions\":{\"allowLearnersToCreateCourses\":true}}}}}");
        values.put("course setting is a bare true", "{\"setting\":{\"COURSE_SETTING\":true}}");
        values.put("course setting is null", "{\"setting\":{\"COURSE_SETTING\":null}}");
        values.put("spaces as a database json type prints", "{\"setting\": {\"COURSE_SETTING\": {\"key\": \"COURSE_SETTING\", "
                + "\"data\": {\"permissions\": {\"allowLearnersToCreateCourses\": true}}, \"name\": \"Course\"}}, "
                + "\"institute_id\": \"inst-1\"}");
        values.put("other letter case", course("{\"permissions\":{\"AllowLearnersToCreateCourses\":true}}"));
        values.put("key written with an escape", course("{\"permissions\":{\"allowLearners\\u0054oCreateCourses\":true}}"));
        values.put("unknown top-level field", "{\"institute_id\":\"inst-1\",\"extra\":1,\"setting\":{\"COURSE_SETTING\":"
                + "{\"key\":\"COURSE_SETTING\",\"name\":\"Course\",\"data\":{\"permissions\":"
                + "{\"allowLearnersToCreateCourses\":true}}}}}");
        values.put("not json", "{ allowLearnersToCreateCourses not json");
        values.put("json null", "null");
        values.put("json list", "[\"allowLearnersToCreateCourses\"]");
        values.put("json text", "\"true\"");
        return values;
    }

    @Test
    void forEveryStoredValueTheAnswerIsTheOneTheRecordsSettingsGive() {
        Map<String, Boolean> answers = new LinkedHashMap<>();
        for (Map.Entry<String, String> value : storedValues().entrySet()) {
            stored.put(INSTITUTE, value.getValue());
            Institute record = new Institute();
            record.setId(INSTITUTE);
            record.setSetting(value.getValue());
            statements.clear();

            boolean answer = validator.learnersMayCreateCourses(INSTITUTE);

            assertEquals(fromTheRecord(record), answer, value.getKey());
            assertEquals(List.of("SELECT CAST(i.setting_json AS text) FROM institutes i WHERE i.id = :id {id=inst-1} COMMIT"),
                    statements, value.getKey() + ": one statement, by id, that writes out nothing pending");
            answers.put(value.getKey(), answer);
        }
        // The table holds values of every kind of answer.
        assertTrue(answers.get("no settings text"));
        assertFalse(answers.get("empty text"));
        assertFalse(answers.get("empty object"));
        assertTrue(answers.get("allowed"));
        assertTrue(answers.get("allowed, without key and name"));
        assertFalse(answers.get("not allowed"));
        assertFalse(answers.get("flag missing"));
        assertFalse(answers.get("not json"));
        assertEquals(8, answers.values().stream().filter(Boolean::booleanValue).count(), answers.toString());
    }

    @Test
    void anInstituteThatDoesNotExistAnswersAsNoRecordDoes() {
        stored.put("another-institute", "{}");

        assertEquals(fromTheRecord(null), validator.learnersMayCreateCourses(INSTITUTE));
        assertTrue(validator.learnersMayCreateCourses(INSTITUTE));
        assertEquals(2, statements.size());
    }

    @Test
    void aReadThatFailsAnswersYes() {
        stored.put(INSTITUTE, "{}");
        assertFalse(validator.learnersMayCreateCourses(INSTITUTE));

        failure = new IllegalStateException("no connection");
        assertTrue(validator.learnersMayCreateCourses(INSTITUTE), "unknown: a learner may have taken the role themselves");

        failure = null;
        when(entityManager.createNativeQuery(anyString())).thenThrow(new IllegalStateException("closed"));
        assertTrue(validator.learnersMayCreateCourses(INSTITUTE));
    }

    @Test
    void builtWithoutAnEntityManagerTheAnswerIsYes() {
        assertTrue(new InstituteAccessValidator().learnersMayCreateCourses(INSTITUTE));
    }
}
