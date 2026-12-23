package vacademy.io.admin_core_service.features.workflow.util;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.util.RawValue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import vacademy.io.admin_core_service.features.workflow.dto.execution_log.WhatsAppExecutionDetails;
import vacademy.io.admin_core_service.features.workflow.enums.NodeType;
import vacademy.io.common.auth.dto.UserDTO;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * An entry of an automation's log shows a mask in place of a password, however deep it stands, and every
 * other value exactly as it is written without this class.
 */
class LoggedValuesTest {

    private static final String PASSWORD = "Sunny#4821";

    /** The mapper the service runs with: Spring Boot's own. */
    private final ObjectMapper mapper = Jackson2ObjectMapperBuilder.json()
            .featuresToDisable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS).build();

    @ParameterizedTest
    @CsvSource({"password,true", "PASSWORD,true", "user_password,true", "userPassword,true", "your_password,true",
            "guardian_password,true", "parentPassword,true", "' password ',true", "new password,true",
            "login_pwd,true", "student_class_password,true", "classroom_password,true", "zoomers_password,true",
            "myZoomPassword,true", "passwd,true", "passcode,true", "pass,true", "user_pass,true",
            "loginPasscode,true", "USER-PASSWD,true",
            "reset_password_link,false", "password_hint,false", "username,false", "trespass,false",
            "compass,false", "pass_type,false", "passport,false", "meeting_password,false",
            "live_class_password,false", "class_password,false", "session_password,false", "zoomPassword,false",
            "zoompassword,false", "liveclasspassword,false", "webinar_pwd,false", "room_password,false",
            "zoom_passcode,false", "meetingPasscode,false", "'',false", ",false"})
    void theNamesOfPasswords(String name, boolean expected) {
        assertEquals(expected, LoggedValues.isPassword(name));
    }

    @Test
    void aPasswordIsMaskedAtEveryLevel() throws Exception {
        UserDTO asha = new UserDTO();
        asha.setId("u-1");
        asha.setPassword(PASSWORD);
        Map<String, Object> entry = fields(
                "password", PASSWORD,
                "user", fields("name", "Asha", "user_password", PASSWORD, "meeting_password", "room-7"),
                "batches", List.of(fields("name", "A", "students", List.of(
                        fields("userPassword", PASSWORD, "city", "Pune"), List.of(fields("pass", 4821))))),
                "tree", mapper.readTree("{\"guardian\": {\"login_pwd\": \"" + PASSWORD + "\", \"age\": 41}}"));

        assertEquals("{\"password\":\"[REDACTED]\","
                + "\"user\":{\"name\":\"Asha\",\"user_password\":\"[REDACTED]\",\"meeting_password\":\"room-7\"},"
                + "\"batches\":[{\"name\":\"A\",\"students\":["
                + "{\"userPassword\":\"[REDACTED]\",\"city\":\"Pune\"},[{\"pass\":\"[REDACTED]\"}]]}],"
                + "\"tree\":{\"guardian\":{\"login_pwd\":\"[REDACTED]\",\"age\":41}}}", LoggedValues.json(mapper, entry));

        // An object is written as before but for its password.
        assertEquals(mapper.writeValueAsString(List.of(asha)).replace(PASSWORD, "[REDACTED]"),
                LoggedValues.json(mapper, List.of(asha)));
    }

    @Test
    void everyOtherValueIsWrittenAsItIs() throws Exception {
        Map<String, Object> entry = fields(
                "amount", new BigDecimal("1500.00"), "small", new BigDecimal("1E-9"), "huge", new BigInteger("9".repeat(40)),
                "float", 0.1f, "double", 0.1d, "third", 1d / 3, "whole", 3.0d, "nan", Double.NaN, "int", 7,
                "short", (short) 7, "long", Long.MAX_VALUE, "yes", true, "nothing", null, "letter", 'x',
                "text", "line one\nline \"two\" \\ \t नमस्ते 😀 \u2028 </script>", "empty", "",
                "at", Instant.parse("2026-12-23T09:30:00.123456Z"), "day", LocalDate.of(2026, 12, 23),
                "dateTime", LocalDateTime.of(2026, 12, 23, 9, 30), "date", new Date(1_766_482_200_123L),
                "id", UUID.fromString("7b1f6a1e-0c5f-4b8e-9a51-0b2f7f3f9f10"), "bytes", new byte[] {1, 2, 3},
                "type", NodeType.SEND_WHATSAPP, "array", new int[] {1, 2}, "list", Arrays.asList(1, null, List.of(), Map.of()),
                "tree", mapper.readTree("{\"n\": 1.50, \"list\": [null, {}], \"big\": 12345678901234567890}"),
                "raw", new RawValue("{\"a\": 1}"), "user", new UserDTO(), "1", "one", "2", "two",
                "details", WhatsAppExecutionDetails.builder().successCount(1).failedMessages(List.of(
                        WhatsAppExecutionDetails.FailedMessage.builder().index(3).itemData(List.of("a")).build())).build(),
                "zoom_password", "room-7", "password_hint", "the first pet", "passport", "P123");

        assertEquals(mapper.writeValueAsString(entry), LoggedValues.json(mapper, entry));
        assertEquals("null", LoggedValues.json(mapper, null));
        assertEquals("\"text\"", LoggedValues.json(mapper, "text"));
    }

    @Test
    void noValueYesAndNoAreShown() throws Exception {
        assertEquals("{\"password\":null,\"autoGeneratePassword\":true,\"showPassword\":false}", LoggedValues.json(mapper,
                fields("password", null, "autoGeneratePassword", true, "showPassword", false)));
    }

    @Test
    void aMapOrAListUnderThatNameIsMaskedWhole() throws Exception {
        assertEquals("{\"password\":\"[REDACTED]\",\"passwd\":\"[REDACTED]\",\"after\":1}", LoggedValues.json(mapper,
                fields("password", fields("value", PASSWORD, "more", List.of(PASSWORD)), "passwd", List.of(PASSWORD), "after", 1)));
    }

    // A WhatsApp template's values are numbered: {"1": the name, "2": the login name, "3": the password}.
    @Test
    void aNumberedValueIsMaskedWhenItIsThePassword() throws Exception {
        Map<String, Object> item = fields("name", "Asha", "user_name", "asha21", "pin_code", 411001, "password", PASSWORD);

        assertEquals("{\"templateVars\":{\"1\":\"Asha\",\"2\":\"asha21\",\"3\":\"[REDACTED]\"},"
                + "\"itemData\":{\"name\":\"Asha\",\"user_name\":\"asha21\",\"pin_code\":411001,\"password\":\"[REDACTED]\"}}",
                LoggedValues.json(mapper, fields("templateVars", fields("1", "Asha", "2", "asha21", "3", PASSWORD), "itemData", item)));

        // Other fields go by their name, also when the value is the same: here a phone number is the password.
        assertEquals("{\"mobile\":\"919876543210\",\"1\":\"[REDACTED]\",\"password\":\"[REDACTED]\"}", LoggedValues.json(mapper,
                fields("mobile", "919876543210", "1", "919876543210", "password", "919876543210")));
        // An empty password is no password to look for.
        assertEquals("{\"1\":\"\",\"password\":\"[REDACTED]\"}", LoggedValues.json(mapper, fields("1", "", "password", "")));
    }

    // A step can hold the values of a template as a list, and a provider writes each one as
    // {"type": "text", "text": the value}.
    @Test
    void aValueInAListIsMaskedWhenItIsThePassword() throws Exception {
        Map<String, Object> user = fields("id", "u-1", "name", "Asha", "password", PASSWORD);
        String shownUser = "\"user\":{\"id\":\"u-1\",\"name\":\"Asha\",\"password\":\"[REDACTED]\"}";

        assertEquals("{\"params\":[\"Asha\",\"[REDACTED]\"]," + shownUser + "}",
                LoggedValues.json(mapper, fields("params", List.of("Asha", PASSWORD), "user", user)));
        assertEquals("{\"components\":[{\"type\":\"body\",\"parameters\":[{\"type\":\"text\",\"text\":\"Asha\"},"
                + "{\"type\":\"text\",\"text\":\"[REDACTED]\"}]}]," + shownUser + "}",
                LoggedValues.json(mapper, fields("components", List.of(fields("type", "body", "parameters", List.of(
                        fields("type", "text", "text", "Asha"), fields("type", "text", "text", PASSWORD)))), "user", user)));
        // Only a text that is the password itself: not a longer one, a number or a field with a name of its own.
        assertEquals("{\"params\":[\"Asha\",\"" + PASSWORD + "!\",\"[REDACTED]\",4821,{\"label\":\"" + PASSWORD + "\"}],"
                + "\"password\":\"[REDACTED]\"}", LoggedValues.json(mapper, fields(
                        "params", List.of("Asha", PASSWORD + "!", PASSWORD, 4821, fields("label", PASSWORD)), "password", PASSWORD)));
        // In a list of lists, in a tree, and in an entry that was stored with it.
        assertEquals("{\"rows\":[[\"Asha\",\"[REDACTED]\"],[7,null,true]]," + shownUser + "}",
                LoggedValues.json(mapper, fields("rows", List.of(List.of("Asha", PASSWORD), Arrays.asList(7, null, true)), "user", user)));
        String stored = "{\"params\":[\"Asha\",\"" + PASSWORD + "\"],\"user\":{\"password\":\"" + PASSWORD + "\"}}";
        assertEquals("{\"params\":[\"Asha\",\"[REDACTED]\"],\"user\":{\"password\":\"[REDACTED]\"}}",
                LoggedValues.json(mapper, mapper.readTree(stored)));
        assertEquals(mapper.readTree(stored.replace(PASSWORD, "[REDACTED]")), LoggedValues.read(mapper, stored));
    }

    @Test
    void aListWithoutAPasswordIsWrittenAsItIs() throws Exception {
        List<Object> values = List.of("Asha", PASSWORD, fields("type", "text", "text", PASSWORD));

        // Nobody of the entry has this value as a password.
        for (Map<String, Object> user : List.of(fields("name", "Asha"), fields("name", "Asha", "password", "another-9"),
                fields("name", "Asha", "password", null), fields("name", "Asha", "zoom_password", PASSWORD))) {
            Map<String, Object> entry = fields("params", values, "text", PASSWORD, "user", user);

            assertEquals(mapper.writeValueAsString(entry).replace("another-9", "[REDACTED]"), LoggedValues.json(mapper, entry));
        }
    }

    // Bytes, and a value that is written as it is, have no text to compare.
    @Test
    void aValueWithoutTextUnderThatNameIsMasked() throws Exception {
        assertEquals("{\"name\":\"Asha\",\"password\":\"[REDACTED]\"}",
                LoggedValues.json(mapper, fields("name", "Asha", "password", new byte[] {1, 2, 3})));
        assertEquals("{\"passwd\":\"[REDACTED]\",\"after\":1}",
                LoggedValues.json(mapper, fields("passwd", new RawValue("\"" + PASSWORD + "\""), "after", 1)));
        assertEquals("{\"guardian\":{\"login_pwd\":\"[REDACTED]\",\"age\":41}}", LoggedValues.json(mapper,
                mapper.createObjectNode().set("guardian", mapper.createObjectNode().put("login_pwd", new byte[] {1, 2, 3}).put("age", 41))));

        // The passwords of the same entry that have a text are found as without it.
        assertEquals("{\"1\":\"[REDACTED]\",\"key\":{\"password\":\"[REDACTED]\"},\"user\":{\"password\":\"[REDACTED]\"}}",
                LoggedValues.json(mapper, fields("1", PASSWORD, "key", fields("password", new byte[] {1, 2, 3}),
                        "user", fields("password", PASSWORD))));
    }

    @Test
    void aMapOrAListThatHoldsItselfIsAnErrorTheLogCanHandle() {
        Map<String, Object> map = fields("name", "Asha");
        map.put("self", map);
        List<Object> list = new ArrayList<>();
        list.add(fields("list", list));

        assertThrows(JsonProcessingException.class, () -> LoggedValues.json(mapper, map));
        assertThrows(JsonProcessingException.class, () -> LoggedValues.json(mapper, list));
        assertThrows(JsonProcessingException.class, () -> LoggedValues.json(mapper,
                WhatsAppExecutionDetails.FailedMessage.builder().itemData(map).build()));
    }

    @Test
    void anEntryStoredWithAPasswordIsReadWithTheMask() throws Exception {
        String stored = "{\"inputContext\":{\"fee\":1500.00,\"user\":{\"password\":\"" + PASSWORD + "\",\"name\":\"Asha\"}}}";

        assertEquals(mapper.readTree(stored.replace(PASSWORD, "[REDACTED]")), LoggedValues.read(mapper, stored));
        String plain = "{\"a\":[1,2.50,1e3,\"x\",null,true,{\"zoom_password\":\"room-7\"}],\"skipReason\":\"no \\\"list\\\"\"}";
        assertEquals(mapper.readTree(plain), LoggedValues.read(mapper, plain));
        assertThrows(JsonProcessingException.class, () -> LoggedValues.read(mapper, "{\"cut\": "));
    }

    @Test
    void anAnswerOfAnotherSystem() {
        Object answer = fields("user", fields("id", 7, "password", PASSWORD), "all", Arrays.asList(null, "x",
                fields("pwd", PASSWORD, "createpassword", true, "passwd", null)));

        assertEquals("{user={id=7, password=[REDACTED]}, all=[null, x, {pwd=[REDACTED], createpassword=true, passwd=null}]}",
                LoggedValues.withoutPasswords(answer).toString());
        Object plain = fields("id", 7, "list", Arrays.asList(1.5, null, fields("meeting_password", "room-7")));
        assertEquals(plain, LoggedValues.withoutPasswords(plain));
        assertEquals(plain.toString(), LoggedValues.withoutPasswords(plain).toString());
        assertEquals("not JSON", LoggedValues.withoutPasswords("not JSON"));
        assertNull(LoggedValues.withoutPasswords(null));
    }

    @Test
    void anAnswerAsDeepAsJsonIsRead() throws Exception {
        String answer = "[".repeat(998) + "{\"password\":\"" + PASSWORD + "\"}" + "]".repeat(998);
        Object read = mapper.readValue(answer, Object.class);
        String[] shown = new String[1];
        Thread step = new Thread(null, () -> shown[0] = LoggedValues.withoutPasswords(read).toString(), "step", 1 << 20);
        step.start();
        step.join();

        assertEquals("[".repeat(998) + "{password=[REDACTED]}" + "]".repeat(998), shown[0]);
        assertThrows(JsonProcessingException.class, () -> mapper.readValue("[[" + answer + "]]", Object.class));
    }

    @Test
    void aTextThatQuotesFields() throws Exception {
        String inside = mapper.writeValueAsString(Map.of("password", "a\"b\\"));
        String twice = mapper.writeValueAsString(Map.of("sent", inside));
        for (String[] each : new String[][] {
                {"400 Bad Request: \"{\"id\":7,\"password\":\"kestrel-42\"}\"", "400 Bad Request: \"{\"id\":7,\"password\":\"[REDACTED]\"}\""},
                {"\"{<EOL>  \"login_pwd\" :<EOL>  \"k 42\"<EOL>}\"", "\"{<EOL>  \"login_pwd\" :<EOL>  \"[REDACTED]\"<EOL>}\""},
                {"{'password' => 'kestrel-42', 'n' => 1}", "{'password' => '[REDACTED]', 'n' => 1}"},
                {"{\"password\":\"a\\\"b\\\\\",\"n\":1}", "{\"password\":\"[REDACTED]\",\"n\":1}"},
                {"{\"password\":4821,\"n\":1}", "{\"password\":\"[REDACTED]\",\"n\":1}"},
                {"{\"password\":{\"old\":\"a}b\",\"new\":[\"c\"]},\"n\":1}", "{\"password\":\"[REDACTED]\",\"n\":1}"},
                {"{\"password\":\"kestrel-4... (900 bytes)", "{\"password\":\"[REDACTED]\""},
                {inside, "{\"password\":\"[REDACTED]\"}"},
                {twice, "{\"sent\":\"{\\\"password\\\":\\\"[REDACTED]\\\"}\"}"}}) {
            assertEquals(each[1], LoggedValues.text(each[0]));
            assertEquals(each[1], LoggedValues.text(each[1]), "a second time");
        }
        for (String same : List.of("", "no such user", "Invalid password: you must provide a password",
                "{\"password\":null,\"autoGeneratePassword\":true}", "{\"zoom_password\":\"meet-1\"}",
                "{\"type\":\"password\",\"value\":\"x\"}", "{\"password\":", "#ctx['password'] != null")) {
            assertEquals(same, LoggedValues.text(same));
        }
        assertNull(LoggedValues.text(null));

        // In an entry: a text that quotes one, and texts that quote none.
        assertEquals("{\"message\":\"{\\\"password\\\":\\\"[REDACTED]\\\"}\",\"list\":[\"'pwd': '[REDACTED]'\",\"passed\"]}",
                LoggedValues.json(mapper, fields("message", "{\"password\":\"kestrel-42\"}", "list", List.of("'pwd': 'k-42'", "passed"))));
    }

    @Test
    void theTimeForATextGoesWithItsLength() {
        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
            for (String part : List.of("\\", "\"", "\"a", "\"password\":", "\"password\":\"x\\\"", "{\"password\":{\"a\":\"", "\\\"password\\\":\\\"x",
                    "\"" + "a".repeat(64), "\"a\" <EOL>")) {
                LoggedValues.text("pass" + part.repeat(1_000_000 / part.length()));
            }
        });
    }

    @Test
    void anErrorForALogLine() {
        Exception plain = new IllegalStateException("no such user", new IllegalArgumentException("passed nothing"));
        assertSame(plain, LoggedValues.printed(plain));

        Exception quoting = new IllegalStateException("step failed", new IllegalArgumentException("{\"password\":\"kestrel-42\"}"));
        Throwable printed = LoggedValues.printed(quoting);
        assertEquals("java.lang.IllegalStateException: step failed", printed.getMessage());
        assertEquals("java.lang.IllegalArgumentException: {\"password\":\"[REDACTED]\"}", printed.getCause().getMessage());
        assertArrayEquals(quoting.getStackTrace(), printed.getStackTrace());
        assertArrayEquals(quoting.getCause().getStackTrace(), printed.getCause().getStackTrace());
    }

    @Test
    void aLogLineNamesThePersonAndTheFields() {
        UserDTO user = new UserDTO();
        user.setId("u-1");
        user.setEmail("asha@example.com");

        assertEquals("id=u-1", LoggedValues.about(user));
        assertEquals("id=u-1, fields=[userId, id, password]",
                LoggedValues.about(fields("userId", "u-1", "id", "row-9", "password", PASSWORD)));
        assertEquals("id=u-2, fields=[user_id]", LoggedValues.about(fields("user_id", "u-2")));
        assertEquals("id=row-9, fields=[id, userId]", LoggedValues.about(fields("id", "row-9", "userId", null)));
        assertEquals("id=null, fields=[email]", LoggedValues.about(fields("email", "asha@example.com")));
        assertEquals("String", LoggedValues.about("asha@example.com"));
        assertEquals("null", LoggedValues.about(null));
    }

    private static Map<String, Object> fields(Object... namesAndValues) {
        Map<String, Object> fields = new LinkedHashMap<>();
        for (int i = 0; i < namesAndValues.length; i += 2) fields.put((String) namesAndValues[i], namesAndValues[i + 1]);
        return fields;
    }
}
