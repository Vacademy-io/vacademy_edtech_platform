package vacademy.io.admin_core_service.features.payments.util;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RazorpayCustomerNameTest {

    private static void assertName(String expected, String input) {
        assertEquals(expected, RazorpayCustomerName.from(input), "input: " + input);
    }

    @Test
    void validNamesPassThroughUnchanged() {
        assertName("Rahul Kumar", "Rahul Kumar");
        assertName("Dr. A.K. O'Brien-Rao", "Dr. A.K. O'Brien-Rao");
        assertName("Asha (Batch 2)", "Asha (Batch 2)");
        assertName("user_1@home/b", "user_1@home/b");
    }

    @Test
    void accentedAndStyledLettersBecomePlain() {
        assertName("Jose Munoz", "José Muñoz");
        // full-width letters
        assertName("Ravi", "Ｒａｖｉ");
        assertName("D'Souza Anne-Marie", "D’Souza Anne–Marie");
    }

    @Test
    void disallowedCharactersAreRemovedAndSpacesCollapsed() {
        assertName("Kumar Rahul", "Kumar,Rahul");
        assertName("Rahul Priya", "Rahul & Priya");
        assertName("Neha Singh", "  Neha 😊   Singh ✨ ");
        assertName("Amit Shah", "Am​it Shah");
        assertName("Sharma", "राहुल Sharma");
    }

    @Test
    void invalidFirstAndLastCharactersAreTrimmed() {
        assertName("Rahul", "-Rahul-");
        assertName("Rahul", "_'Rahul' /");
        assertName("Rahul K.", "Rahul K.");
        assertName("Rahul (K)", "Rahul (K)");
    }

    @Test
    void longNamesAreCutToFiftyAndStillEndValidly() {
        assertName("A".repeat(50), "A".repeat(80));
        assertName("A".repeat(49), "A".repeat(49) + " Kumar");
    }

    @Test
    void tooLittleLeftFallsBack() {
        assertName("Student", null);
        assertName("Student", "");
        assertName("Student", "Om");
        assertName("Student", "राहुल शर्मा");
        assertName("Student", "😊😊😊");
    }
}
