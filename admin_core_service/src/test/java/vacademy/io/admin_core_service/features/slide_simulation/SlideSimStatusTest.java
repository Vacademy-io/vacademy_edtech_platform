package vacademy.io.admin_core_service.features.slide_simulation;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.PlatformTransactionManager;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.discussion.repository.DiscussionPostRepository;
import vacademy.io.admin_core_service.features.learner_quiz.service.LearnerQuizAccessService;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;
import vacademy.io.common.exceptions.VacademyException;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** What the learner app is told before a play, and the staff switch that gives an attempt back. */
class SlideSimStatusTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String SLIDE = "slide-1";
    private static final String USER = "learner-1";
    private static final String FILE = "0d6f2c1e-8a4b-4c3d-9e2f-1a2b3c4d5e6f";

    private SlideSimStore store;
    private LearnerQuizAccessService access;
    private InstituteAccessValidator staffCheck;
    private AuthService auth;
    private PlatformTransactionManager transactions;
    private SlideSimProgress progress;
    private SlideSimService service;
    private CustomUserDetails user;

    @BeforeEach
    void setUp() {
        store = mock(SlideSimStore.class);
        access = mock(LearnerQuizAccessService.class);
        staffCheck = mock(InstituteAccessValidator.class);
        auth = mock(AuthService.class);
        transactions = mock(PlatformTransactionManager.class);
        progress = mock(SlideSimProgress.class);
        service = new SlideSimService(store, mock(DiscussionPostRepository.class), access, staffCheck, auth,
                transactions, progress);
        user = mock(CustomUserDetails.class);
        when(user.getUserId()).thenReturn(USER);
        when(access.requireAccess(eq(user), eq(SLIDE), any(), any(), any()))
                .thenReturn(new LearnerQuizAccessService.Access("inst-1", "batch-1", "chapter-1"));
        when(access.hasLiveMembership(user, SLIDE)).thenReturn(true);
    }

    // ── fixtures ─────────────────────────────────────────────────────────────

    private static String manifest(String mode, int maxAttempts, String... partIds) {
        ObjectNode m = MAPPER.createObjectNode();
        m.put("format", 1).put("mode", mode).put("max_attempts", maxAttempts);
        m.putObject("package").put("file_id", FILE).put("version", "0.2.0");
        for (String id : partIds) m.withArray("parts").addObject().put("id", id).put("label", "Part " + id);
        return SimulationManifest.normalise(m.toString(), null, null, true).json();
    }

    private void slide(String status, String kind, String draft, String published) {
        when(store.slideKind(SLIDE)).thenReturn(
                Optional.of(new SlideSimStore.SlideKind(status, "DOCUMENT", kind, draft, published)));
    }

    private void use(SlideSimStore.PartUse... rows) {
        when(store.useOfLearner(USER, SLIDE)).thenReturn(List.of(rows));
    }

    private static SlideSimStore.Attempt attempt(String id, String part, String partLabel, String mode,
                                                 String status, boolean preview, boolean counted) {
        Timestamp started = Timestamp.from(Instant.parse("2026-12-24T13:00:00Z"));
        Timestamp finished = "FINISHED".equals(status) ? Timestamp.from(Instant.parse("2026-12-24T13:00:22Z")) : null;
        return new SlideSimStore.Attempt(id, SLIDE, "inst-1", "batch-1", USER, "key-" + id, "0.2.0", part, partLabel,
                status, "FINISHED".equals(status) ? "survived" : null,
                "FINISHED".equals(status) ? "A quiet start." : null, 9, 6, 1, 22000L, started, started, finished,
                "chapter-1", mode, preview, counted);
    }

    private SlideSimService.Status status() {
        return service.status(user, "inst-1", SLIDE, "batch-the-app-named", "chapter-the-app-named");
    }

    // ── the numbers ──────────────────────────────────────────────────────────

    @Test
    void withListedPartsEachPartHasItsOwnAllowance() {
        slide("PUBLISHED", "SIMULATION", manifest("PRACTICE", 0), manifest("ASSESSMENT", 2, "B00", "B01", "B02"));
        use(new SlideSimStore.PartUse("B00", 1, 1), new SlideSimStore.PartUse("B01", 3, 0),
                new SlideSimStore.PartUse("part-of-an-older-page", 5, 4));

        SlideSimService.Status s = status();

        assertEquals("ASSESSMENT", s.mode());
        assertEquals(2, s.maxAttempts());
        assertFalse(s.preview());
        assertTrue(s.canStart());
        assertEquals(FILE, s.packageFileId());
        assertEquals("0.2.0", s.packageVersion());
        assertEquals(List.of(new SlideSimService.PartStatus("B00", "Part B00", 1, 1, true),
                new SlideSimService.PartStatus("B01", "Part B01", 3, 0, false),
                new SlideSimService.PartStatus("B02", "Part B02", 0, 2, false)), s.parts());
        assertNull(s.left(), "the parts carry the numbers");
        assertEquals(1, s.finishedParts(), "a part the slide no longer lists is not progress");
        assertEquals(3, s.totalParts());
    }

    @Test
    void nothingLeftOnAnyPartMeansNoStart() {
        slide("PUBLISHED", "SIMULATION", null, manifest("ASSESSMENT", 1, "B00", "B01"));
        use(new SlideSimStore.PartUse("B00", 1, 1), new SlideSimStore.PartUse("B01", 2, 0));
        assertFalse(status().canStart());

        use(new SlideSimStore.PartUse("B00", 1, 1));
        assertTrue(status().canStart());
    }

    @Test
    void withNoListedPartsTheAllowanceIsForTheWholeSlide() {
        slide("PUBLISHED", "SIMULATION", null, manifest("ASSESSMENT", 3));
        use(new SlideSimStore.PartUse("", 1, 0), new SlideSimStore.PartUse("anything", 1, 1));

        SlideSimService.Status s = status();

        assertTrue(s.parts().isEmpty());
        assertEquals(1, s.left());
        assertTrue(s.canStart());
        assertEquals(1, s.finishedParts());
        assertEquals(1, s.totalParts());

        use(new SlideSimStore.PartUse("", 2, 0), new SlideSimStore.PartUse("anything", 2, 0));
        assertEquals(0, status().left());
        assertFalse(status().canStart());
        assertEquals(0, status().finishedParts());
    }

    @Test
    void practiceHasNoLimitWhateverNumberIsStored() {
        slide("PUBLISHED", "SIMULATION", null, manifest("PRACTICE", 2, "B00"));
        use(new SlideSimStore.PartUse("B00", 0, 7));

        SlideSimService.Status s = status();

        assertEquals("PRACTICE", s.mode());
        assertEquals(0, s.maxAttempts(), "the number only applies in an assessment");
        assertNull(s.parts().get(0).left());
        assertNull(s.left());
        assertTrue(s.canStart());
        assertEquals(1, s.finishedParts());
    }

    @Test
    void anAssessmentWithoutANumberHasNoLimit() {
        slide("PUBLISHED", "SIMULATION", null, manifest("ASSESSMENT", 0));
        use(new SlideSimStore.PartUse("", 40, 0));

        SlideSimService.Status s = status();

        assertEquals(0, s.maxAttempts());
        assertNull(s.left());
        assertTrue(s.canStart());
    }

    @Test
    void aPreviewIsNeverLimitedAndSeesItsOwnPreviews() {
        slide("PUBLISHED", "SIMULATION", null, manifest("ASSESSMENT", 1, "B00"));
        when(access.hasLiveMembership(user, SLIDE)).thenReturn(false);
        use(new SlideSimStore.PartUse("B00", 4, 0));
        when(store.attemptsOfLearner(USER, SLIDE, true, SlideSimService.OWN_ATTEMPTS))
                .thenReturn(List.of(attempt("a1", "B00", null, "ASSESSMENT", "IN_PROGRESS", true, true)));

        SlideSimService.Status s = status();

        assertTrue(s.preview());
        assertEquals(1, s.maxAttempts(), "staff see how the slide is set");
        assertNull(s.parts().get(0).left());
        assertTrue(s.canStart());
        assertEquals(1, s.attempts().size());
        verify(store, never()).attemptsOfLearner(any(), any(), eq(false), eq(SlideSimService.OWN_ATTEMPTS));
    }

    @Test
    void aSlideThatIsNotPublishedShowsStaffItsDraft() {
        slide("DRAFT", "SIMULATION", manifest("ASSESSMENT", 2, "B00"), null);

        SlideSimService.Status s = status();

        assertTrue(s.preview());
        assertEquals("ASSESSMENT", s.mode());
        assertEquals(FILE, s.packageFileId());
        verify(staffCheck).requireInstituteStaff(user, "inst-1");

        doThrow(new ForbiddenException("not staff")).when(staffCheck).requireInstituteStaff(user, "inst-1");
        assertEquals("This slide is not published yet",
                assertThrows(ForbiddenException.class, this::status).getMessage());
    }

    @Test
    void aSimulationWithNoPageYetSaysSo() {
        slide("PUBLISHED", "SIMULATION", manifest("ASSESSMENT", 2), "");

        SlideSimService.Status s = status();

        assertNull(s.packageFileId());
        assertNull(s.packageVersion());
        assertEquals("PRACTICE", s.mode());
        assertTrue(s.canStart());
    }

    // ── the learner's own attempts ───────────────────────────────────────────

    @Test
    void aLearnerSeesTheirOwnAttemptsWithoutPreviews() {
        slide("PUBLISHED", "SIMULATION", null, manifest("ASSESSMENT", 2, "B00"));
        when(store.attemptsOfLearner(USER, SLIDE, false, SlideSimService.OWN_ATTEMPTS)).thenReturn(List.of(
                attempt("a2", "B00", "1. The handover", "ASSESSMENT", "FINISHED", false, true),
                attempt("a1", "B00", null, "PRACTICE", "IN_PROGRESS", false, false)));

        List<SlideSimService.OwnAttempt> attempts = status().attempts();

        assertEquals(new SlideSimService.OwnAttempt("a2", "B00", "1. The handover", "ASSESSMENT", "FINISHED",
                "A quiet start.", 6, 22000L, "2026-12-24T13:00:00Z", "2026-12-24T13:00:22Z", true), attempts.get(0));
        // The page did not name the part; the slide's own name for it is shown.
        assertEquals(new SlideSimService.OwnAttempt("a1", "B00", "Part B00", "PRACTICE", "IN_PROGRESS", null, 6,
                22000L, "2026-12-24T13:00:00Z", null, false), attempts.get(1));
        verify(store, never()).attemptsOfLearner(any(), any(), eq(true), eq(SlideSimService.OWN_ATTEMPTS));
    }

    // ── who may ask ──────────────────────────────────────────────────────────

    @Test
    void onlyASimulationThatIsThereHasAStatus() {
        slide("PUBLISHED", "HTML", null, null);
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(VacademyException.class, this::status).getStatus());
        slide("DELETED", "SIMULATION", manifest("PRACTICE", 0), manifest("PRACTICE", 0));
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(VacademyException.class, this::status).getStatus());
        when(store.slideKind(SLIDE)).thenReturn(Optional.empty());
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(VacademyException.class, this::status).getStatus());
        verify(store, never()).useOfLearner(any(), any());
    }

    @Test
    void theSameAccessRuleAsRecording() {
        when(access.requireAccess(eq(user), eq(SLIDE), any(), any(), any()))
                .thenThrow(new ForbiddenException(LearnerQuizAccessService.NOT_ENROLLED));
        assertThrows(ForbiddenException.class, this::status);
        verify(access).requireAccess(user, SLIDE, "inst-1", "batch-the-app-named", "chapter-the-app-named");

        assertThrows(ForbiddenException.class, () -> service.status(null, "inst-1", SLIDE, null, null));
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(VacademyException.class,
                () -> service.status(user, "inst-1", " ", null, null)).getStatus());
        verifyNoInteractions(store);
    }

    @Test
    void theStatusIsReadWithoutATransaction() {
        slide("PUBLISHED", "SIMULATION", null, manifest("ASSESSMENT", 2, "B00"));
        status();
        // No transaction, so every read goes to the primary; a read-only one would go to the replica.
        verifyNoInteractions(transactions);
    }

    // ── progress that fell behind ────────────────────────────────────────────

    @Test
    void aLearnerWhoseProgressFellBehindIsBroughtUpToDateWhereTheirAccessWasChecked() {
        // Both parts finished and no attempt left: nothing else would ever write the progress.
        slide("PUBLISHED", "SIMULATION", null, manifest("ASSESSMENT", 1, "B00", "B01"));
        use(new SlideSimStore.PartUse("B00", 1, 1), new SlideSimStore.PartUse("B01", 1, 1));
        when(progress.isBehind(eq(USER), eq(SLIDE), eq("inst-1"), any(), any())).thenReturn(true);

        SlideSimService.Status s = status();

        assertFalse(s.canStart());
        assertEquals(2, s.finishedParts());
        // The institute, chapter and batch of the learner's own membership, not the ones the app named.
        verify(progress).bringUpToDate(user, SLIDE, "inst-1", "chapter-1", "batch-1");
    }

    @Test
    void progressThatIsNotBehindIsLeftAlone() {
        slide("PUBLISHED", "SIMULATION", null, manifest("PRACTICE", 0, "B00", "B01", "B02"));
        use(new SlideSimStore.PartUse("B00", 0, 1));

        status();

        // Asked with the page learners see and what this learner has finished on it.
        ArgumentCaptor<SimulationManifest> page = ArgumentCaptor.forClass(SimulationManifest.class);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Collection<SlideSimStore.PartUse>> finished = ArgumentCaptor.forClass(Collection.class);
        verify(progress).isBehind(eq(USER), eq(SLIDE), eq("inst-1"), page.capture(), finished.capture());
        assertEquals(3, page.getValue().parts().size());
        assertEquals(List.of(new SlideSimStore.PartUse("B00", 0, 1)), List.copyOf(finished.getValue()));
        verify(progress, never()).bringUpToDate(any(), any(), any(), any(), any());
    }

    @Test
    void aPreviewNeverMovesProgress() {
        slide("PUBLISHED", "SIMULATION", null, manifest("PRACTICE", 0, "B00"));
        when(access.hasLiveMembership(user, SLIDE)).thenReturn(false);
        use(new SlideSimStore.PartUse("B00", 0, 1));

        assertTrue(status().preview());

        verifyNoInteractions(progress);
    }

    @Test
    void aFailureWhileCatchingUpLeavesTheAnswerAsItIs() {
        slide("PUBLISHED", "SIMULATION", null, manifest("PRACTICE", 0, "B00"));
        use(new SlideSimStore.PartUse("B00", 0, 1));
        when(progress.isBehind(eq(USER), eq(SLIDE), eq("inst-1"), any(), any())).thenReturn(true);
        doThrow(new IllegalStateException("database away")).when(progress)
                .bringUpToDate(any(), any(), any(), any(), any());
        assertEquals(1, status().finishedParts());
        verify(progress).bringUpToDate(user, SLIDE, "inst-1", "chapter-1", "batch-1");

        when(progress.isBehind(eq(USER), eq(SLIDE), eq("inst-1"), any(), any()))
                .thenThrow(new IllegalStateException("database away"));
        assertEquals(1, status().finishedParts());
    }

    // ── on the wire ──────────────────────────────────────────────────────────

    @Test
    void theAnswerHasTheFieldNamesTheAppsRead() {
        slide("PUBLISHED", "SIMULATION", null, manifest("ASSESSMENT", 2, "B00"));
        use(new SlideSimStore.PartUse("B00", 1, 1));
        when(store.attemptsOfLearner(USER, SLIDE, false, SlideSimService.OWN_ATTEMPTS)).thenReturn(List.of(
                attempt("a1", "B00", "1. The handover", "ASSESSMENT", "FINISHED", false, true)));

        JsonNode json = MAPPER.valueToTree(status());

        assertEquals(List.of("slideId", "mode", "maxAttempts", "preview", "canStart", "packageFileId",
                "packageVersion", "parts", "left", "finishedParts", "totalParts", "attempts"), names(json));
        assertEquals(List.of("id", "label", "used", "left", "finished"), names(json.get("parts").get(0)));
        assertEquals(List.of("attemptId", "part", "partLabel", "mode", "status", "outcomeLabel", "steps", "activeMs",
                "startedAt", "finishedAt", "counted"), names(json.get("attempts").get(0)));
        assertTrue(json.get("left").isNull(), "no number is sent as null, not left out");
        assertEquals(1, json.get("parts").get(0).get("left").asInt());
    }

    private static List<String> names(JsonNode object) {
        List<String> names = new ArrayList<>();
        object.fieldNames().forEachRemaining(names::add);
        return names;
    }

    // ── staff: give an attempt back ──────────────────────────────────────────

    @Test
    void staffGiveAnAttemptBackAndGetTheRow() {
        CustomUserDetails staff = mock(CustomUserDetails.class);
        when(staff.getUserId()).thenReturn("staff-1");
        SlideSimStore.Attempt before = attempt("a1", "B00", "1. The handover", "ASSESSMENT", "FINISHED", false, true);
        SlideSimStore.Attempt after = attempt("a1", "B00", "1. The handover", "ASSESSMENT", "FINISHED", false, false);
        when(store.findAttemptById("a1")).thenReturn(Optional.of(before), Optional.of(after));
        UserDTO learner = new UserDTO();
        learner.setId(USER);
        learner.setFullName("Asha Rao");
        when(auth.getUsersFromAuthServiceByUserIds(List.of(USER))).thenReturn(List.of(learner));

        SlideSimService.AttemptRow row = service.setCounted(staff, "a1", "inst-1", false);

        verify(staffCheck).requireInstituteStaff(staff, "inst-1");
        verify(store).setCounted(eq("a1"), eq(false), eq("staff-1"), any());
        assertFalse(row.counted());
        assertEquals("ASSESSMENT", row.mode());
        assertFalse(row.preview());
        assertEquals("Asha Rao", row.name());
        JsonNode json = MAPPER.valueToTree(row);
        assertTrue(json.has("mode") && json.has("preview") && json.has("counted"));
        assertTrue(json.has("attemptId") && json.has("lastEventAt"), "the fields of step 1 are all still there");
    }

    @Test
    void onlyStaffOfTheAttemptsInstituteMayChangeIt() {
        CustomUserDetails staff = mock(CustomUserDetails.class);
        when(store.findAttemptById("a1")).thenReturn(
                Optional.of(attempt("a1", "B00", null, "ASSESSMENT", "FINISHED", false, true)));

        assertEquals(HttpStatus.NOT_FOUND, assertThrows(VacademyException.class,
                () -> service.setCounted(staff, "a1", "another-institute", false)).getStatus());
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(VacademyException.class,
                () -> service.setCounted(staff, " ", "inst-1", false)).getStatus());
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(VacademyException.class,
                () -> service.setCounted(staff, "a1", "inst-1", null)).getStatus());

        doThrow(new ForbiddenException("not staff")).when(staffCheck).requireInstituteStaff(staff, "inst-1");
        assertThrows(ForbiddenException.class, () -> service.setCounted(staff, "a1", "inst-1", false));
        verify(store, never()).setCounted(any(), anyBoolean(), any(), any());
    }
}
