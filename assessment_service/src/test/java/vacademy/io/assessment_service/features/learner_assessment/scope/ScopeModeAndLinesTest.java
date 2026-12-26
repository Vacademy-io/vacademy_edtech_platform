package vacademy.io.assessment_service.features.learner_assessment.scope;

import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.Arrays;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The switch of a rule reads off, log or enforce and anything else as log, and says at startup
 * what it read. A line with the same marker and parts is written once in ten minutes.
 */
class ScopeModeAndLinesTest {

    private static ScopeMode mode(String given) {
        return ScopeMode.read("some.rule.mode", given, LoggerFactory.getLogger(ScopeModeAndLinesTest.class));
    }

    @Test
    void theThreeWordsAreReadAsWritten() {
        assertThat(mode("off").off()).isTrue();
        assertThat(mode("off").enforces()).isFalse();
        assertThat(mode("log").off()).isFalse();
        assertThat(mode("log").enforces()).isFalse();
        assertThat(mode("enforce").off()).isFalse();
        assertThat(mode("enforce").enforces()).isTrue();
        assertThat(mode(" OFF ")).hasToString("off");
        assertThat(mode("Enforce\n")).hasToString("enforce");
        assertThat(mode("LOG")).hasToString("log");
    }

    @Test
    void anyOtherValueIsReadAsLog() {
        for (String given : Arrays.asList(null, "", " ", "on", "true", "false", "0", "enforced", "enforce!",
                "log,enforce", "of f", "disabled", "${ASSESSMENT_SOME_MODE}")) {
            ScopeMode read = mode(given);
            assertThat(read).as("given %s", given).hasToString("log");
            assertThat(read.off()).isFalse();
            assertThat(read.enforces()).isFalse();
        }
    }

    @Test
    void oneLineAtStartupNamesThePropertyAndTheValue() {
        try (ScopeFixtures.Lines lines = new ScopeFixtures.Lines(ScopeModeAndLinesTest.class)) {
            mode("enforce");
            mode("off");
            mode("log");
            mode("anything else");
            mode(null);
            assertThat(lines.all()).containsExactly(
                    "some.rule.mode=enforce",
                    "some.rule.mode=off",
                    "some.rule.mode=log",
                    "some.rule.mode=log (the value given is none of off, log, enforce)",
                    "some.rule.mode=log (the value given is none of off, log, enforce)");
        }
    }

    @Test
    void aLineIsWrittenOnceInTenMinutes() {
        AtomicLong now = new AtomicLong();
        ScopeLines lines = new ScopeLines(now::get);

        assertThat(lines.first("MARKER", "u-1", "reason")).isTrue();
        assertThat(lines.first("MARKER", "u-1", "reason")).isFalse();
        now.addAndGet(ScopeLines.WINDOW.toNanos() - 1);
        assertThat(lines.first("MARKER", "u-1", "reason")).isFalse();
        now.addAndGet(1);
        assertThat(lines.first("MARKER", "u-1", "reason")).isTrue();
        assertThat(lines.first("MARKER", "u-1", "reason")).isFalse();
    }

    @Test
    void anotherCallerMarkerOrReasonHasItsOwnLine() {
        ScopeLines lines = new ScopeLines();
        assertThat(lines.first("MARKER", "u-1", "reason")).isTrue();
        assertThat(lines.first("MARKER", "u-2", "reason")).isTrue();
        assertThat(lines.first("MARKER", "u-1", "other")).isTrue();
        assertThat(lines.first("OTHER_MARKER", "u-1", "reason")).isTrue();
        assertThat(lines.first("MARKER", "u-1")).isTrue();
        assertThat(lines.first("MARKER", "u-1", "reason")).isFalse();
        assertThat(lines.first("MARKER", "u-2", "reason")).isFalse();
    }

    @Test
    void whatIsRememberedIsBounded() {
        ScopeLines lines = new ScopeLines();
        for (int i = 0; i < ScopeLines.MAX_REMEMBERED * 2; i++) {
            lines.first("MARKER", "u-" + i);
        }
        assertThat(lines.remembered()).isPositive().isLessThanOrEqualTo(ScopeLines.MAX_REMEMBERED);
    }

    @Test
    void aLineCarriesAnIdOrAFixedWord() {
        assertThat(ScopeLines.safe("aaaaaaaa-0000-4000-8000-00000000000a")).isEqualTo("aaaaaaaa-0000-4000-8000-00000000000a");
        assertThat(ScopeLines.safe("u_1-B")).isEqualTo("u_1-B");
        assertThat(ScopeLines.safe(null)).isEqualTo("-");
        assertThat(ScopeLines.safe("")).isEqualTo("-");
        assertThat(ScopeLines.safe("  ")).isEqualTo("-");
        for (String text : new String[] {"someone@example.com", "two words", "u-1\nMARKER user=u-2", "+15550100",
                "a".repeat(65), "id=1", "naïve"}) {
            assertThat(ScopeLines.safe(text)).as(text).isEqualTo("invalid");
        }
    }

    @Test
    void anIdIsLettersDigitsAndDashes() {
        for (String id : new String[] {"aaaaaaaa-0000-4000-8000-00000000000a", "u_1-B", "a", "a".repeat(64)}) {
            assertThat(ScopeLines.isId(id)).as(id).isTrue();
        }
        for (String text : new String[] {null, "", " ", "att 1", " att-1", "att-1\n", "att\0-1", "a".repeat(65), "naïve"}) {
            assertThat(ScopeLines.isId(text)).as("%s", text).isFalse();
        }
    }

    /** origin of the request, the word a line carries. */
    @Test
    void theOriginOfARequestTellsAnInstalledAppFromTheWebsite() {
        String[][] expected = {
                {"https://localhost", "installed"},
                {"http://localhost", "installed"},
                {"https://localhost:8100", "installed"},
                {"capacitor://localhost", "installed"},
                {"capacitor-electron://-", "installed"},
                {"https://learn.example.com", "web"},
                {" HTTPS://Learn.Example.Com ", "web"},
                {"https://localhost.example.com", "web"},
                {null, "-"},
                {"", "-"},
                {" ", "-"},
                {"null", "-"},
        };
        try {
            for (String[] row : expected) {
                MockHttpServletRequest request = new MockHttpServletRequest();
                if (row[0] != null) {
                    request.addHeader("Origin", row[0]);
                }
                RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
                assertThat(ScopeLines.app()).as("origin %s", row[0]).isEqualTo(row[1]);
            }
        } finally {
            RequestContextHolder.resetRequestAttributes();
        }
        assertThat(ScopeLines.app()).as("outside a request").isEqualTo("-");
    }
}
