package vacademy.io.assessment_service.features.assessment.service;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.AppenderBase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import vacademy.io.assessment_service.features.assessment.entity.StudentAttempt;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static vacademy.io.assessment_service.features.assessment.service.AttemptJsonRig.ABSENT;
import static vacademy.io.assessment_service.features.assessment.service.AttemptJsonRig.CHOICE_MARKING;
import static vacademy.io.assessment_service.features.assessment.service.AttemptJsonRig.choiceKey;
import static vacademy.io.assessment_service.features.assessment.service.AttemptJsonRig.number;
import static vacademy.io.assessment_service.features.assessment.service.AttemptJsonRig.options;
import static vacademy.io.assessment_service.features.assessment.service.AttemptJsonRig.paper;
import static vacademy.io.assessment_service.features.assessment.service.AttemptJsonRig.questionEntry;
import static vacademy.io.assessment_service.features.assessment.service.AttemptJsonRig.sectionEntry;

/**
 * What a saved paper may contain when marks are computed from it: sections of the attempt's own
 * test, once each, and the questions of each section, once each. Every case is run in enforce
 * mode, in log mode and in off mode (and with the component absent), on the save path and on the
 * hand-in path. In log and off mode, and without the component, the paper is marked as sent;
 * those rows and totals are spelt out by hand in each test.
 *
 * <p>The paper: the attempt's test holds section s1 (q1, q2) and section s2 (q3); another test
 * holds section x1 (q7, q8). Every question is a single-choice question worth 4, with 1 off for
 * a wrong answer, and option o-a is the right one.
 */
class StudentAttemptServiceAttemptJsonTest {

    private static final String RIGHT = options("MCQS", "o-a");
    private static final String WRONG = options("MCQS", "o-b");

    private static final List<String> EVERY_MODE = List.of(ABSENT, "off", "log", "enforce");
    /** The modes in which the paper is marked as sent. */
    private static final List<String> AS_SENT = List.of(ABSENT, "off", "log");

    private final List<AttemptJsonRig> rigs = new ArrayList<>();

    @AfterEach
    void releaseLogs() {
        rigs.forEach(AttemptJsonRig::close);
    }

    private AttemptJsonRig rig(String mode) {
        AttemptJsonRig rig = new AttemptJsonRig(mode);
        rigs.add(rig);
        rig.ownSection("s1");
        rig.ownSection("s2");
        rig.otherSection("x1");
        for (String[] held : new String[][]{{"s1", "q1"}, {"s1", "q2"}, {"s2", "q3"}, {"x1", "q7"}, {"x1", "q8"}}) {
            rig.map(held[0], held[1], CHOICE_MARKING, choiceKey("MCQS", "o-a"));
        }
        return rig;
    }

    private static boolean writesLines(String mode) {
        return "log".equals(mode) || "enforce".equals(mode);
    }

    private static String outsideTest(String route, int named, int notOfTest, int notOfSection, String mode) {
        return "ATTEMPT_JSON_OUTSIDE_TEST route=" + route + " attempt=attempt-1 assessment=test-1 sections_named="
                + named + " sections_not_of_test=" + notOfTest + " questions_not_of_section=" + notOfSection
                + " sections_removed=0 mode=" + mode;
    }

    private static String repeated(String route, int sections, int questions, String mode) {
        return "ATTEMPT_JSON_REPEATED route=" + route + " attempt=attempt-1 assessment=test-1 repeated_sections="
                + sections + " repeated_questions=" + questions + " repeated_options=0 mode=" + mode;
    }

    private static String typeDiffers(String route, int questions, String mode) {
        return "ATTEMPT_JSON_TYPE_DIFFERS route=" + route + " attempt=attempt-1 assessment=test-1 questions="
                + questions + " mode=" + mode;
    }

    // ------------------------------------------------------------------ a section of another test

    private static final String WITH_ANOTHER_TESTS_SECTION = paper(
            sectionEntry("s1", questionEntry("q1", RIGHT), questionEntry("q2", WRONG)),
            sectionEntry("x1", questionEntry("q7", RIGHT), questionEntry("q8", RIGHT)));

    @Test
    @DisplayName("a section of another test, enforce: no row is written for it and it adds nothing to the total")
    void sectionOfAnotherTest_enforce() {
        AttemptJsonRig onSave = rig("enforce");
        StudentAttempt saved = onSave.save(WITH_ANOTHER_TESTS_SECTION);
        assertThat(onSave.writtenBriefly()).containsExactly("q1@s1=4.0/CORRECT", "q2@s1=-1.0/INCORRECT");
        assertThat(saved.getTotalMarks()).isEqualTo(3.0);
        assertThat(onSave.lines()).containsExactly(outsideTest("update", 2, 1, 0, "enforce"));

        AttemptJsonRig onHandIn = rig("enforce");
        StudentAttempt handedIn = onHandIn.handIn(WITH_ANOTHER_TESTS_SECTION);
        assertThat(onHandIn.writtenBriefly()).containsExactly("q1@s1=4.0/CORRECT", "q2@s1=-1.0/INCORRECT");
        assertThat(handedIn.getTotalMarks()).isEqualTo(3.0);
        assertThat(handedIn.getResultMarks()).isEqualTo(3.0);
        assertThat(handedIn.getResultStatus()).isEqualTo("COMPLETED");
        assertThat(onHandIn.lines()).containsExactly(outsideTest("submit", 2, 1, 0, "enforce"));
    }

    @Test
    @DisplayName("a section of another test, log: marked as sent, and the line")
    void sectionOfAnotherTest_log() {
        AttemptJsonRig onSave = rig("log");
        StudentAttempt saved = onSave.save(WITH_ANOTHER_TESTS_SECTION);
        assertThat(onSave.writtenBriefly()).containsExactly(
                "q1@s1=4.0/CORRECT", "q2@s1=-1.0/INCORRECT", "q7@x1=4.0/CORRECT", "q8@x1=4.0/CORRECT");
        assertThat(saved.getTotalMarks()).isEqualTo(11.0);
        assertThat(onSave.lines()).containsExactly(outsideTest("update", 2, 1, 0, "log"));

        AttemptJsonRig onHandIn = rig("log");
        StudentAttempt handedIn = onHandIn.handIn(WITH_ANOTHER_TESTS_SECTION);
        assertThat(onHandIn.writtenBriefly()).containsExactly(
                "q1@s1=4.0/CORRECT", "q2@s1=-1.0/INCORRECT", "q7@x1=4.0/CORRECT", "q8@x1=4.0/CORRECT");
        assertThat(handedIn.getTotalMarks()).isEqualTo(11.0);
        assertThat(handedIn.getResultMarks()).isEqualTo(11.0);
        assertThat(handedIn.getResultStatus()).isEqualTo("COMPLETED");
        assertThat(onHandIn.lines()).containsExactly(outsideTest("submit", 2, 1, 0, "log"));
    }

    @Test
    @DisplayName("a section of another test, off and absent: marked as sent, and no line")
    void sectionOfAnotherTest_off() {
        for (String mode : List.of("off", ABSENT)) {
            AttemptJsonRig onSave = rig(mode);
            StudentAttempt saved = onSave.save(WITH_ANOTHER_TESTS_SECTION);
            assertThat(onSave.writtenBriefly()).as(mode).containsExactly(
                    "q1@s1=4.0/CORRECT", "q2@s1=-1.0/INCORRECT", "q7@x1=4.0/CORRECT", "q8@x1=4.0/CORRECT");
            assertThat(saved.getTotalMarks()).as(mode).isEqualTo(11.0);
            assertThat(onSave.lines()).as(mode).isEmpty();

            AttemptJsonRig onHandIn = rig(mode);
            StudentAttempt handedIn = onHandIn.handIn(WITH_ANOTHER_TESTS_SECTION);
            assertThat(onHandIn.writtenBriefly()).as(mode).isEqualTo(onSave.writtenBriefly());
            assertThat(handedIn.getTotalMarks()).as(mode).isEqualTo(11.0);
            assertThat(handedIn.getResultMarks()).as(mode).isEqualTo(11.0);
            assertThat(onHandIn.lines()).as(mode).isEmpty();
        }
    }

    @Test
    @DisplayName("a paper that holds nothing but another test's section, enforce: no row at all and a total of 0")
    void onlyASectionOfAnotherTest() {
        String sent = paper(sectionEntry("x1", questionEntry("q7", RIGHT), questionEntry("q8", RIGHT)));

        for (String mode : AS_SENT) {
            AttemptJsonRig rig = rig(mode);
            assertThat(rig.handIn(sent).getResultMarks()).as(mode).isEqualTo(8.0);
            assertThat(rig.writtenBriefly()).as(mode).containsExactly("q7@x1=4.0/CORRECT", "q8@x1=4.0/CORRECT");
        }
        AttemptJsonRig enforce = rig("enforce");
        assertThat(enforce.handIn(sent).getResultMarks()).isEqualTo(0.0);
        assertThat(enforce.written()).isEmpty();
        assertThat(enforce.lines()).containsExactly(outsideTest("submit", 1, 1, 0, "enforce"));
    }

    @Test
    @DisplayName("a row the attempt already holds for another test's section is neither changed nor counted in enforce")
    void rowAlreadyHeldForAnotherTestsSection() {
        AttemptJsonRig log = rig("log");
        log.holds("x1", "q7", 1.5, "PARTIAL_CORRECT", null);
        assertThat(log.save(WITH_ANOTHER_TESTS_SECTION).getTotalMarks()).isEqualTo(11.0);
        assertThat(log.marksTable).extracting(row -> AttemptJsonRig.Row.of(row).brief()).contains("q7@x1=4.0/CORRECT");

        AttemptJsonRig enforce = rig("enforce");
        enforce.holds("x1", "q7", 1.5, "PARTIAL_CORRECT", null);
        assertThat(enforce.save(WITH_ANOTHER_TESTS_SECTION).getTotalMarks()).isEqualTo(3.0);
        assertThat(enforce.writtenBriefly()).containsExactly("q1@s1=4.0/CORRECT", "q2@s1=-1.0/INCORRECT");
        // The row stays as it is: the calculation does not remove it either.
        assertThat(enforce.marksTable).extracting(row -> AttemptJsonRig.Row.of(row).brief())
                .contains("q7@x1=1.5/PARTIAL_CORRECT");
    }

    // ------------------------------------------------------------------ a question of another section

    /** q3 belongs to s2 and q9 to no section; both are also sent under s1. */
    private static final String WITH_QUESTIONS_OF_ANOTHER_SECTION = paper(
            sectionEntry("s2", questionEntry("q3", WRONG)),
            sectionEntry("s1", questionEntry("q1", RIGHT), questionEntry("q3", RIGHT), questionEntry("q9", RIGHT)));

    @Test
    @DisplayName("a question that is not in the section gets no row and no marks there in any mode; log and enforce count it")
    void questionOfAnotherSection() {
        for (String mode : EVERY_MODE) {
            AttemptJsonRig onSave = rig(mode);
            StudentAttempt saved = onSave.save(WITH_QUESTIONS_OF_ANOTHER_SECTION);
            assertThat(onSave.writtenBriefly()).as(mode).containsExactly("q3@s2=-1.0/INCORRECT", "q1@s1=4.0/CORRECT");
            assertThat(saved.getTotalMarks()).as(mode).isEqualTo(3.0);

            AttemptJsonRig onHandIn = rig(mode);
            StudentAttempt handedIn = onHandIn.handIn(WITH_QUESTIONS_OF_ANOTHER_SECTION);
            assertThat(onHandIn.writtenBriefly()).as(mode)
                    .containsExactly("q3@s2=-1.0/INCORRECT", "q1@s1=4.0/CORRECT");
            assertThat(handedIn.getResultMarks()).as(mode).isEqualTo(3.0);

            if (writesLines(mode)) {
                assertThat(onSave.lines()).as(mode).containsExactly(outsideTest("update", 2, 0, 2, mode));
                assertThat(onHandIn.lines()).as(mode).containsExactly(outsideTest("submit", 2, 0, 2, mode));
            } else {
                assertThat(onSave.lines()).as(mode).isEmpty();
                assertThat(onHandIn.lines()).as(mode).isEmpty();
            }
        }
    }

    @Test
    @DisplayName("the same entry is marked once the section holds the question")
    void questionOfTheSectionIsMarked() {
        for (String mode : EVERY_MODE) {
            AttemptJsonRig rig = rig(mode);
            rig.map("s1", "q9", CHOICE_MARKING, choiceKey("MCQS", "o-a"));

            StudentAttempt saved = rig.save(WITH_QUESTIONS_OF_ANOTHER_SECTION);

            assertThat(rig.writtenBriefly()).as(mode)
                    .containsExactly("q3@s2=-1.0/INCORRECT", "q1@s1=4.0/CORRECT", "q9@s1=4.0/CORRECT");
            assertThat(saved.getTotalMarks()).as(mode).isEqualTo(7.0);
            assertThat(rig.lines()).as(mode).isEqualTo(
                    writesLines(mode) ? List.of(outsideTest("update", 2, 0, 1, mode)) : List.of());
        }
    }

    @Test
    @DisplayName("enforce reads the answer of a question from an entry that counts, not from one that is left out before it")
    void theAnswerComesFromAnEntryThatCounts() {
        // Each paper sends q1 or q3 with a wrong answer where it does not count, and after it
        // with the right answer where it does.
        List<String> papers = List.of(
                paper(sectionEntry("x1", questionEntry("q1", WRONG)), sectionEntry("s1", questionEntry("q1", RIGHT))),
                paper(sectionEntry("gone", questionEntry("q1", WRONG)), sectionEntry("s1", questionEntry("q1", RIGHT))),
                paper(sectionEntry("s1", questionEntry("q3", WRONG)), sectionEntry("s2", questionEntry("q3", RIGHT))));

        for (String sent : papers) {
            for (String mode : EVERY_MODE) {
                AttemptJsonRig onSave = rig(mode);
                AttemptJsonRig onHandIn = rig(mode);
                double saved = onSave.save(sent).getTotalMarks();
                double handedIn = onHandIn.handIn(sent).getResultMarks();

                // As sent: a question has one answer in the paper, the one of its first entry.
                double expected = "enforce".equals(mode) ? 4.0 : -1.0;
                assertThat(saved).as(mode + ": " + sent).isEqualTo(expected);
                assertThat(handedIn).as(mode + ": " + sent).isEqualTo(expected);
                assertThat(onSave.written()).as(mode + ": " + sent).hasSize(1)
                        .allMatch(row -> row.status().equals("enforce".equals(mode) ? "CORRECT" : "INCORRECT"))
                        .allMatch(row -> row.response().contains("enforce".equals(mode) ? "o-a" : "o-b"));
            }
        }
    }

    // ------------------------------------------------------------------ a repeated question

    private static final String WITH_A_REPEATED_QUESTION = paper(sectionEntry("s1",
            questionEntry("q1", RIGHT), questionEntry("q1", RIGHT), questionEntry("q1", RIGHT),
            questionEntry("q2", WRONG)));

    @Test
    @DisplayName("a question sent three times, enforce: its first entry counts, once")
    void repeatedQuestion_enforce() {
        AttemptJsonRig onSave = rig("enforce");
        StudentAttempt saved = onSave.save(WITH_A_REPEATED_QUESTION);
        assertThat(onSave.writtenBriefly()).containsExactly("q1@s1=4.0/CORRECT", "q2@s1=-1.0/INCORRECT");
        assertThat(saved.getTotalMarks()).isEqualTo(3.0);
        assertThat(onSave.lines()).containsExactly(repeated("update", 0, 2, "enforce"));

        AttemptJsonRig onHandIn = rig("enforce");
        StudentAttempt handedIn = onHandIn.handIn(WITH_A_REPEATED_QUESTION);
        assertThat(onHandIn.writtenBriefly()).containsExactly("q1@s1=4.0/CORRECT", "q2@s1=-1.0/INCORRECT");
        assertThat(handedIn.getTotalMarks()).isEqualTo(3.0);
        assertThat(handedIn.getResultMarks()).isEqualTo(3.0);
        assertThat(onHandIn.lines()).containsExactly(repeated("submit", 0, 2, "enforce"));
    }

    @Test
    @DisplayName("a question sent three times, log, off and absent: one row, and its mark added for every entry")
    void repeatedQuestion_asSent() {
        for (String mode : AS_SENT) {
            AttemptJsonRig onSave = rig(mode);
            StudentAttempt saved = onSave.save(WITH_A_REPEATED_QUESTION);
            assertThat(onSave.writtenBriefly()).as(mode).containsExactly("q1@s1=4.0/CORRECT", "q2@s1=-1.0/INCORRECT");
            assertThat(saved.getTotalMarks()).as(mode).isEqualTo(11.0);

            AttemptJsonRig onHandIn = rig(mode);
            StudentAttempt handedIn = onHandIn.handIn(WITH_A_REPEATED_QUESTION);
            assertThat(onHandIn.writtenBriefly()).as(mode).isEqualTo(onSave.writtenBriefly());
            assertThat(handedIn.getTotalMarks()).as(mode).isEqualTo(11.0);
            assertThat(handedIn.getResultMarks()).as(mode).isEqualTo(11.0);

            if (writesLines(mode)) {
                assertThat(onSave.lines()).containsExactly(repeated("update", 0, 2, "log"));
                assertThat(onHandIn.lines()).containsExactly(repeated("submit", 0, 2, "log"));
            } else {
                assertThat(onSave.lines()).as(mode).isEmpty();
                assertThat(onHandIn.lines()).as(mode).isEmpty();
            }
        }
    }

    // ------------------------------------------------------------------ a repeated section

    private static final String WITH_A_REPEATED_SECTION = paper(
            sectionEntry("s1", questionEntry("q1", RIGHT), questionEntry("q2", RIGHT)),
            sectionEntry("s2", questionEntry("q3", RIGHT)),
            sectionEntry("s1", questionEntry("q1", RIGHT), questionEntry("q2", RIGHT)));

    @Test
    @DisplayName("a section sent twice, enforce: its first entry counts, once")
    void repeatedSection_enforce() {
        AttemptJsonRig onSave = rig("enforce");
        StudentAttempt saved = onSave.save(WITH_A_REPEATED_SECTION);
        assertThat(onSave.writtenBriefly())
                .containsExactly("q1@s1=4.0/CORRECT", "q2@s1=4.0/CORRECT", "q3@s2=4.0/CORRECT");
        assertThat(saved.getTotalMarks()).isEqualTo(12.0);
        assertThat(onSave.lines()).containsExactly(repeated("update", 1, 0, "enforce"));

        AttemptJsonRig onHandIn = rig("enforce");
        StudentAttempt handedIn = onHandIn.handIn(WITH_A_REPEATED_SECTION);
        assertThat(onHandIn.writtenBriefly()).isEqualTo(onSave.writtenBriefly());
        assertThat(handedIn.getTotalMarks()).isEqualTo(12.0);
        assertThat(handedIn.getResultMarks()).isEqualTo(12.0);
        assertThat(onHandIn.lines()).containsExactly(repeated("submit", 1, 0, "enforce"));
    }

    @Test
    @DisplayName("a section sent twice, log, off and absent: one row per question, and its marks added twice")
    void repeatedSection_asSent() {
        for (String mode : AS_SENT) {
            AttemptJsonRig onSave = rig(mode);
            StudentAttempt saved = onSave.save(WITH_A_REPEATED_SECTION);
            assertThat(onSave.writtenBriefly()).as(mode)
                    .containsExactly("q1@s1=4.0/CORRECT", "q2@s1=4.0/CORRECT", "q3@s2=4.0/CORRECT");
            assertThat(saved.getTotalMarks()).as(mode).isEqualTo(20.0);

            AttemptJsonRig onHandIn = rig(mode);
            StudentAttempt handedIn = onHandIn.handIn(WITH_A_REPEATED_SECTION);
            assertThat(onHandIn.writtenBriefly()).as(mode).isEqualTo(onSave.writtenBriefly());
            assertThat(handedIn.getResultMarks()).as(mode).isEqualTo(20.0);

            if (writesLines(mode)) {
                assertThat(onSave.lines()).containsExactly(repeated("update", 1, 0, "log"));
                assertThat(onHandIn.lines()).containsExactly(repeated("submit", 1, 0, "log"));
            } else {
                assertThat(onSave.lines()).as(mode).isEmpty();
                assertThat(onHandIn.lines()).as(mode).isEmpty();
            }
        }
    }

    @Test
    @DisplayName("a section sent in two parts: the second part is a repeated section, so enforce marks the first part only")
    void sectionInTwoParts() {
        String sent = paper(sectionEntry("s1", questionEntry("q1", RIGHT)), sectionEntry("s1", questionEntry("q2", RIGHT)));

        for (String mode : AS_SENT) {
            AttemptJsonRig rig = rig(mode);
            assertThat(rig.save(sent).getTotalMarks()).as(mode).isEqualTo(8.0);
            assertThat(rig.writtenBriefly()).as(mode).containsExactly("q1@s1=4.0/CORRECT", "q2@s1=4.0/CORRECT");
        }
        AttemptJsonRig enforce = rig("enforce");
        assertThat(enforce.save(sent).getTotalMarks()).isEqualTo(4.0);
        assertThat(enforce.writtenBriefly()).containsExactly("q1@s1=4.0/CORRECT");
        assertThat(enforce.lines()).containsExactly(repeated("update", 1, 0, "enforce"));
    }

    // ------------------------------------------------------------------ a repeat with another answer

    @Test
    @DisplayName("a wrong answer and then a right one for the same question: the first entry counts in enforce")
    void wrongThenRight() {
        String sent = paper(sectionEntry("s1", questionEntry("q1", WRONG), questionEntry("q1", RIGHT)));

        // As sent: every entry of a question is read with the answer of its first entry, so the
        // wrong answer is marked twice and the right one never.
        for (String mode : AS_SENT) {
            AttemptJsonRig rig = rig(mode);
            assertThat(rig.save(sent).getTotalMarks()).as(mode).isEqualTo(-2.0);
            assertThat(rig.writtenBriefly()).as(mode).containsExactly("q1@s1=-1.0/INCORRECT");
            assertThat(rig(mode).handIn(sent).getResultMarks()).as(mode).isEqualTo(-2.0);
        }

        AttemptJsonRig enforce = rig("enforce");
        assertThat(enforce.save(sent).getTotalMarks()).isEqualTo(-1.0);
        assertThat(enforce.writtenBriefly()).containsExactly("q1@s1=-1.0/INCORRECT");
        assertThat(rig("enforce").handIn(sent).getResultMarks()).isEqualTo(-1.0);
    }

    @Test
    @DisplayName("a right answer and then a wrong one for the same question: the first entry counts in enforce, with its time")
    void rightThenWrong() {
        String sent = paper(sectionEntry("s1", questionEntry("q1", RIGHT),
                questionEntry("q1", WRONG).replace("\"timeTakenInSeconds\":12", "\"timeTakenInSeconds\":30")));

        // As sent: the second entry is read with the first entry's answer, so the right answer
        // is marked twice and the wrong one takes nothing off; the row carries the last time.
        for (String mode : AS_SENT) {
            AttemptJsonRig rig = rig(mode);
            assertThat(rig.save(sent).getTotalMarks()).as(mode).isEqualTo(8.0);
            assertThat(rig.writtenBriefly()).as(mode).containsExactly("q1@s1=4.0/CORRECT");
            assertThat(rig.written().get(0).seconds()).as(mode).isEqualTo(30L);
            assertThat(rig(mode).handIn(sent).getResultMarks()).as(mode).isEqualTo(8.0);
        }

        AttemptJsonRig enforce = rig("enforce");
        assertThat(enforce.save(sent).getTotalMarks()).isEqualTo(4.0);
        assertThat(enforce.writtenBriefly()).containsExactly("q1@s1=4.0/CORRECT");
        assertThat(enforce.written().get(0).seconds()).isEqualTo(12L);
        assertThat(rig("enforce").handIn(sent).getResultMarks()).isEqualTo(4.0);
    }

    // ------------------------------------------------------------------ two saves

    @Test
    @DisplayName("the same repeat in two saves: each save is read on its own")
    void repeatAcrossTwoSaves() {
        String repeatedOnce = paper(sectionEntry("s1", questionEntry("q1", RIGHT), questionEntry("q1", RIGHT)));
        String once = paper(sectionEntry("s1", questionEntry("q1", RIGHT)));

        AttemptJsonRig enforce = rig("enforce");
        assertThat(enforce.save(repeatedOnce).getTotalMarks()).isEqualTo(4.0);
        assertThat(enforce.save(repeatedOnce).getTotalMarks()).isEqualTo(4.0);
        // A question that an earlier save held is not a repeat in the next one.
        assertThat(enforce.save(once).getTotalMarks()).isEqualTo(4.0);
        assertThat(enforce.writes).hasSize(3);
        assertThat(enforce.writtenBriefly())
                .containsExactly("q1@s1=4.0/CORRECT", "q1@s1=4.0/CORRECT", "q1@s1=4.0/CORRECT");
        // Three saves in the same ten minutes: one line.
        assertThat(enforce.lines()).containsExactly(repeated("update", 0, 1, "enforce"));

        for (String mode : AS_SENT) {
            AttemptJsonRig rig = rig(mode);
            assertThat(rig.save(repeatedOnce).getTotalMarks()).as(mode).isEqualTo(8.0);
            assertThat(rig.save(repeatedOnce).getTotalMarks()).as(mode).isEqualTo(8.0);
            assertThat(rig.save(once).getTotalMarks()).as(mode).isEqualTo(4.0);
            assertThat(rig.writtenBriefly()).as(mode)
                    .containsExactly("q1@s1=4.0/CORRECT", "q1@s1=4.0/CORRECT", "q1@s1=4.0/CORRECT");
            assertThat(rig.lines()).as(mode).isEqualTo(
                    writesLines(mode) ? List.of(repeated("update", 0, 1, mode)) : List.of());
        }
    }

    // ------------------------------------------------------------------ the total and the rows

    @Test
    @DisplayName("enforce: the total written is the sum of the marks of the rows written by the save, one row per question")
    void totalIsTheSumOfTheRowsWritten() {
        List<String> papers = List.of(WITH_ANOTHER_TESTS_SECTION, WITH_QUESTIONS_OF_ANOTHER_SECTION,
                WITH_A_REPEATED_QUESTION, WITH_A_REPEATED_SECTION,
                paper(sectionEntry("x1", questionEntry("q7", RIGHT)), sectionEntry("x1", questionEntry("q7", RIGHT)),
                        sectionEntry("s2", questionEntry("q3", WRONG), questionEntry("q3", RIGHT)),
                        sectionEntry("s1", questionEntry("q2", RIGHT), questionEntry("q1", WRONG),
                                questionEntry("q2", WRONG)),
                        sectionEntry("s2", questionEntry("q3", RIGHT))));
        for (String sent : papers) {
            AttemptJsonRig onSave = rig("enforce");
            assertThat(onSave.save(sent).getTotalMarks()).as(sent).isEqualTo(onSave.sumOfWritten());
            assertThat(onSave.written()).extracting(row -> row.question() + "@" + row.section()).as(sent)
                    .isNotEmpty().doesNotHaveDuplicates();

            AttemptJsonRig onHandIn = rig("enforce");
            StudentAttempt handedIn = onHandIn.handIn(sent);
            assertThat(handedIn.getTotalMarks()).as(sent).isEqualTo(onHandIn.sumOfWritten());
            assertThat(handedIn.getResultMarks()).as(sent).isEqualTo(onHandIn.sumOfWritten());
        }
    }

    @Test
    @DisplayName("the twin: in log mode a paper with a repeat has a total that is not the sum of its rows")
    void totalAndRowsDifferInLog() {
        AttemptJsonRig repeated = rig("log");
        assertThat(repeated.save(WITH_A_REPEATED_QUESTION).getTotalMarks()).isEqualTo(11.0);
        assertThat(repeated.sumOfWritten()).isEqualTo(3.0);

        AttemptJsonRig twice = rig("log");
        assertThat(twice.save(WITH_A_REPEATED_SECTION).getTotalMarks()).isEqualTo(20.0);
        assertThat(twice.sumOfWritten()).isEqualTo(12.0);
    }

    @Test
    @DisplayName("a mark a person gave: kept, and counted once in enforce, for every entry otherwise")
    void markAPersonGave() {
        String sent = paper(sectionEntry("s1", questionEntry("q1", RIGHT), questionEntry("q1", RIGHT),
                questionEntry("q2", RIGHT)));

        for (String mode : AS_SENT) {
            AttemptJsonRig rig = rig(mode);
            rig.holds("s1", "q1", 2.5, "PARTIAL_CORRECT", "MANUAL");
            assertThat(rig.save(sent).getTotalMarks()).as(mode).isEqualTo(9.0);
            assertThat(rig.writtenBriefly()).as(mode).containsExactly("q2@s1=4.0/CORRECT");
        }

        AttemptJsonRig enforce = rig("enforce");
        enforce.holds("s1", "q1", 2.5, "PARTIAL_CORRECT", "MANUAL");
        // The row a person marked is not written again; its mark and the row written make the total.
        assertThat(enforce.save(sent).getTotalMarks()).isEqualTo(6.5).isEqualTo(2.5 + enforce.sumOfWritten());
        assertThat(enforce.writtenBriefly()).containsExactly("q2@s1=4.0/CORRECT");
    }

    // ------------------------------------------------------------------ an entry the calculation stops on

    /** No question type of the service. */
    private static final String UNKNOWN_TYPE = options("ESSAY", "o-a");

    @Test
    @DisplayName("an entry names a type the calculation does not know: as sent it stops there, in enforce the stored type marks the answer")
    void unknownTypeOnAnEntryThatCounts() {
        String sent = paper(
                sectionEntry("s1", questionEntry("q1", RIGHT), questionEntry("q2", UNKNOWN_TYPE)),
                sectionEntry("s2", questionEntry("q3", RIGHT)));

        for (String mode : EVERY_MODE) {
            // As sent: the total is 0 and the rows scored before that entry are kept.
            boolean enforce = "enforce".equals(mode);
            List<String> rows = enforce ? List.of("q1@s1=4.0/CORRECT", "q2@s1=4.0/CORRECT", "q3@s2=4.0/CORRECT")
                    : List.of("q1@s1=4.0/CORRECT");
            double total = enforce ? 12.0 : 0.0;

            AttemptJsonRig onSave = rig(mode);
            assertThat(onSave.save(sent).getTotalMarks()).as(mode).isEqualTo(total);
            assertThat(onSave.writtenBriefly()).as(mode).isEqualTo(rows);
            assertThat(onSave.lines()).as(mode)
                    .isEqualTo(writesLines(mode) ? List.of(typeDiffers("update", 1, mode)) : List.of());

            AttemptJsonRig onHandIn = rig(mode);
            StudentAttempt handedIn = onHandIn.handIn(sent);
            assertThat(handedIn.getTotalMarks()).as(mode).isEqualTo(total);
            assertThat(handedIn.getResultMarks()).as(mode).isEqualTo(total);
            assertThat(onHandIn.writtenBriefly()).as(mode).isEqualTo(rows);
        }
    }

    @Test
    @DisplayName("a question whose stored type the calculation does not know: it stops there in every mode, without a line")
    void unknownStoredType() {
        String sent = paper(
                sectionEntry("s1", questionEntry("q1", RIGHT), questionEntry("q2", UNKNOWN_TYPE)),
                sectionEntry("s2", questionEntry("q3", RIGHT)));

        for (String mode : EVERY_MODE) {
            AttemptJsonRig onSave = rig(mode);
            onSave.questionTypes.put("q2", "ESSAY");
            assertThat(onSave.save(sent).getTotalMarks()).as(mode).isEqualTo(0.0);
            assertThat(onSave.writtenBriefly()).as(mode).containsExactly("q1@s1=4.0/CORRECT");
            assertThat(onSave.lines()).as(mode).isEmpty();

            AttemptJsonRig onHandIn = rig(mode);
            onHandIn.questionTypes.put("q2", "ESSAY");
            assertThat(onHandIn.handIn(sent).getResultMarks()).as(mode).isEqualTo(0.0);
            assertThat(onHandIn.writtenBriefly()).as(mode).containsExactly("q1@s1=4.0/CORRECT");
            assertThat(onHandIn.lines()).as(mode).isEmpty();
        }
    }

    @Test
    @DisplayName("an entry that is left out is not read at all: in enforce the calculation does not stop on it")
    void unknownTypeOnAnEntryThatIsLeftOut() {
        String sent = paper(sectionEntry("s1", questionEntry("q1", RIGHT), questionEntry("q1", UNKNOWN_TYPE),
                questionEntry("q2", RIGHT)));

        for (String mode : AS_SENT) {
            AttemptJsonRig rig = rig(mode);
            assertThat(rig.save(sent).getTotalMarks()).as(mode).isEqualTo(0.0);
            assertThat(rig.writtenBriefly()).as(mode).containsExactly("q1@s1=4.0/CORRECT");
        }

        AttemptJsonRig enforce = rig("enforce");
        assertThat(enforce.save(sent).getTotalMarks()).isEqualTo(8.0);
        assertThat(enforce.writtenBriefly()).containsExactly("q1@s1=4.0/CORRECT", "q2@s1=4.0/CORRECT");
        assertThat(enforce.lines()).containsExactly(repeated("update", 0, 1, "enforce"));
    }

    @Test
    @DisplayName("the whole paper is counted before it is marked: the lines are complete when the calculation stops too")
    void linesWhenTheCalculationStops() {
        String sent = paper(
                sectionEntry("s1", questionEntry("q1", UNKNOWN_TYPE), questionEntry("q2", RIGHT), questionEntry("q2", RIGHT)),
                sectionEntry("x1", questionEntry("q7", RIGHT)));

        for (String mode : List.of("log", "enforce")) {
            AttemptJsonRig rig = rig(mode);
            rig.questionTypes.put("q1", "ESSAY");
            assertThat(rig.save(sent).getTotalMarks()).as(mode).isEqualTo(0.0);
            assertThat(rig.written()).as(mode).isEmpty();
            assertThat(rig.lines()).as(mode)
                    .containsExactly(outsideTest("update", 2, 1, 0, mode), repeated("update", 0, 1, mode));
        }
    }

    // ------------------------------------------------------------------ a section row with no test

    @Test
    @DisplayName("a section row that carries no test passes in every mode, once in enforce, and the line says reason=unknown")
    void sectionRowWithoutATest() {
        String sent = paper(sectionEntry("s1", questionEntry("q1", RIGHT)),
                sectionEntry("u1", questionEntry("q5", RIGHT), questionEntry("q5", RIGHT)));

        for (String mode : EVERY_MODE) {
            AttemptJsonRig rig = rig(mode);
            rig.sectionOf("u1", null);
            rig.map("u1", "q5", CHOICE_MARKING, choiceKey("MCQS", "o-a"));

            StudentAttempt saved = rig.save(sent);

            assertThat(rig.writtenBriefly()).as(mode).containsExactly("q1@s1=4.0/CORRECT", "q5@u1=4.0/CORRECT");
            assertThat(saved.getTotalMarks()).as(mode).isEqualTo("enforce".equals(mode) ? 8.0 : 12.0);
            assertThat(rig.lines()).as(mode).isEqualTo(!writesLines(mode) ? List.of()
                    : List.of(outsideTest("update", 2, 0, 0, mode) + " reason=unknown", repeated("update", 0, 1, mode)));
        }
    }

    // ------------------------------------------------------------------ the type an entry names

    /** Two saves and a hand-in of one paper. */
    private static void saveTwiceAndHandIn(AttemptJsonRig rig, String sent, double total) {
        assertThat(rig.save(sent).getTotalMarks()).isEqualTo(total);
        assertThat(rig.save(sent).getTotalMarks()).isEqualTo(total);
        assertThat(rig.handIn(sent).getResultMarks()).isEqualTo(total);
    }

    @Test
    @DisplayName("an entry names another word for a type that is marked alike: the same rows and totals in every mode, and no line")
    void typesMarkedAlike() {
        String sent = paper(sectionEntry("s1", questionEntry("q1", RIGHT), questionEntry("q2", WRONG)),
                sectionEntry("s2", questionEntry("q3", RIGHT)));

        List<AttemptJsonRig.Outcome> outcomes = new ArrayList<>();
        for (String mode : EVERY_MODE) {
            AttemptJsonRig rig = rig(mode);
            rig.questionTypes.put("q1", "TRUE_FALSE");
            rig.questionTypes.put("q2", "mcqs");

            saveTwiceAndHandIn(rig, sent, 7.0);

            assertThat(rig.writes).as(mode).hasSize(3).allSatisfy(rows ->
                    assertThat(rows).extracting(AttemptJsonRig.Row::brief)
                            .containsExactly("q1@s1=4.0/CORRECT", "q2@s1=-1.0/INCORRECT", "q3@s2=4.0/CORRECT"));
            assertThat(rig.lines()).as(mode).isEmpty();
            outcomes.add(rig.outcome());
        }
        assertThat(outcomes).allMatch(outcome -> outcome.equals(outcomes.get(0)));
    }

    @Test
    @DisplayName("an entry names a type of another marking: as sent the word decides, in enforce the stored type, and one line per route")
    void typeDiffers() {
        String sent = paper(sectionEntry("s1", questionEntry("q1", RIGHT),
                questionEntry("q5", number("42").replace("NUMERIC", "MCQS"))));

        List<AttemptJsonRig.Outcome> asSent = new ArrayList<>();
        for (String mode : EVERY_MODE) {
            AttemptJsonRig rig = rig(mode);
            rig.map("s1", "q5", CHOICE_MARKING.replace("MCQS", "NUMERIC"),
                    "{\"type\":\"NUMERIC\",\"data\":{\"validAnswers\":[42.0]}}");
            boolean enforce = "enforce".equals(mode);

            saveTwiceAndHandIn(rig, sent, enforce ? 8.0 : 4.0);

            // A single-choice answer has no number in it, so as sent nothing is given for it.
            assertThat(rig.writes).as(mode).hasSize(3).allSatisfy(rows ->
                    assertThat(rows).extracting(AttemptJsonRig.Row::brief).containsExactly("q1@s1=4.0/CORRECT",
                            enforce ? "q5@s1=4.0/CORRECT" : "q5@s1=0.0/PENDING"));
            assertThat(rig.lines()).as(mode).isEqualTo(!writesLines(mode) ? List.of()
                    : List.of(typeDiffers("update", 1, mode), typeDiffers("submit", 1, mode)));
            if (!enforce) {
                asSent.add(rig.outcome());
            }
        }
        assertThat(asSent).hasSize(3).allMatch(outcome -> outcome.equals(asSent.get(0)));
    }

    // ------------------------------------------------------------------ a line that cannot be written

    private static final AppenderBase<ILoggingEvent> CANNOT_WRITE = new AppenderBase<>() {
        @Override
        public synchronized void doAppend(ILoggingEvent event) {
            throw new IllegalStateException("cannot write: " + event.getFormattedMessage());
        }

        @Override
        protected void append(ILoggingEvent event) {
        }
    };

    @Test
    @DisplayName("a line that cannot be written changes nothing: the same rows, totals and calls as when it is written")
    void theWriterFails() {
        String withFourLines = paper(sectionEntry("x1", questionEntry("q7", RIGHT)),
                sectionEntry("s1", questionEntry("q1", RIGHT), questionEntry("q1", RIGHT),
                        questionEntry("q2", number("42")), questionEntry("q5", WRONG)));
        // The same with an entry the calculation stops on, whatever the mode.
        String thatStops = withFourLines.replace("]}]}", "," + questionEntry("q6", UNKNOWN_TYPE) + "]}]}");
        List<Function<AttemptJsonRig, Function<String, StudentAttempt>>> routes = List.of(
                rig -> rig::save, rig -> rig::handIn, rig -> rig::expire, rig -> rig::revaluate);
        Logger logger = (Logger) LoggerFactory.getLogger(AttemptJsonScope.class);

        for (String mode : List.of("log", "enforce")) {
            for (String sent : List.of(withFourLines, thatStops)) {
                for (Function<AttemptJsonRig, Function<String, StudentAttempt>> route : routes) {
                    List<AttemptJsonRig.Outcome> outcomes = new ArrayList<>();
                    List<List<String>> lines = new ArrayList<>();
                    for (boolean fails : new boolean[]{false, true}) {
                        AttemptJsonRig rig = rig(mode);
                        // Takes nothing off for a wrong answer, but gives 6 of at most 5 for it.
                        rig.map("s1", "q5", CHOICE_MARKING.replace("\"4\"", "\"5\"").replace("\"1\"", "\"-6\""),
                                choiceKey("MCQS", "o-a"));
                        rig.map("s1", "q6", CHOICE_MARKING, choiceKey("MCQS", "o-a"));
                        rig.questionTypes.put("q6", "ESSAY");
                        if (fails) {
                            logger.addAppender(CANNOT_WRITE);
                        }
                        try {
                            double total = route.apply(rig).apply(sent).getTotalMarks();
                            assertThat(total).as(mode).isEqualTo(sent.equals(thatStops) ? 0.0
                                    : "enforce".equals(mode) ? 9.0 : 18.0);
                        } finally {
                            logger.detachAppender(CANNOT_WRITE);
                        }
                        outcomes.add(rig.outcome());
                        lines.add(rig.lines());
                    }
                    assertThat(outcomes.get(1)).as(mode).isEqualTo(outcomes.get(0));
                    assertThat(outcomes.get(0).writes()).as(mode).isNotEmpty();
                    assertThat(lines.get(0)).as(mode).hasSize(4);
                    assertThat(lines.get(1)).as(mode).hasSize(1);       // the writing ended at the first one
                }
            }
        }
    }
}
