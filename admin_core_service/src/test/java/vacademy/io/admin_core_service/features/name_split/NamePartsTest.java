package vacademy.io.admin_core_service.features.name_split;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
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
    void readsASurnameFirstNameWrittenWithAComma() {
        NameParts p = NameParts.surnameFirst(" Smith ,  Mary Anne ");
        assertEquals("Mary Anne", p.first());
        assertEquals("Smith", p.last());
        assertEquals("Smith Mary Anne", NameParts.printed(" Smith ,  Mary Anne "));
    }

    @Test
    void anyOtherNameIsNotSurnameFirst() {
        assertNull(NameParts.surnameFirst("Mary Anne Smith"));
        assertNull(NameParts.surnameFirst("Smith, Mary, Anne"));
        assertNull(NameParts.surnameFirst("Smith,"));
        assertNull(NameParts.surnameFirst(", Mary"));
        assertNull(NameParts.surnameFirst("N/A, Mary"));
        assertNull(NameParts.surnameFirst(null));
        // Printed unchanged apart from the trim.
        assertEquals("Mary Anne Smith", NameParts.printed(" Mary Anne Smith "));
        assertEquals("Smith, Mary, Anne", NameParts.printed("Smith, Mary, Anne"));
        assertEquals("", NameParts.printed(null));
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
        // Stored last name the full name does not end with (an old lead-form answer, a changed
        // or misspelt surname): the account name wins.
        NameParts q = NameParts.withKnownLast("Ji Lee", "Youn Lee");
        assertEquals("Ji", q.first());
        assertEquals("Lee", q.last());
        NameParts clinic = NameParts.withKnownLast("GVC Norwood", "Admin");
        assertEquals("GVC", clinic.first());
        assertEquals("Norwood", clinic.last());
        // A one-word account name takes the stored last name.
        NameParts one = NameParts.withKnownLast("Sarah", "Duff");
        assertEquals("Sarah", one.first());
        assertEquals("Duff", one.last());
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
