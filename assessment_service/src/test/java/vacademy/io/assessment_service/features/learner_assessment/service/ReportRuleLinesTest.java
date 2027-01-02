package vacademy.io.assessment_service.features.learner_assessment.service;

import com.github.benmanes.caffeine.cache.Cache;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static vacademy.io.assessment_service.features.learner_assessment.service.ReportRuleFixtures.assessment;

/**
 * What the learner report rules share: a switch is off, log or enforce and anything else is log;
 * a line carries ids and plain words only; the same line is written once in ten minutes and the
 * keys kept for that are bounded; a test without an end, or with the far one, has none.
 */
class ReportRuleLinesTest {

    @Test
    void aSwitchIsOffLogOrEnforceAndAnythingElseIsLog() {
        Map<String, String> readAs = new LinkedHashMap<>();
        readAs.put("off", "off");
        readAs.put(" OFF ", "off");
        readAs.put("Off", "off");
        readAs.put("log", "log");
        readAs.put(" Log", "log");
        readAs.put("enforce", "enforce");
        readAs.put("ENFORCE", "enforce");
        readAs.put(" Enforce\t", "enforce");
        readAs.put("", "log");
        readAs.put("  ", "log");
        readAs.put(null, "log");
        readAs.put("enforced", "log");
        readAs.put("on", "log");
        readAs.put("true", "log");
        readAs.put("false", "log");
        readAs.put("0", "log");
        readAs.put("disabled", "log");
        readAs.put("${ASSESSMENT_RESULT_BEFORE_END_MODE}", "log");
        readAs.forEach((given, expected) ->
                assertThat(ReportRuleLines.mode(given)).as("value [%s]", given).isEqualTo(expected));
    }

    @Test
    void anIdIsWrittenOnlyWhenItIsAnId() {
        assertThat(ReportRuleLines.id("3f2c9a10-77aa-4c1e-9d0b-5b1f0c2d7e11")).isEqualTo("3f2c9a10-77aa-4c1e-9d0b-5b1f0c2d7e11");
        assertThat(ReportRuleLines.id("as_1-b")).isEqualTo("as_1-b");
        assertThat(ReportRuleLines.id(null)).isEqualTo("-");
        assertThat(ReportRuleLines.id("")).isEqualTo("-");
        assertThat(ReportRuleLines.id("   ")).isEqualTo("-");
        for (String notAnId : new String[] {"a b", "someone@example.com", "id\nuser=other", "a=b", "x".repeat(65),
                "id;drop", "ä", "+911234567890"}) {
            assertThat(ReportRuleLines.id(notAnId)).as(notAnId).isEqualTo("invalid");
        }
        assertThat(ReportRuleLines.id("x".repeat(64))).isEqualTo("x".repeat(64));
    }

    @Test
    void anIdHasLettersDigitsHyphensAndUnderscoresAndAtMostSixtyFourOfThem() {
        for (String id : new String[] {"3f2c9a10-77aa-4c1e-9d0b-5b1f0c2d7e11", "as_1-b", "7", "x".repeat(64)}) {
            assertThat(ReportRuleLines.isId(id)).as(id).isTrue();
        }
        for (String notAnId : new String[] {null, "", " ", "as-1 ", "as-1\n", "as-1\0", "a%b", "as-1,as-2", "x".repeat(65)}) {
            assertThat(ReportRuleLines.isId(notAnId)).as("[%s]", notAnId).isFalse();
        }
    }

    @Test
    void aStoredWordIsWrittenOnlyWhenItIsAPlainWord() {
        assertThat(ReportRuleLines.word("LIVE")).isEqualTo("LIVE");
        assertThat(ReportRuleLines.word("AUTO_AFTER_ASSESSMENT_END")).isEqualTo("AUTO_AFTER_ASSESSMENT_END");
        assertThat(ReportRuleLines.word(null)).isEqualTo("-");
        assertThat(ReportRuleLines.word(" ")).isEqualTo("-");
        for (String notAWord : new String[] {"two words", "LIVE\nmode=enforce", "a-b", "x".repeat(41), "name@example.com"}) {
            assertThat(ReportRuleLines.word(notAWord)).as(notAWord).isEqualTo("other");
        }
    }

    @Test
    void theSameLineIsWrittenOnceInTenMinutes() {
        AtomicLong nanos = new AtomicLong();
        ReportRuleLines lines = new ReportRuleLines(nanos::get);

        assertThat(lines.first("detail", "att-1")).isTrue();
        assertThat(lines.first("detail", "att-1")).isFalse();
        // Another route, another attempt and another reason are lines of their own.
        assertThat(lines.first("pdf", "att-1")).isTrue();
        assertThat(lines.first("detail", "att-2")).isTrue();
        assertThat(lines.first("detail", "att-1", "held")).isTrue();

        nanos.addAndGet(Duration.ofMinutes(9).plusSeconds(59).toNanos());
        assertThat(lines.first("detail", "att-1")).isFalse();
        nanos.addAndGet(Duration.ofSeconds(2).toNanos());
        assertThat(lines.first("detail", "att-1")).isTrue();
        assertThat(lines.first("detail", "att-1")).isFalse();
    }

    @Test
    void theKeysKeptAreBounded() {
        ReportRuleLines lines = new ReportRuleLines();
        for (int i = 0; i < 30_000; i++) {
            lines.first("detail", "att-" + i);
        }
        @SuppressWarnings("unchecked")
        Cache<String, Boolean> written = (Cache<String, Boolean>) ReflectionTestUtils.getField(lines, "written");
        assertThat(written).isNotNull();
        written.cleanUp();
        assertThat(written.estimatedSize()).isPositive().isLessThanOrEqualTo(10_000);
    }

    @Test
    void whatCouldNotBeDecidedIsWrittenOnceInTenMinutesForAKindOfErrorWithoutItsText() {
        AtomicLong nanos = new AtomicLong();
        ReportRuleLines lines = new ReportRuleLines(nanos::get);
        Logger log = mock(Logger.class);
        String text = "{} could not be decided: {}";
        for (int i = 0; i < 20; i++) {
            lines.failed(log, "assessment.some-rule.mode", new QueryTimeoutException("select ... someone@example.com"));
        }
        verify(log, times(1)).warn(text, "assessment.some-rule.mode", "QueryTimeoutException");
        lines.failed(log, "assessment.some-rule.mode", new IllegalStateException("other"));
        verify(log, times(1)).warn(text, "assessment.some-rule.mode", "IllegalStateException");
        nanos.addAndGet(Duration.ofMinutes(10).plusSeconds(1).toNanos());
        lines.failed(log, "assessment.some-rule.mode", new QueryTimeoutException("again"));
        verify(log, times(2)).warn(text, "assessment.some-rule.mode", "QueryTimeoutException");
        verifyNoMoreInteractions(log);
    }

    @Test
    void aTestEndsAtItsEndTimeUnlessThatIsMissingOrTheFarOne() {
        Date end = Date.from(Instant.parse("2026-12-23T10:00:00Z"));
        assertThat(ReportRuleLines.end(assessment("as-1", "EXAM", null, end))).isEqualTo(end);
        assertThat(ReportRuleLines.end(assessment("as-1", "EXAM", null, null))).isNull();
        assertThat(ReportRuleLines.end(assessment("as-1", "PRACTICE", null, ReportRuleFixtures.NEVER))).isNull();
        assertThat(ReportRuleLines.end(null)).isNull();
    }
}
