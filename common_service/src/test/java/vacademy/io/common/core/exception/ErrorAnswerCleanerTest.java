package vacademy.io.common.core.exception;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

class ErrorAnswerCleanerTest {

    @Test
    void databaseTextIsReplacedAndTheOtherFieldsStay() {
        Object cleaned = ErrorAnswerCleaner.clean(Map.of(
                "error", "Failed to delete reply",
                "message", "could not execute statement [ERROR: relation \"x\" does not exist]",
                "code", 7));
        assertEquals(Map.of("error", "Failed to delete reply", "message", ClientErrorText.GENERIC, "code", 7), cleaned);
        assertEquals(ClientErrorText.GENERIC, ErrorAnswerCleaner.clean("Error: JDBC exception executing SQL"));
    }

    @Test
    void textWrittenForPeopleIsUnchanged() {
        Map<String, Object> body = Map.of("error", "Seats are full");
        assertSame(body, ErrorAnswerCleaner.clean(body));
        assertEquals("Error: Course not found", ErrorAnswerCleaner.clean("Error: Course not found"));
    }
}
