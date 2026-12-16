package vacademy.io.admin_core_service.features.workflow.spel;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.admin_core_service.features.name_split.NameParts;
import vacademy.io.admin_core_service.features.name_split.PersonNameService;
import vacademy.io.common.auth.dto.UserDTO;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Replays every expression the VetEd workflow switch replaces (old hand-written split, new
 * #names call) through the real, restricted evaluator. Without separate names the new
 * expression gives what the old one gave; with them it gives the stored Last Name.
 */
class WorkflowNameSwapReplayTest {

    static final String[][] SWAPS = {
            {"#ctx['user'].fullName != null ? #ctx['user'].fullName.trim().split(' ')[0] : ''",
             "#names.first(#ctx['user'])"},
            {"#ctx['member'].fullName != null ? #ctx['member'].fullName.trim().split(' ')[0] : ''",
             "#names.first(#ctx['member'])"},
            {"#ctx['item']['full_name'] != null ? #ctx['item']['full_name'].trim().split(' ')[0] : ''",
             "#names.first(#ctx['item'])"},
            {"#ctx['user']['fullName'] != null && #ctx['user']['fullName'].contains(' ') ? #ctx['user']['fullName'].substring(#ctx['user']['fullName'].indexOf(' ') + 1) : ''",
             "#names.last(#ctx['user'])"},
            {"#ctx['user']['fullName'] != null && #ctx['user']['fullName'].contains(' ') ? #ctx['user']['fullName'].substring(0, #ctx['user']['fullName'].indexOf(' ')) : (#ctx['user']['fullName'] != null ? #ctx['user']['fullName'] : '')",
             "#names.first(#ctx['user'])"},
            {"(#ctx['user']['fullName'] ?: '').contains(' ') ? #ctx['user']['fullName'].substring(0, #ctx['user']['fullName'].indexOf(' ')) : (#ctx['user']['fullName'] ?: '')",
             "#names.first(#ctx['user'])"},
            {"(#ctx['user']['fullName'] ?: '').contains(' ') ? #ctx['user']['fullName'].substring(#ctx['user']['fullName'].indexOf(' ') + 1) : ''",
             "#names.last(#ctx['user'])"},
            {"#ctx['user']['fullName'] != null and #ctx['user']['fullName'].trim().length() > 0 ? #ctx['user']['fullName'].trim().split(' ')[0] : '-'",
             "(#names.first(#ctx['user']) != '' ? #names.first(#ctx['user']) : '-')"},
            {"#ctx['user']['fullName'] != null and #ctx['user']['fullName'].trim().length() > 0 ? (#ctx['user']['fullName'].trim().split(' ').length > 1 ? #ctx['user']['fullName'].trim().split(' ')[#ctx['user']['fullName'].trim().split(' ').length - 1] : #ctx['user']['fullName'].trim()) : '-'",
             "(#names.last(#ctx['user']) != '' ? #names.last(#ctx['user']) : (#names.first(#ctx['user']) != '' ? #names.first(#ctx['user']) : '-'))"},
            {"#ctx['user'].fullName != null ? #ctx['user'].fullName.split(' ')[0] : ''",
             "#names.first(#ctx['user'])"},
            {"#ctx['member']['fullName'] != null && #ctx['member']['fullName'].contains(' ') ? #ctx['member']['fullName'].substring(#ctx['member']['fullName'].indexOf(' ') + 1) : ''",
             "#names.last(#ctx['member'])"},
            {"#ctx['member']['fullName'] != null && #ctx['member']['fullName'].contains(' ') ? #ctx['member']['fullName'].substring(0, #ctx['member']['fullName'].indexOf(' ')) : (#ctx['member']['fullName'] != null ? #ctx['member']['fullName'] : '')",
             "#names.first(#ctx['member'])"}
    };

    private final SpelEvaluator spel = new SpelEvaluator(new WorkflowDateFunctions());

    private Map<String, Object> ctx(Object person) {
        Map<String, Object> ctx = new HashMap<>();
        ctx.put("instituteId", "inst-1");
        ctx.put("user", person);
        ctx.put("member", person);
        Map<String, Object> item = new HashMap<>();
        item.put("user_id", "u-1");
        item.put("id", "row-9");
        item.put("full_name", fullNameOf(person));
        ctx.put("item", item);
        return ctx;
    }

    private static Object fullNameOf(Object person) {
        if (person instanceof UserDTO u) return u.getFullName();
        if (person instanceof Map<?, ?> m) return m.get("fullName");
        return null;
    }

    private static UserDTO user(String fullName) {
        UserDTO u = new UserDTO();
        u.setId("u-1");
        u.setFullName(fullName);
        return u;
    }

    private static Map<String, Object> userMap(String fullName) {
        Map<String, Object> m = new HashMap<>();
        m.put("id", "u-1");
        m.put("fullName", fullName);
        return m;
    }

    @Test
    void withoutSeparateNamesEveryNewExpressionGivesWhatTheOldOneGave() {
        for (String fullName : new String[] {"Jane Smith", "Jane", null}) {
            for (Object person : new Object[] {user(fullName), userMap(fullName)}) {
                for (String[] swap : SWAPS) {
                    Object before = spel.evaluate(swap[0], ctx(person));
                    Object after = spel.evaluate(swap[1], ctx(person));
                    assertEquals(String.valueOf(before), String.valueOf(after),
                            "name [" + fullName + "] " + person.getClass().getSimpleName() + ": " + swap[0]);
                }
            }
        }
    }

    @Test
    void withSeparateNamesTheStoredLastNameIsUsedForUsersAndRows() {
        PersonNameService names = mock(PersonNameService.class);
        when(names.resolve(eq("u-1"), eq("inst-1"), any())).thenReturn(new NameParts("Mary Anne", "Smith"));
        ReflectionTestUtils.setField(spel, "personNameService", names);
        for (Object person : new Object[] {user("Mary Anne Smith"), userMap("Mary Anne Smith")}) {
            Map<String, Object> c = ctx(person);
            assertEquals("Mary Anne", spel.evaluate("#names.first(#ctx['user'])", c));
            assertEquals("Smith", spel.evaluate("#names.last(#ctx['member'])", c));
            assertEquals("Mary Anne", spel.evaluate("#names.first(#ctx['item'])", c),
                    "a row is looked up by its user_id, not its own id");
        }
    }
}
