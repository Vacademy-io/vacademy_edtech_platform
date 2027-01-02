package vacademy.io.admin_core_service.features.slide_simulation;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import vacademy.io.admin_core_service.features.slide.dto.AddDocumentSlideDTO;
import vacademy.io.admin_core_service.features.slide.dto.DocumentSlideDTO;
import vacademy.io.admin_core_service.features.slide.entity.DocumentSlide;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.VacademyException;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class SimulationSlideGuardTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String DOC = "doc-1";
    private static final String SLIDE = "slide-1";
    private static final String FILE = "0d6f2c1e-8a4b-4c3d-9e2f-1a2b3c4d5e6f";
    private static final String OTHER_FILE = "7b1e9d30-52aa-4f0e-b6c1-0f9e8d7c6b5a";
    private static final String HTML = "<html><body><table><tr><td>the old page</td></tr></table></body></html>";

    private SlideSimStore store;
    private SimulationSlideGuard guard;

    @BeforeEach
    void setUp() {
        store = mock(SlideSimStore.class);
        guard = new SimulationSlideGuard(store);
        CustomUserDetails user = mock(CustomUserDetails.class);
        when(user.getUserId()).thenReturn("user-1");
        when(user.getFullName()).thenReturn("Asha Rao");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, List.of()));
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    // ── fixtures ─────────────────────────────────────────────────────────────

    /** A manifest as an app sends it: not in the server's order, with a field the server does not know. */
    private static ObjectNode sent(String fileId, String expert) {
        ObjectNode m = MAPPER.createObjectNode();
        m.put("colour", "blue");
        m.putObject("review").put("name", expert).put("role", "Consultant").put("reviewed_on", "2026-12-20");
        m.put("name", "Night at bed 4");
        if (fileId != null) m.putObject("package").put("file_id", fileId).put("version", "0.2.0");
        m.put("format", 1);
        return m;
    }

    /** The same manifest as the server stores it; with {@code signed} its sign-off is recorded. */
    private static String stored(String fileId, String expert, boolean signed) {
        ObjectNode m = sent(fileId, expert);
        if (signed) ((ObjectNode) m.get("review")).put("confirm", true);
        return SimulationManifest.normalise(m.toString(), null, new SimulationManifest.Stamp("user-0",
                "Earlier Person", Instant.parse("2026-12-01T10:00:00Z")), false).json();
    }

    private static DocumentSlide row(String type, String data, String published) {
        DocumentSlide row = new DocumentSlide();
        row.setId(DOC);
        row.setType(type);
        row.setData(data);
        row.setPublishedData(published);
        row.setTotalPages(1);
        row.setPublishedDocumentTotalPages(1);
        return row;
    }

    private static DocumentSlideDTO request(String type, String data, String published) {
        DocumentSlideDTO request = new DocumentSlideDTO();
        request.setId(DOC);
        request.setType(type);
        request.setData(data);
        request.setPublishedData(published);
        request.setTotalPages(1);
        request.setPublishedDocumentTotalPages(1);
        return request;
    }

    private static AddDocumentSlideDTO add(String status, DocumentSlideDTO document) {
        AddDocumentSlideDTO add = new AddDocumentSlideDTO();
        add.setId(SLIDE);
        add.setStatus(status);
        add.setNewSlide(true);
        add.setDocumentSlide(document);
        return add;
    }

    /** Every refusal is a 400: a 409 would be offered to staff as "publish anyway". */
    private static void refused(String message, Executable call) {
        VacademyException e = assertThrows(VacademyException.class, call);
        assertEquals(HttpStatus.BAD_REQUEST, e.getStatus());
        assertEquals(message, e.getMessage());
    }

    private static JsonNode json(String text) throws Exception {
        return MAPPER.readTree(text);
    }

    // ── other kinds ──────────────────────────────────────────────────────────

    @Test
    void aSaveThatHasNothingToDoWithSimulationsIsLeftAsItIs() {
        DocumentSlide stored = row("HTML", HTML, HTML);
        DocumentSlideDTO request = request("DOC", "<p>short</p>", "<p>short</p>");

        guard.beforeUpdate(stored, request, "PUBLISHED", "PUBLISHED");
        guard.beforeSave(stored);

        assertEquals("<p>short</p>", request.getData());
        assertEquals("<p>short</p>", request.getPublishedData());
        assertEquals(1, request.getTotalPages());
        assertEquals(1, request.getPublishedDocumentTotalPages());
        assertFalse(request.isForcePublish(), "the guard against a wiped page still runs");
        assertFalse(request.isForceOverwrite());
        assertEquals(1, stored.getTotalPages());
        assertEquals(1, stored.getPublishedDocumentTotalPages());
        assertEquals(HTML, guard.restoredDraft(stored, HTML));
        verifyNoInteractions(store);
    }

    // ── a simulation stays a simulation ──────────────────────────────────────

    @Test
    void aSaveThatNamesAnotherKindForASimulationIsRefused() {
        String manifest = stored(FILE, "Dr Meera Nair", false);
        for (String status : new String[] {"DRAFT", "UNSYNC", "PUBLISHED"}) {
            for (String kind : new String[] {"HTML", "DOC", "PDF", "GAME", "simulation"}) {
                DocumentSlideDTO request = request(kind, HTML, HTML);
                request.setForcePublish(true);
                request.setForceOverwrite(true);
                refused(SimulationSlideGuard.IS_SIMULATION,
                        () -> guard.beforeUpdate(row("SIMULATION", manifest, manifest), request, status, "PUBLISHED"));
            }
        }
    }

    @Test
    void withTheFlagASimulationBecomesAnotherKindAndTheGuardStepsAside() {
        String manifest = stored(FILE, "Dr Meera Nair", false);
        DocumentSlideDTO request = request("HTML", null, HTML);
        request.setAllowTypeChange(true);

        guard.beforeUpdate(row("SIMULATION", manifest, manifest), request, "PUBLISHED", "PUBLISHED");

        assertEquals(HTML, request.getPublishedData());
        assertEquals(1, request.getPublishedDocumentTotalPages(), "the other kind's page count is its own business");
        assertFalse(request.isForcePublish());
        assertFalse(request.isForceOverwrite());
    }

    @Test
    void theWayBackOnASlideLearnersCanSeeIsAPublishThatCarriesTheOtherKindsContent() {
        String manifest = stored(FILE, "Dr Meera Nair", false);
        // A draft save would change the kind at once and leave the manifest as the page learners get.
        for (String status : new String[] {"DRAFT", "UNSYNC"}) {
            DocumentSlideDTO hasLiveCopy = request("HTML", HTML, null);
            hasLiveCopy.setAllowTypeChange(true);
            refused(SimulationSlideGuard.PUBLISH_TO_CHANGE_BACK,
                    () -> guard.beforeUpdate(row("SIMULATION", manifest, manifest), hasLiveCopy, status, "DRAFT"));

            for (String before : new String[] {"PUBLISHED", "UNSYNC"}) {
                DocumentSlideDTO live = request("HTML", HTML, null);
                live.setAllowTypeChange(true);
                refused(SimulationSlideGuard.PUBLISH_TO_CHANGE_BACK,
                        () -> guard.beforeUpdate(row("SIMULATION", manifest, null), live, status, before));
            }
        }
        // The same row sits behind another slide that learners can see.
        when(store.documentIsLive(DOC)).thenReturn(true);
        DocumentSlideDTO shared = request("HTML", HTML, null);
        shared.setAllowTypeChange(true);
        refused(SimulationSlideGuard.PUBLISH_TO_CHANGE_BACK,
                () -> guard.beforeUpdate(row("SIMULATION", manifest, null), shared, "DRAFT", "DRAFT"));

        // And the publish must carry the page it publishes.
        for (String nothing : new String[] {null, "  "}) {
            DocumentSlideDTO empty = request("HTML", HTML, nothing);
            empty.setAllowTypeChange(true);
            refused(SimulationSlideGuard.NEEDS_ITS_CONTENT, () -> guard.beforeUpdate(
                    row("SIMULATION", manifest, manifest), empty, "PUBLISHED", "PUBLISHED"));
        }
    }

    @Test
    void theWayBackOnASlideLearnersNeverSawIsADraftSaveThatCarriesTheContent() {
        String manifest = stored(FILE, "Dr Meera Nair", false);
        DocumentSlideDTO request = request("HTML", HTML, null);
        request.setAllowTypeChange(true);

        guard.beforeUpdate(row("SIMULATION", manifest, null), request, "DRAFT", "DRAFT");

        assertEquals(HTML, request.getData());
        assertEquals(1, request.getTotalPages());
        assertFalse(request.isForceOverwrite());

        DocumentSlideDTO empty = request("HTML", " ", null);
        empty.setAllowTypeChange(true);
        refused(SimulationSlideGuard.NEEDS_ITS_CONTENT,
                () -> guard.beforeUpdate(row("SIMULATION", manifest, null), empty, "DRAFT", "DRAFT"));
    }

    // ── another kind becomes a simulation only on purpose ────────────────────

    @Test
    void anotherKindDoesNotBecomeASimulationWithoutTheFlag() {
        String manifest = sent(FILE, "").toString();
        for (String status : new String[] {"DRAFT", "UNSYNC", "PUBLISHED"}) {
            DocumentSlideDTO request = request("SIMULATION", manifest, manifest);
            request.setForcePublish(true);
            request.setForceOverwrite(true);
            refused(SimulationSlideGuard.NOT_SIMULATION,
                    () -> guard.beforeUpdate(row("HTML", HTML, null), request, status, "DRAFT"));
        }
    }

    @Test
    void aPublishedSaveWithTheFlagTurnsASlideIntoASimulationInOneGo() throws Exception {
        DocumentSlideDTO request = request("SIMULATION", null, sent(FILE, "").toString());
        request.setAllowTypeChange(true);

        guard.beforeUpdate(row("HTML", HTML, HTML), request, "PUBLISHED", "PUBLISHED");

        JsonNode published = json(request.getPublishedData());
        assertEquals(FILE, published.at("/package/file_id").asText());
        assertFalse(published.has("colour"));
        assertNull(request.getData());
        assertNull(request.getTotalPages());
        assertNull(request.getPublishedDocumentTotalPages());
        // The old page had a table; without these the "you are removing a table" check would stop the change.
        assertTrue(request.isForcePublish());
        assertTrue(request.isForceOverwrite());
    }

    @Test
    void aPublishedChangeMustCarryASimulationThatCanBePublished() {
        DocumentSlide stored = row("HTML", HTML, HTML);
        String draftOnly = sent(null, "").toString();

        DocumentSlideDTO nothing = request("SIMULATION", sent(FILE, "").toString(), null);
        nothing.setAllowTypeChange(true);
        refused(SimulationSlideGuard.NEEDS_ITS_SIMULATION,
                () -> guard.beforeUpdate(stored, nothing, "PUBLISHED", "PUBLISHED"));

        DocumentSlideDTO blank = request("SIMULATION", null, "  ");
        blank.setAllowTypeChange(true);
        refused(SimulationSlideGuard.NEEDS_ITS_SIMULATION,
                () -> guard.beforeUpdate(stored, blank, "PUBLISHED", "PUBLISHED"));

        DocumentSlideDTO noPage = request("SIMULATION", null, draftOnly);
        noPage.setAllowTypeChange(true);
        refused(SimulationManifest.NO_PACKAGE, () -> guard.beforeUpdate(stored, noPage, "PUBLISHED", "PUBLISHED"));

        DocumentSlideDTO oldPage = request("SIMULATION", null, HTML);
        oldPage.setAllowTypeChange(true);
        refused(SimulationManifest.UNREADABLE, () -> guard.beforeUpdate(stored, oldPage, "PUBLISHED", "PUBLISHED"));
    }

    @Test
    void aDraftSaveWithTheFlagChangesOnlyASlideLearnersNeverSaw() throws Exception {
        DocumentSlideDTO request = request("SIMULATION", sent(null, "").toString(), null);
        request.setAllowTypeChange(true);

        guard.beforeUpdate(row("HTML", HTML, null), request, "DRAFT", "DRAFT");

        assertEquals("Night at bed 4", json(request.getData()).get("name").asText());
        assertNull(request.getPublishedData());
        assertNull(request.getTotalPages());
        assertTrue(request.isForceOverwrite());
    }

    @Test
    void aDraftSaveNeverChangesTheKindOfASlideThatIsOrWasPublished() {
        String manifest = sent(FILE, "").toString();
        for (String status : new String[] {"DRAFT", "UNSYNC"}) {
            // Published content is still stored.
            DocumentSlideDTO hasLiveCopy = request("SIMULATION", manifest, null);
            hasLiveCopy.setAllowTypeChange(true);
            refused(SimulationSlideGuard.PUBLISH_TO_CHANGE,
                    () -> guard.beforeUpdate(row("HTML", HTML, HTML), hasLiveCopy, status, "DRAFT"));

            // Published by its status alone: learners are shown the draft.
            for (String before : new String[] {"PUBLISHED", "UNSYNC"}) {
                DocumentSlideDTO live = request("SIMULATION", manifest, null);
                live.setAllowTypeChange(true);
                refused(SimulationSlideGuard.PUBLISH_TO_CHANGE,
                        () -> guard.beforeUpdate(row("HTML", HTML, null), live, status, before));
            }
        }
        // The same row sits behind another slide that learners can see.
        when(store.documentIsLive(DOC)).thenReturn(true);
        DocumentSlideDTO shared = request("SIMULATION", manifest, null);
        shared.setAllowTypeChange(true);
        refused(SimulationSlideGuard.PUBLISH_TO_CHANGE,
                () -> guard.beforeUpdate(row("HTML", HTML, null), shared, "DRAFT", "DRAFT"));
    }

    @Test
    void aDraftChangeMustCarryTheSimulation() {
        DocumentSlideDTO request = request("SIMULATION", " ", null);
        request.setAllowTypeChange(true);
        refused(SimulationSlideGuard.NEEDS_ITS_SIMULATION,
                () -> guard.beforeUpdate(row("HTML", HTML, null), request, "DRAFT", "DRAFT"));
    }

    @Test
    void noSignOffRecordIsCarriedOverFromWhatAnotherKindStored() throws Exception {
        // A page slide whose content was written to look like a signed-off simulation.
        String lookalike = stored(FILE, "Dr Meera Nair", true);
        assertEquals("user-0", json(lookalike).at("/review/recorded_by").asText());
        DocumentSlideDTO request = request("SIMULATION", sent(FILE, "Dr Meera Nair").toString(), null);
        request.setAllowTypeChange(true);

        guard.beforeUpdate(row("HTML", lookalike, null), request, "DRAFT", "DRAFT");

        assertEquals("Dr Meera Nair", json(request.getData()).at("/review/name").asText());
        assertEquals("", json(request.getData()).at("/review/recorded_by").asText());
        assertEquals("", json(request.getData()).at("/review/file_id").asText());
    }

    // ── saving a simulation ──────────────────────────────────────────────────

    @Test
    void aDraftSaveStoresTheServersCopyOfTheManifest() throws Exception {
        String before = stored(FILE, "Dr Meera Nair", false);
        for (String kind : new String[] {"SIMULATION", null, ""}) {
            for (String status : new String[] {"DRAFT", "UNSYNC"}) {
                // The staff app's Save Draft also sends a published copy on a live slide; only a publish reads it.
                DocumentSlideDTO request = request(kind, sent(OTHER_FILE, "Dr Meera Nair").toString(), "left alone");

                guard.beforeUpdate(row("SIMULATION", before, before), request, status, "PUBLISHED");

                assertEquals(stored(OTHER_FILE, "Dr Meera Nair", false), request.getData());
                assertEquals("left alone", request.getPublishedData());
                assertNull(request.getTotalPages());
                assertNull(request.getPublishedDocumentTotalPages());
                assertTrue(request.isForcePublish());
                assertTrue(request.isForceOverwrite());
            }
        }
        verifyNoInteractions(store);
    }

    @Test
    void aSaveWithNoContentLeavesTheStoredDraftAlone() {
        String before = stored(FILE, "", false);
        for (String nothing : new String[] {null, "", "  \n"}) {
            DocumentSlideDTO request = request("SIMULATION", nothing, null);
            guard.beforeUpdate(row("SIMULATION", before, null), request, "DRAFT", "DRAFT");
            assertNull(request.getData(), "the draft handler writes nothing for null");
        }
    }

    @Test
    void aManifestThatBreaksARuleIsRefusedWithTheReason() {
        String before = stored(FILE, "", false);
        DocumentSlide stored = row("SIMULATION", before, before);

        refused(SimulationManifest.BAD_FILE, () -> guard.beforeUpdate(stored,
                request("SIMULATION", sent("https://elsewhere.example/sim.html", "").toString(), null), "DRAFT",
                "PUBLISHED"));
        refused(SimulationManifest.UNREADABLE,
                () -> guard.beforeUpdate(stored, request("SIMULATION", HTML, null), "UNSYNC", "PUBLISHED"));
        // In a publish the draft copy is not stored, and is still not allowed to be anything at all.
        refused(SimulationManifest.UNREADABLE, () -> guard.beforeUpdate(stored,
                request("SIMULATION", HTML, sent(FILE, "").toString()), "PUBLISHED", "PUBLISHED"));
    }

    @Test
    void recordingASignOffStampsTheSignedInPerson() throws Exception {
        String before = stored(FILE, "", false);
        ObjectNode withRequest = sent(FILE, "Dr Meera Nair");
        ((ObjectNode) withRequest.get("review")).put("confirm", true).put("recorded_by_name", "The Dean");
        DocumentSlideDTO request = request("SIMULATION", withRequest.toString(), null);

        guard.beforeUpdate(row("SIMULATION", before, before), request, "UNSYNC", "PUBLISHED");

        JsonNode review = json(request.getData()).get("review");
        assertEquals("user-1", review.get("recorded_by").asText());
        assertEquals("Asha Rao", review.get("recorded_by_name").asText());
        assertEquals(FILE, review.get("file_id").asText());
        assertFalse(review.get("recorded_at").asText().isEmpty());

        SecurityContextHolder.clearContext();
        refused(SimulationManifest.NO_ONE_TO_RECORD, () -> guard.beforeUpdate(row("SIMULATION", before, before),
                request("SIMULATION", withRequest.toString(), null), "UNSYNC", "PUBLISHED"));
    }

    @Test
    void aPublishKeepsTheSignOffThatWasRecordedOnTheDraft() throws Exception {
        String signedDraft = stored(FILE, "Dr Meera Nair", true);
        String live = stored(FILE, "", false);
        // What the staff app's Publish sends: the manifest twice, with no request to record.
        String fromEditor = sent(FILE, "Dr Meera Nair").toString();
        DocumentSlideDTO request = request("SIMULATION", fromEditor, fromEditor);

        guard.beforeUpdate(row("SIMULATION", signedDraft, live), request, "PUBLISHED", "UNSYNC");

        assertEquals(signedDraft, request.getPublishedData());
        assertEquals("user-0", json(request.getPublishedData()).at("/review/recorded_by").asText());
    }

    @Test
    void aPublishWithNoContentOfItsOwnPublishesTheStoredDraft() {
        String draft = stored(OTHER_FILE, "Dr Meera Nair", true);
        String live = stored(FILE, "", false);
        for (String nothing : new String[] {null, "", "   "}) {
            DocumentSlideDTO request = request("SIMULATION", null, nothing);
            guard.beforeUpdate(row("SIMULATION", draft, live), request, "PUBLISHED", "UNSYNC");
            assertEquals(draft, request.getPublishedData());
            assertNull(request.getPublishedDocumentTotalPages());
        }
        // No draft stored: what is live is published again, never an empty value.
        DocumentSlideDTO request = request("SIMULATION", null, null);
        guard.beforeUpdate(row("SIMULATION", null, live), request, "PUBLISHED", "PUBLISHED");
        assertEquals(live, request.getPublishedData());
    }

    @Test
    void aPublishNeedsThePageWhereverItsContentComesFrom() {
        String noPage = stored(null, "", false);

        refused(SimulationManifest.NO_PACKAGE, () -> guard.beforeUpdate(row("SIMULATION", noPage, null),
                request("SIMULATION", null, null), "PUBLISHED", "DRAFT"));
        refused(SimulationManifest.NO_PACKAGE, () -> guard.beforeUpdate(row("SIMULATION", noPage, null),
                request("SIMULATION", noPage, noPage), "PUBLISHED", "DRAFT"));
        refused(SimulationManifest.NO_PACKAGE, () -> guard.beforeUpdate(row("SIMULATION", null, null),
                request("SIMULATION", null, null), "published", "DRAFT"));
    }

    @Test
    void aSimulationNeverHasAPageCount() {
        DocumentSlide stored = row("SIMULATION", stored(FILE, "", false), null);
        guard.beforeSave(stored);
        assertNull(stored.getTotalPages());
        assertNull(stored.getPublishedDocumentTotalPages());
    }

    // ── the "new slide" route ────────────────────────────────────────────────

    @Test
    void anAddNeverOverwritesASimulation() {
        when(store.documentKind(DOC)).thenReturn(Optional.of("SIMULATION"));
        DocumentSlideDTO page = request("HTML", HTML, null);
        page.setAllowTypeChange(true);
        page.setForceOverwrite(true);
        refused(SimulationSlideGuard.ALREADY_EXISTS, () -> guard.beforeAdd(add("DRAFT", page)));
        refused(SimulationSlideGuard.ALREADY_EXISTS,
                () -> guard.beforeAdd(add("DRAFT", request("SIMULATION", sent(FILE, "").toString(), null))));
    }

    @Test
    void anAddNeverTurnsAStoredRowIntoASimulation() {
        when(store.documentKind(DOC)).thenReturn(Optional.of("HTML"));
        DocumentSlideDTO simulation = request("SIMULATION", sent(FILE, "").toString(), null);
        simulation.setAllowTypeChange(true);
        refused(SimulationSlideGuard.ALREADY_EXISTS, () -> guard.beforeAdd(add("PUBLISHED", simulation)));
    }

    @Test
    void anAddNeverReusesTheIdOfAStoredSlideWhenASimulationIsInvolved() {
        // The slide id is in use by a simulation, and the request brings a new document row of another kind.
        when(store.documentKind(DOC)).thenReturn(Optional.empty());
        when(store.documentKindOfSlide(SLIDE)).thenReturn(Optional.of("SIMULATION"));
        refused(SimulationSlideGuard.ALREADY_EXISTS, () -> guard.beforeAdd(add("DRAFT", request("HTML", HTML, null))));

        // The slide id is in use by a video slide, and the request is a simulation.
        when(store.documentKindOfSlide(SLIDE)).thenReturn(Optional.of(""));
        refused(SimulationSlideGuard.ALREADY_EXISTS,
                () -> guard.beforeAdd(add("DRAFT", request("SIMULATION", sent(FILE, "").toString(), null))));
    }

    @Test
    void anAddOfAnotherKindOverAnotherKindIsLeftAsItWas() {
        when(store.documentKind(DOC)).thenReturn(Optional.of("HTML"));
        when(store.documentKindOfSlide(SLIDE)).thenReturn(Optional.of("HTML"));
        DocumentSlideDTO page = request("HTML", HTML, null);

        assertDoesNotThrow(() -> guard.beforeAdd(add("DRAFT", page)));

        assertEquals(HTML, page.getData());
        assertEquals(1, page.getTotalPages());
        assertDoesNotThrow(() -> guard.beforeAdd(add("DRAFT", null)));
    }

    @Test
    void aNewSimulationIsCheckedLikeAnyOtherSave() throws Exception {
        when(store.documentKind(DOC)).thenReturn(Optional.empty());
        when(store.documentKindOfSlide(SLIDE)).thenReturn(Optional.empty());

        DocumentSlideDTO draft = request("SIMULATION", sent(null, "").toString(), null);
        guard.beforeAdd(add("DRAFT", draft));
        assertEquals(stored(null, "", false), draft.getData());
        assertNull(draft.getTotalPages());
        assertNull(draft.getPublishedDocumentTotalPages());

        // Any status but DRAFT publishes the content at once, so it needs its page.
        for (String status : new String[] {"PUBLISHED", "UNSYNC", "draft"}) {
            refused(SimulationManifest.NO_PACKAGE,
                    () -> guard.beforeAdd(add(status, request("SIMULATION", sent(null, "").toString(), null))));
        }
        DocumentSlideDTO published = request("SIMULATION", sent(FILE, "").toString(), null);
        guard.beforeAdd(add("PUBLISHED", published));
        assertEquals(FILE, json(published.getData()).at("/package/file_id").asText());

        refused(SimulationManifest.UNREADABLE, () -> guard.beforeAdd(add("DRAFT", request("SIMULATION", null, null))));
        refused(SimulationManifest.UNREADABLE, () -> guard.beforeAdd(add("DRAFT", request("SIMULATION", HTML, null))));
        refused(SimulationManifest.NO_PACKAGE,
                () -> guard.beforeAdd(add("PUBLISHED", request("SIMULATION", " ", null))));
    }

    // ── history ──────────────────────────────────────────────────────────────

    @Test
    void aSimulationTakesBackOnlyAVersionThatIsASimulation() {
        String now = stored(FILE, "", false);
        DocumentSlide stored = row("SIMULATION", now, now);

        assertEquals(stored(OTHER_FILE, "", false), guard.restoredDraft(stored, sent(OTHER_FILE, "").toString()));
        refused(SimulationSlideGuard.NOT_A_SIMULATION_VERSION, () -> guard.restoredDraft(stored, HTML));
        refused(SimulationSlideGuard.NOT_A_SIMULATION_VERSION, () -> guard.restoredDraft(stored, "{\"format\":3}"));
    }

    @Test
    void aSignOffRecordIsNotBroughtBackFromHistory() throws Exception {
        String old = stored(OTHER_FILE, "Dr Old Expert", true);
        String now = stored(FILE, "Dr Meera Nair", true);

        // Another expert's name comes back with the old version; the record that somebody recorded it does not.
        JsonNode other = json(guard.restoredDraft(row("SIMULATION", now, now), old));
        assertEquals("Dr Old Expert", other.at("/review/name").asText());
        assertEquals("", other.at("/review/recorded_by").asText());

        // The same expert as now: the record the slide holds now stays, for the page it was recorded for.
        JsonNode same = json(guard.restoredDraft(row("SIMULATION", now, now),
                stored(OTHER_FILE, "Dr Meera Nair", false)));
        assertEquals(OTHER_FILE, same.at("/package/file_id").asText());
        assertEquals(FILE, same.at("/review/file_id").asText());
    }

    // ── marking complete by hand ─────────────────────────────────────────────

    @Test
    void aSimulationIsNotMarkedCompleteByHand() {
        when(store.slideKind(SLIDE)).thenReturn(Optional.of(
                new SlideSimStore.SlideKind("PUBLISHED", "DOCUMENT", "SIMULATION", null, null)));
        refused(SimulationSlideGuard.COMPLETES_ITSELF, () -> guard.refuseHandCompletion(SLIDE));
    }

    @Test
    void everyOtherSlideCanStillBeMarkedCompleteByHand() {
        when(store.slideKind("page")).thenReturn(Optional.of(
                new SlideSimStore.SlideKind("PUBLISHED", "DOCUMENT", "HTML", null, null)));
        when(store.slideKind("video")).thenReturn(Optional.of(
                new SlideSimStore.SlideKind("PUBLISHED", "VIDEO", null, null, null)));
        when(store.slideKind("gone")).thenReturn(Optional.empty());

        assertDoesNotThrow(() -> guard.refuseHandCompletion("page"));
        assertDoesNotThrow(() -> guard.refuseHandCompletion("video"));
        assertDoesNotThrow(() -> guard.refuseHandCompletion("gone"));
        assertDoesNotThrow(() -> guard.refuseHandCompletion(" "));
        assertDoesNotThrow(() -> guard.refuseHandCompletion(null));
    }

    // ── the flag on the wire ─────────────────────────────────────────────────

    @Test
    void theFlagIsReadFromARequestAndNeverWrittenOut() throws Exception {
        assertTrue(MAPPER.readValue("{\"type\":\"HTML\",\"allow_type_change\":true}", DocumentSlideDTO.class)
                .isAllowTypeChange());
        assertFalse(MAPPER.readValue("{\"type\":\"HTML\"}", DocumentSlideDTO.class).isAllowTypeChange());

        DocumentSlideDTO sent = new DocumentSlideDTO();
        sent.setAllowTypeChange(true);
        JsonNode out = MAPPER.valueToTree(sent);
        assertFalse(out.has("allow_type_change"));
        assertFalse(out.has("allowTypeChange"));
        assertTrue(out.has("force_publish"), "the fields beside it are written as before");
    }
}
