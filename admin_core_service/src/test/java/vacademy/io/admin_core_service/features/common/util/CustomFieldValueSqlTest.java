package vacademy.io.admin_core_service.features.common.util;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Tolerant option matching: how selected filter options become the keys stored answers match on. */
class CustomFieldValueSqlTest {

    @Test
    void keyIgnoresCaseSpacingAndPunctuation() {
        assertThat(CustomFieldValueSql.normalizeKey("Vet Nurse /Tech")).isEqualTo("vetnursetech");
        assertThat(CustomFieldValueSql.normalizeKey("vet nurse/tech")).isEqualTo("vetnursetech");
        assertThat(CustomFieldValueSql.normalizeKey(" Practice  Manager ")).isEqualTo("practicemanager");
        assertThat(CustomFieldValueSql.normalizeKey(null)).isEmpty();
    }

    @Test
    void anOptionAlsoMatchesItsPluralAndSingular() {
        // "Other" is the option today; older answers were stored as "Others".
        assertThat(CustomFieldValueSql.matchKeys(List.of("Other"))).contains("other", "others");
        assertThat(CustomFieldValueSql.matchKeys(List.of("Others"))).contains("others", "other");
    }

    @Test
    void shortWordsAreNotSingularised() {
        // "Bus" must not also match "bu".
        assertThat(CustomFieldValueSql.matchKeys(List.of("Bus"))).containsExactly("bus", "buss");
    }

    @Test
    void neverBindsAnEmptyList() {
        assertThat(CustomFieldValueSql.matchKeys(List.of())).hasSize(1);
        assertThat(CustomFieldValueSql.matchKeys(Arrays.asList("--", null))).hasSize(1);
        assertThat(CustomFieldValueSql.matchKeys(null)).hasSize(1);
        assertThat(CustomFieldValueSql.rawValues(null)).hasSize(1);
        // The placeholder normalises to nothing, so it can never equal a stored answer key.
        assertThat(CustomFieldValueSql.normalizeKey(CustomFieldValueSql.matchKeys(List.of()).get(0))).isEmpty();
    }

    @Test
    void learnerAnswerPrefersTheUserAnswerOverTheEnrolmentAnswer() {
        String sql = CustomFieldValueSql.learnerAnswerMatches("ssigm.user_id", "ssigm.id", "f0",
                col -> col + " IN (:v0)");
        assertThat(sql)
                .contains("cfv_m.source_type = 'USER' AND cfv_m.source_id = ssigm.user_id")
                .contains("cfv_e.source_type IN " + CustomFieldValueSql.ENROLMENT_SOURCE_TYPES)
                .contains("cfv_e.source_id = ssigm.id")
                .contains("NOT EXISTS (SELECT 1 FROM custom_field_values cfv_n");
    }
}
