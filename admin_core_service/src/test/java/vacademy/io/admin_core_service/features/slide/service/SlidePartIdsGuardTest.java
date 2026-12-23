package vacademy.io.admin_core_service.features.slide.service;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import vacademy.io.admin_core_service.core.LogLines;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.core.security.RuleDeployment;
import vacademy.io.admin_core_service.core.security.SignedInCaller;
import vacademy.io.admin_core_service.features.slide.service.SlidePartIdsGuard.Kind;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** {@link SlidePartIdsGuard} by itself: its switch, its lines and what it does when a lookup fails. */
class SlidePartIdsGuardTest {

    private static final String STARTED = "INFO Questions, options and texts named in a slide save are looked up "
            + "among the slide's own rows: security.slide-part-ids.mode=";
    private static final SignedInCaller STAFF = SignedInCaller.of("staff-1").with("inst-here", "ADMIN").selecting("inst-here");

    private final CustomUserDetails user = STAFF.principal();
    private LogLines log;

    @BeforeEach
    void setUp() {
        log = LogLines.of(SlidePartIdsGuard.class);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(STAFF.request()));
    }

    @AfterEach
    void tearDown() {
        RequestContextHolder.resetRequestAttributes();
        log.close();
    }

    private static SlidePartIdsGuard guard(String mode) {
        return new SlidePartIdsGuard(new InstituteAccessValidator(), mode);
    }

    /** A save that names two questions and one option of other slides, and one text that is nobody's. */
    private static void twoQuestionsAndAnOptionOfOtherSlides(SlidePartIdsGuard.Named named) {
        named.ids(Kind.QUIZ_QUESTION, List.of("q-1", "q-2", "q-3"), asked -> List.of("q-1", "q-3"));
        named.ids(Kind.QUIZ_OPTION, List.of("o-1"), asked -> asked);
        named.ids(Kind.TEXT, List.of("t-1"), asked -> List.of());
    }

    // ── the switch ──────────────────────────────────────────────────────────────────────────

    @Test
    void theModeIsOffLogOrEnforceAndAnyOtherValueIsLog() {
        Map<String, String> read = Map.of("off", "off", " OFF ", "off", "enforce", "enforce", "Enforce", "enforce",
                "log", "log", "", "log", "sometimes", "log", "true", "log");
        read.forEach((value, mode) -> {
            log.clear();
            guard(value).afterPropertiesSet();
            assertEquals(List.of(STARTED + mode + "."), log.all(), "'" + value + "'");
        });
        log.clear();
        guard(null).afterPropertiesSet();
        assertEquals(List.of(STARTED + "log."), log.all());
    }

    @Test
    void theModeComesFromTheServicesPropertyFileAndItsEnvironmentVariable() {
        Map<String, String> read = Map.of("off", "off", "log", "log", "enforce", "enforce", "sometimes", "log");
        read.forEach((value, mode) -> {
            log.clear();
            try (RuleDeployment service = RuleDeployment.with(Map.of("SECURITY_SLIDE_PART_IDS_MODE", value))
                    .given(new InstituteAccessValidator()).start(SlidePartIdsGuard.class)) {
                assertEquals(List.of(STARTED + mode + "."), log.all(), value);
                assertEquals(mode.equals("off"), service.bean(SlidePartIdsGuard.class).isOff(), value);
            }
        });
    }

    @Test
    void withNothingSetTheModeIsLog() {
        try (RuleDeployment service = RuleDeployment.with(Map.of())
                .given(new InstituteAccessValidator()).start(SlidePartIdsGuard.class)) {
            assertEquals(List.of(STARTED + "log."), log.all());
        }
        log.clear();
        try (RuleDeployment service = RuleDeployment.withoutSettings()
                .given(new InstituteAccessValidator()).start(SlidePartIdsGuard.class)) {
            assertEquals(List.of(STARTED + "log."), log.all());
        }
    }

    // ── what each mode does ─────────────────────────────────────────────────────────────────

    @Test
    void offDoesNotLookAtTheSave() {
        SlidePartIdsGuard off = guard("off");
        assertTrue(off.isOff());
        List<String> asked = new ArrayList<>();

        off.beforeStoring("slide-1", user, named -> asked.add("the rule ran"));

        assertEquals(List.of(), asked);
        assertEquals(List.of(), log.all());
    }

    @Test
    void logWritesOneLineForEachKindWithRowsOfOtherSlidesAndLetsTheSaveGoOn() {
        SlidePartIdsGuard logging = guard("log");
        assertFalse(logging.isOff());

        assertDoesNotThrow(() -> logging.beforeStoring("slide-1", user,
                SlidePartIdsGuardTest::twoQuestionsAndAnOptionOfOtherSlides));

        assertEquals(List.of(
                "WARN SLIDE_PART_OTHER_SLIDE kind=quiz_question slide=slide-1 user=staff-1 institute=inst-here count=2 mode=log",
                "WARN SLIDE_PART_OTHER_SLIDE kind=quiz_option slide=slide-1 user=staff-1 institute=inst-here count=1 mode=log"),
                log.all());
    }

    @Test
    void enforceWritesTheSameLinesAsRefusedAndAnswers403() {
        SlidePartIdsGuard enforcing = guard("enforce");

        ForbiddenException refused = assertThrows(ForbiddenException.class, () -> enforcing.beforeStoring("slide-1", user,
                SlidePartIdsGuardTest::twoQuestionsAndAnOptionOfOtherSlides));

        assertEquals("Access denied: this record belongs to another slide", refused.getMessage());
        assertEquals(List.of(
                "WARN SLIDE_PART_OTHER_SLIDE_REFUSED kind=quiz_question slide=slide-1 user=staff-1 institute=inst-here count=2 mode=enforce",
                "WARN SLIDE_PART_OTHER_SLIDE_REFUSED kind=quiz_option slide=slide-1 user=staff-1 institute=inst-here count=1 mode=enforce"),
                log.all());
    }

    @Test
    void aSaveThatNamesNoRowOfAnotherSlideWritesNothingAndGoesOnInEveryMode() {
        for (String mode : List.of("log", "enforce")) {
            assertDoesNotThrow(() -> guard(mode).beforeStoring("slide-1", user, named -> {
                named.ids(Kind.OPTION, List.of("o-1", "o-2"), asked -> List.of());
                named.rowsOfOtherSlides(Kind.OPTION, 0);
                named.ids(Kind.ASSIGNMENT_QUESTION, List.of(), asked -> {
                    throw new AssertionError("no ids, no statement");
                });
            }), mode);
        }
        assertEquals(List.of(), log.all());
    }

    @Test
    void rowsTheServiceHasReadItselfAreCountedWithTheOthersOfTheirKind() {
        guard("log").beforeStoring("slide-1", user, named -> {
            named.rowsOfOtherSlides(Kind.OPTION, 2);
            named.ids(Kind.OPTION, List.of("o-9"), asked -> asked);
            named.ids(Kind.ASSIGNMENT_OPTION, List.of("x"), asked -> asked);
        });

        assertEquals(List.of(
                "WARN SLIDE_PART_OTHER_SLIDE kind=option slide=slide-1 user=staff-1 institute=inst-here count=3 mode=log",
                "WARN SLIDE_PART_OTHER_SLIDE kind=assignment_option slide=slide-1 user=staff-1 institute=inst-here count=1 mode=log"),
                log.all());
    }

    // ── the line ────────────────────────────────────────────────────────────────────────────

    @Test
    void theLineNamesEveryKindByItsWord() {
        guard("log").beforeStoring("slide-1", user, named -> {
            for (Kind kind : Kind.values()) {
                named.ids(kind, List.of("id"), asked -> asked);
            }
        });

        assertEquals(List.of("quiz_question", "quiz_option", "option", "text", "assignment_question", "assignment_option"),
                log.all().stream().map(line -> line.replaceAll(".* kind=(\\S+) .*", "$1")).toList());
    }

    @Test
    void idsAreWrittenAsLogIdsAndAMissingOneAsADash() {
        RequestContextHolder.resetRequestAttributes();

        guard("log").beforeStoring("slide 1\nINFO forged", null, named -> named.rowsOfOtherSlides(Kind.TEXT, 1));
        guard("log").beforeStoring(null, user, named -> named.rowsOfOtherSlides(Kind.TEXT, 1));

        assertEquals(List.of(
                "WARN SLIDE_PART_OTHER_SLIDE kind=text slide=invalid user=- institute=- count=1 mode=log",
                "WARN SLIDE_PART_OTHER_SLIDE kind=text slide=- user=staff-1 institute=- count=1 mode=log"), log.all());
    }

    // ── statements ──────────────────────────────────────────────────────────────────────────

    @Test
    void eachIdIsAskedAboutOnceAndManyIdsInSeveralStatements() {
        List<String> ids = new ArrayList<>(IntStream.rangeClosed(0, SlidePartIdsGuard.STATEMENT_IDS)
                .mapToObj(i -> "id-" + i).toList());
        ids.addAll(List.of("id-0", "id-1", "id-2"));
        List<Integer> statements = new ArrayList<>();

        guard("log").beforeStoring("slide-1", user, named -> named.ids(Kind.QUIZ_QUESTION, ids, asked -> {
            statements.add(asked.size());
            return asked.contains("id-7") ? List.of("id-7") : List.of();
        }));

        assertEquals(List.of(SlidePartIdsGuard.STATEMENT_IDS, 1), statements);
        assertEquals(List.of("WARN SLIDE_PART_OTHER_SLIDE kind=quiz_question slide=slide-1 user=staff-1 "
                + "institute=inst-here count=1 mode=log"), log.all());
    }

    // ── a lookup that fails ─────────────────────────────────────────────────────────────────

    @Test
    void aStatementThatFailsRefusesNobodyAndIsWritten() {
        for (String mode : List.of("log", "enforce")) {
            log.clear();
            assertDoesNotThrow(() -> guard(mode).beforeStoring("slide-1", user, named ->
                    named.ids(Kind.QUIZ_QUESTION, List.of("q-1"), asked -> {
                        throw new DataAccessResourceFailureException("the database did not answer for q-1");
                    })), mode);
            assertEquals(List.of("WARN SLIDE_PART_LOOKUP_FAILED kind=quiz_question slide=slide-1 mode=" + mode
                    + " error=DataAccessResourceFailureException"), log.all(), mode);
        }
    }

    @Test
    void aRuleThatFailsRefusesNobodyAndIsWritten() {
        for (String mode : List.of("log", "enforce")) {
            log.clear();
            assertDoesNotThrow(() -> guard(mode).beforeStoring("slide-1", user, named -> {
                throw new IllegalStateException("a body of an unexpected shape");
            }), mode);
            assertEquals(List.of("WARN SLIDE_PART_LOOKUP_FAILED kind=- slide=slide-1 mode=" + mode
                    + " error=IllegalStateException"), log.all(), mode);
        }
    }

    @Test
    void whatWasFoundBeforeALookupFailedStillCounts() {
        ForbiddenException refused = assertThrows(ForbiddenException.class, () -> guard("enforce").beforeStoring(
                "slide-1", user, named -> {
                    named.ids(Kind.QUIZ_QUESTION, List.of("q-1"), asked -> asked);
                    named.ids(Kind.QUIZ_OPTION, List.of("o-1"), asked -> {
                        throw new DataAccessResourceFailureException("down");
                    });
                }));

        assertEquals("Access denied: this record belongs to another slide", refused.getMessage());
        assertEquals(List.of(
                "WARN SLIDE_PART_LOOKUP_FAILED kind=quiz_option slide=slide-1 mode=enforce error=DataAccessResourceFailureException",
                "WARN SLIDE_PART_OTHER_SLIDE_REFUSED kind=quiz_question slide=slide-1 user=staff-1 institute=inst-here count=1 mode=enforce"),
                log.all());
    }
}
