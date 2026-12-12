package vacademy.io.admin_core_service.features.setup;

import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.setup.service.SetupChecklist;
import vacademy.io.admin_core_service.features.setup.service.SetupChecklist.Facts;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class SetupChecklistTest {

    private static Facts empty(String kind, String type) {
        return new Facts(kind, type, 0, null, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, false, 0, 0, false, false, 0, 0);
    }

    private static Map<String, Object> item(List<Map<String, Object>> items, String key) {
        return items.stream().filter(x -> key.equals(x.get("key"))).findFirst().orElse(null);
    }

    @Test
    void theKindIsTheSavedOneElseGuessedFromSignup() {
        assertThat(SetupChecklist.kindOf("COACHING", "School")).isEqualTo("COACHING");
        assertThat(SetupChecklist.kindOf(null, "Public School")).isEqualTo("SCHOOL");
        assertThat(SetupChecklist.kindOf(null, "university")).isEqualTo("UNIVERSITY");
        assertThat(SetupChecklist.kindOf(null, "Coaching Institute")).isEqualTo("COACHING");
        assertThat(SetupChecklist.kindOf(null, "retail")).isNull();
        assertThat(SetupChecklist.kindOf("NONSENSE", null)).isNull();
    }

    @Test
    void aNewSchoolIsMissingTheBasicsAndIsNotAskedForFeePlansYet() {
        List<Map<String, Object>> items = SetupChecklist.items(empty(null, "School"));
        assertThat(item(items, "kind").get("state")).isEqualTo("MISSING");
        assertThat(item(items, "classes").get("state")).isEqualTo("MISSING");
        assertThat(item(items, "classes").get("can_do")).isEqualTo("setup.add_classes");
        assertThat(item(items, "fee_plans")).isNull();
        assertThat(item(items, "intake").get("can_do")).isNull();
        assertThat(item(items, "electives").get("state")).isEqualTo("NOT_NEEDED");
        assertThat(item(items, "departments")).isNull();
        assertThat((String) item(items, "admission_process").get("page")).endsWith("template=school");
    }

    @Test
    void aCollegeGetsDepartmentsAndTheCollegeTemplate() {
        Facts f = new Facts("UNIVERSITY", "University", 1, "2027-28", 3, 3, 2, 3, 14, 6, 7, 2, 1, 1, true, 0, 0,
                true, true, 2, 15);
        List<Map<String, Object>> items = SetupChecklist.items(f);
        assertThat(item(items, "departments").get("state")).isEqualTo("MISSING");
        assertThat(item(items, "electives")).isNull();
        assertThat(item(items, "fee_plans").get("state")).isEqualTo("PARTIAL");
        assertThat(item(items, "admission_process").get("state")).isEqualTo("PARTIAL");
        assertThat((String) item(items, "admission_process").get("page")).endsWith("template=college");
        assertThat(item(items, "lead_stages").get("state")).isEqualTo("DONE");
        assertThat(item(items, "lead_stages").get("can_do")).isNull();
        assertThat((String) item(items, "ask_every_lead").get("detail")).contains("15 leads");
        assertThat(item(items, "intake").get("state")).isEqualTo("DONE");
    }

    @Test
    void anItemWhoseCountCouldNotBeReadIsLeftOut() {
        Facts f = new Facts("SCHOOL", "School", 1, "2027-28", 2, 2, -1, 0, -1, -1, 0, -1, 0, 0, false, 0, 0,
                false, false, 0, 0);
        List<Map<String, Object>> items = SetupChecklist.items(f);
        assertThat(item(items, "fee_plans")).isNull();
        assertThat(item(items, "lead_stages")).isNull();
        assertThat(item(items, "intake")).isNull();
        assertThat(item(items, "admission_process")).isNull();
        assertThat(item(items, "classes").get("state")).isEqualTo("DONE");
    }
}
