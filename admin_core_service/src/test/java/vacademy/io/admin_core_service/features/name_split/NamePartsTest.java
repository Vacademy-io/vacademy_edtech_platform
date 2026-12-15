package vacademy.io.admin_core_service.features.name_split;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NamePartsTest {

    @Test
    void composesFirstAndLast() {
        assertEquals("Mary Anne Smith", NameParts.compose(" Mary  Anne ", "Smith "));
        assertEquals("Jane", NameParts.compose("Jane", " "));
        assertEquals("Smith", NameParts.compose(null, "Smith"));
    }

    @Test
    void composeOnceNeverDoublesTheLastName() {
        assertEquals("Jane Smith", NameParts.composeOnce("Jane Smith", "Smith"));
        assertEquals("jane smith", NameParts.composeOnce("jane smith", "Smith"));
        assertEquals("Jane Smith", NameParts.composeOnce("Jane", "Smith"));
    }

    @Test
    void placeholderLastNamesMeanNoLastName() {
        assertTrue(NameParts.isPlaceholder("N/A"));
        assertTrue(NameParts.isPlaceholder(" na "));
        assertTrue(NameParts.isPlaceholder("-"));
        assertTrue(NameParts.isPlaceholder(null));
        assertFalse(NameParts.isPlaceholder("Na'vi"));
        assertEquals("Kremena", NameParts.composeOnce("Kremena", "N/A"));
        assertEquals("", new NameParts("Kremena", "N/A").last());
    }

    @Test
    void splitsAFullNameAtTheFirstSpace() {
        NameParts p = NameParts.splitFullName("  Mary Anne   Smith ");
        assertEquals("Mary", p.first());
        assertEquals("Anne Smith", p.last());
        assertEquals("", NameParts.splitFullName("Eleanor").last());
    }

    @Test
    void knownLastNameKeepsAMultiWordFirstNameWhole() {
        NameParts p = NameParts.withKnownLast("Mary Anne Smith", "Smith");
        assertEquals("Mary Anne", p.first());
        assertEquals("Smith", p.last());
        // Stored last name that the full name does not end with: the stored value wins.
        NameParts q = NameParts.withKnownLast("Ji Lee", "Youn Lee");
        assertEquals("Ji", q.first());
        assertEquals("Youn Lee", q.last());
        // Placeholder stored last name falls back to the plain split.
        assertEquals("Lee", NameParts.withKnownLast("Ji Lee", "N/A").last());
    }

    @Test
    void fieldRolesReadKeysAndLabels() {
        assertEquals(NameFieldRoles.Role.FIRST, NameFieldRoles.roleOf("full_name_inst_0bd9421e-2e74"));
        assertEquals(NameFieldRoles.Role.FIRST, NameFieldRoles.roleOf("name"));
        assertEquals(NameFieldRoles.Role.FIRST, NameFieldRoles.roleOf("First Name"));
        assertEquals(NameFieldRoles.Role.LAST, NameFieldRoles.roleOf("last_name_inst_abc"));
        assertEquals(NameFieldRoles.Role.LAST, NameFieldRoles.roleOf("LAST NAME"));
        assertEquals(NameFieldRoles.Role.NONE, NameFieldRoles.roleOf("practice_name_inst_abc"));
        assertEquals(NameFieldRoles.Role.LAST, NameFieldRoles.roleOf("custom_key", "Surname"));
    }
}
