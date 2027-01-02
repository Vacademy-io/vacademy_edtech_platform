package vacademy.io.community_service.feature.presentation.manager;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.community_service.config.LogLines;
import vacademy.io.community_service.feature.presentation.dto.question.AddPresentationDto;
import vacademy.io.community_service.feature.presentation.dto.question.EditPresentationDto;
import vacademy.io.community_service.feature.presentation.dto.question.PresentationSlideDto;
import vacademy.io.community_service.feature.presentation.dto.question.QuestionDTO;
import vacademy.io.community_service.feature.presentation.entity.Presentation;
import vacademy.io.community_service.feature.presentation.entity.PresentationSlide;
import vacademy.io.community_service.feature.rich_text.dto.AssessmentRichTextDataDTO;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/**
 * Saving a deck: which question a slide shows, and which slides a request may name. Deck-1 has a question
 * slide and an excalidraw slide; deck-2 is another deck, with a question of its own.
 */
class PresentationCrudManagerSlidesTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final DeckStore store = new DeckStore();
    private final PresentationCrudManager manager = store.manager;
    private final LogLines log = new LogLines(PresentationCrudManager.class);
    private Presentation deck;

    @BeforeEach
    void twoDecks() {
        deck = store.deck("deck-1", "institute-1");
        store.question("question-1");
        store.slide("quiz-1", deck, "question", "question-1", 0);
        store.slide("drawing-1", deck, "excalidraw", "file-1", 1);
        Presentation other = store.deck("deck-2", "institute-2");
        store.question("question-2");
        store.slide("quiz-2", other, "question", "question-2", 0);
    }

    @AfterEach
    void stopReading() {
        log.close();
    }

    // ---- bodies ----

    private static PresentationSlideDto slide(String id, String source) {
        PresentationSlideDto slide = new PresentationSlideDto();
        slide.setId(id);
        slide.setSource(source);
        slide.setTitle("Sent title");
        slide.setSlideOrder(0);
        return slide;
    }

    private static QuestionDTO question(String id, String text) {
        QuestionDTO question = new QuestionDTO();
        question.setId(id);
        question.setQuestionType("LONG_ANSWER");
        question.setText(new AssessmentRichTextDataDTO(null, "HTML", text));
        return question;
    }

    private static PresentationSlideDto quiz(String id, String sourceId, QuestionDTO added) {
        PresentationSlideDto slide = slide(id, "question");
        slide.setSourceId(sourceId);
        slide.setAddedQuestion(added);
        return slide;
    }

    private static EditPresentationDto edit(List<PresentationSlideDto> added, List<PresentationSlideDto> updated,
            List<PresentationSlideDto> deleted) {
        EditPresentationDto edit = new EditPresentationDto();
        edit.setId("deck-1");
        edit.setTitle("Sent deck title");
        edit.setAddedSlides(added);
        edit.setUpdatedSlides(updated);
        edit.setDeletedSlides(deleted);
        return edit;
    }

    private static AddPresentationDto add(PresentationSlideDto... slides) {
        AddPresentationDto add = new AddPresentationDto();
        add.setTitle("New deck");
        add.setAddedSlides(List.of(slides));
        return add;
    }

    /** The four requests that store a slide. */
    enum Save {
        ADD_DECK, ADDED_SLIDE, UPDATED_SLIDE, SLIDE_AFTER;

        void send(PresentationCrudManager manager, PresentationSlideDto slide) {
            switch (this) {
                case ADD_DECK -> manager.addPresentation(add(slide), "institute-1");
                case ADDED_SLIDE -> manager.editPresentation(edit(List.of(slide), List.of(), List.of()));
                case UPDATED_SLIDE -> manager.editPresentation(edit(List.of(), List.of(slide), List.of()));
                case SLIDE_AFTER -> manager.addSlideAfterIndex("deck-1", 0, slide);
            }
        }
    }

    private void assertRefused(String message, Consumer<PresentationCrudManager> save) {
        List<String> before = store.everything();

        assertThatThrownBy(() -> save.accept(manager)).isInstanceOf(VacademyException.class).hasMessage(message);

        assertThat(store.everything()).isEqualTo(before);
        assertNothingWritten();
        assertThat(log.warnings()).isEmpty();
    }

    private void assertNothingWritten() {
        assertThat(writes()).isZero();
    }

    /** How many calls so far store something. */
    private long writes() {
        return Stream.of(store.presentations, store.slides, store.questions, store.options)
                .flatMap(table -> mockingDetails(table).getInvocations().stream())
                .map(call -> call.getMethod().getName())
                .filter(name -> name.startsWith("save") || name.startsWith("delete") || name.equals("flush")).count();
    }

    // ---- the question of a slide ----

    @ParameterizedTest
    @EnumSource(value = Save.class, names = {"ADD_DECK", "ADDED_SLIDE", "SLIDE_AFTER"})
    void aNewQuestionSlideShowsTheQuestionMadeFromTheRequest(Save save) {
        List<String> before = store.everything();

        save.send(manager, quiz(null, "question-2", question(null, "Sent text")));

        PresentationSlide made = newestSlide(before);
        assertThat(made.getSourceId()).startsWith("made-question-");
        assertThat(store.storedQuestion(made.getSourceId()).getTextData().getContent()).isEqualTo("Sent text");
        assertThat(log.warnings()).containsExactly("PRESENTATION_SLIDE_SOURCE_IGNORED presentation="
                + made.getPresentation().getId() + " slide=new");
    }

    private PresentationSlide newestSlide(List<String> before) {
        String row = store.everything().stream()
                .filter(line -> line.startsWith("slide made-") && !before.contains(line)).findFirst().orElseThrow();
        return store.stored(row.split(" ")[1]);
    }

    @ParameterizedTest
    @EnumSource(value = Save.class, names = {"ADD_DECK", "ADDED_SLIDE", "SLIDE_AFTER"})
    void aNewQuestionSlideWithoutAQuestionIsRefused(Save save) {
        assertRefused("A question slide needs a question", m -> save.send(m, quiz(null, "question-2", null)));
        // An added question with an id makes no question.
        assertRefused("A question slide needs a question",
                m -> save.send(m, quiz(null, "question-2", question("question-2", "Sent text"))));
        assertRefused("A question slide needs a question", m -> save.send(m, quiz(null, null, null)));
    }

    @ParameterizedTest
    @EnumSource(value = Save.class, names = {"UPDATED_SLIDE", "ADDED_SLIDE", "SLIDE_AFTER"})
    void aStoredQuestionSlideKeepsItsQuestion(Save save) {
        save.send(manager, quiz("quiz-1", "question-2", null));

        assertThat(store.stored("quiz-1").getSourceId()).isEqualTo("question-1");
        assertThat(store.stored("quiz-1").getTitle()).isEqualTo("Sent title");
        assertThat(log.warnings())
                .containsExactly("PRESENTATION_SLIDE_SOURCE_IGNORED presentation=deck-1 slide=quiz-1");
        // The answer of the route shows the slide's own question, with everything the presenter needs.
        QuestionDTO shown = questionOf(manager.getPresentation("deck-1").getBody().getAddedSlides(), "quiz-1");
        assertThat(shown.getText().getContent()).isEqualTo("Text of question-1");
        assertThat(shown.getAutoEvaluationJson()).contains("Answer of question-1");
        assertThat(shown.getExplanationText().getContent()).isEqualTo("Explanation of question-1");
    }

    private static QuestionDTO questionOf(List<PresentationSlideDto> slides, String id) {
        return slides.stream().filter(slide -> id.equals(slide.getId())).findFirst().orElseThrow().getAddedQuestion();
    }

    @Test
    void aStoredQuestionSlideShowsTheQuestionOfItsLastSave() {
        QuestionDTO shown = questionOf(manager.editPresentation(edit(List.of(),
                List.of(quiz("quiz-1", null, question(null, "Second text"))), List.of())).getBody(), "quiz-1");

        assertThat(shown.getText().getContent()).isEqualTo("Second text");
        assertThat(store.stored("quiz-1").getSourceId()).isEqualTo(shown.getId()).startsWith("made-question-");
        assertThat(log.warnings()).isEmpty();
    }

    @Test
    void anUpdatedQuestionIsTheOneTheStoredSlideShows() {
        PresentationSlideDto own = quiz("quiz-1", null, null);
        own.setUpdatedQuestion(question("question-1", "Corrected text"));
        QuestionDTO shown = questionOf(
                manager.editPresentation(edit(List.of(), List.of(own), List.of())).getBody(), "quiz-1");
        assertThat(shown.getText().getContent()).isEqualTo("Corrected text");
        // AddQuestionManager stores it as a new question and leaves the first one as it is.
        assertThat(shown.getId()).startsWith("made-question-");
        assertThat(store.storedQuestion("question-1").getTextData().getContent()).isEqualTo("Text of question-1");
    }

    @ParameterizedTest
    @CsvSource(value = {"quiz-1,question-2", "quiz-1,null", "null,question-1", "drawing-1,file-1"}, nullValues = "null")
    void anyOtherUpdatedQuestionIsRefused(String slideId, String questionId) {
        PresentationSlideDto slide = quiz(slideId, null, question(null, "Sent text"));
        slide.setUpdatedQuestion(question(questionId, "Corrected text"));

        assertRefused("Question not found", m -> m.editPresentation(edit(List.of(), List.of(slide), List.of())));
    }

    @Test
    void anExcalidrawSlideBecomesAQuestionSlideOnlyWithAQuestion() {
        assertRefused("A question slide needs a question",
                m -> Save.UPDATED_SLIDE.send(m, quiz("drawing-1", "question-2", null)));

        Save.UPDATED_SLIDE.send(manager, quiz("drawing-1", null, question(null, "Sent text")));
        assertThat(store.stored("drawing-1").getSource()).isEqualTo("question");
        assertThat(store.stored("drawing-1").getSourceId()).startsWith("made-question-");
    }

    @Test
    void anExcalidrawSlideTakesItsFileFromTheRequest() {
        for (String id : List.of("drawing-1", "quiz-1")) {
            PresentationSlideDto drawing = slide(id, "excalidraw");
            drawing.setSourceId("file-9");
            Save.UPDATED_SLIDE.send(manager, drawing);
            assertThat(store.stored(id).getSource()).isEqualTo("excalidraw");
            assertThat(store.stored(id).getSourceId()).isEqualTo("file-9");
        }
        // Stored as a drawing now, so it is a question slide again only with a question.
        assertThatThrownBy(() -> Save.UPDATED_SLIDE.send(manager, quiz("quiz-1", null, null)))
                .hasMessage("A question slide needs a question");
        assertThat(log.warnings()).isEmpty();
    }

    // ---- the slides of a request ----

    private static String foreign(String id) {
        return "Slide " + id + " does not belong to this presentation";
    }

    @ParameterizedTest
    @ValueSource(strings = {"question", "excalidraw", "Question"})
    void aSlideOfAnotherDeckIsRefusedBeforeAnythingIsWritten(String source) {
        PresentationSlideDto other = slide("quiz-2", source);
        other.setAddedQuestion(question(null, "Sent text"));

        for (Save save : Save.values()) {
            assertRefused(foreign("quiz-2"), m -> save.send(m, other));
        }
        // The last slide of a request that is fine otherwise.
        assertRefused(foreign("quiz-2"), m -> m.editPresentation(edit(
                List.of(quiz(null, null, question(null, "Mine"))),
                List.of(slide("drawing-1", "excalidraw"), other), List.of())));
    }

    @Test
    void aSlideOfAnotherDeckIsNotDeleted() {
        PresentationSlideDto mine = quiz(null, null, question(null, "Mine"));
        PresentationSlideDto drawing = slide("drawing-1", "excalidraw");
        assertRefused(foreign("quiz-2"), m -> m.editPresentation(edit(
                List.of(mine), List.of(drawing), List.of(slide("quiz-1", null), slide("quiz-2", null)))));

        // The same request without that slide is stored.
        manager.editPresentation(edit(List.of(mine), List.of(drawing), List.of(slide("quiz-1", null))));
        assertThat(writes()).isPositive();
        assertThat(store.stored("quiz-1").getStatus()).isEqualTo("DELETED");
        assertThat(deck.getTitle()).isEqualTo("Sent deck title");
    }

    @Test
    void aNewDeckTakesNoStoredSlide() {
        for (String source : List.of("question", "excalidraw")) {
            PresentationSlideDto taken = slide("quiz-1", source);
            taken.setAddedQuestion(question(null, "Sent text"));
            assertRefused(foreign("quiz-1"), m -> Save.ADD_DECK.send(m, taken));
        }
    }

    @Test
    void aSlideThatIsNotStoredIsRefusedToSaveAndSkippedToDelete() {
        for (String source : List.of("question", "excalidraw")) {
            PresentationSlideDto unknown = slide("no-such-slide", source);
            unknown.setAddedQuestion(question(null, "Sent text"));
            for (Save save : Save.values()) {
                assertRefused("Slide not found: no-such-slide", m -> save.send(m, unknown));
            }
        }

        manager.editPresentation(edit(List.of(), List.of(),
                List.of(slide("no-such-slide", null), slide(null, null), slide("quiz-1", null))));
        assertThat(store.stored("quiz-1").getStatus()).isEqualTo("DELETED");
        assertThat(deck.getTitle()).isEqualTo("Sent deck title");
    }

    /** A deck save reads over a slide of another kind, whatever id it has. */
    @Test
    void aSlideOfAnotherKindIsLeftOutOfADeckSave() {
        for (Save save : List.of(Save.ADD_DECK, Save.ADDED_SLIDE, Save.UPDATED_SLIDE)) {
            save.send(manager, slide("quiz-2", "video"));
        }
        assertThat(store.stored("quiz-2").getPresentation().getId()).isEqualTo("deck-2");
        assertThat(store.stored("quiz-2").getTitle()).isEqualTo("Title of quiz-2");
        assertThat(store.everything()).filteredOn(row -> row.startsWith("slide ")).hasSize(3);
    }

    @Test
    void theSlidesOfARequestAreReadOnce() {
        manager.editPresentation(edit(List.of(quiz(null, null, question(null, "New"))),
                List.of(quiz("quiz-1", null, question(null, "First")), slide("drawing-1", "excalidraw")),
                List.of(slide("no-such-slide", null))));

        verify(store.slides, times(1)).findAllById(Set.of("quiz-1", "drawing-1", "no-such-slide"));
        verify(store.slides, never()).findById(any());
    }

    @Test
    void theOrdersMoveOnlyForASlideThatIsAdded() {
        PresentationSlideDto video = slide(null, "video");
        assertRefused("Unknown slide source: video", m -> m.addSlideAfterIndex("deck-1", 0, video));
        assertThat(store.stored("drawing-1").getSlideOrder()).isEqualTo(1);

        PresentationSlideDto drawing = slide(null, "excalidraw");
        drawing.setSourceId("file-9");
        PresentationSlideDto answer = manager.addSlideAfterIndex("deck-1", 0, drawing).getBody();
        assertThat(answer.getSlideOrder()).isEqualTo(1);
        assertThat(answer.getPresentationId()).isEqualTo("deck-1");
        assertThat(answer.getSourceId()).isEqualTo("file-9");
        assertThat(store.stored("drawing-1").getSlideOrder()).isEqualTo(2);
    }

    /** A question that cannot be made leaves the deck, its slides and their order as they are. */
    @ParameterizedTest
    @EnumSource(Save.class)
    void aQuestionThatCannotBeMadeLeavesTheDeckAsItIs(Save save) {
        QuestionDTO unknownType = question(null, "Sent text");
        unknownType.setQuestionType("NO_SUCH_TYPE");
        String id = save == Save.UPDATED_SLIDE ? "quiz-1" : null;
        List<String> before = store.everything();

        assertThatThrownBy(() -> save.send(manager, quiz(id, null, unknownType)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(store.everything()).isEqualTo(before);
        assertNothingWritten();
    }

    // ---- the line ----

    @Test
    void oneLineForARequestAndNoneForWhatIsStoredOrTheFileOfTheSlide() {
        PresentationSlideDto file = quiz("quiz-1", "file-7", question(null, "Sent text"));
        file.setContent("file-7");
        PresentationSlideDto newWithFile = quiz(null, "file-8", question(null, "Sent text"));
        newWithFile.setContent("file-8");
        manager.editPresentation(edit(List.of(newWithFile), List.of(file), List.of()));
        String now = store.stored("quiz-1").getSourceId();
        manager.editPresentation(edit(List.of(), List.of(quiz("quiz-1", now, null)), List.of()));
        manager.editPresentation(edit(List.of(), List.of(quiz("quiz-1", "", null)), List.of()));
        assertThat(log.warnings()).isEmpty();

        manager.editPresentation(edit(List.of(quiz(null, "question-2", question(null, "Sent text"))),
                List.of(quiz("quiz-1", "question-2", null)), List.of()));
        assertThat(log.warnings()).containsExactly("PRESENTATION_SLIDE_SOURCE_IGNORED presentation=deck-1 slide=new");
    }

    // ---- a save as the editor sends it ----

    private static String quizAsSent(String id, int order, String file, String text) {
        String slideId = id == null ? "null" : "\"" + id + "\"";
        return """
                {"id": %s, "presentation_id": "", "title": "%s", "source_id": "%s", "source": "question",
                 "status": "PUBLISHED", "interaction_status": "", "slide_order": %d, "default_time": 0, "content": "%s",
                 "added_question": {"preview_id": "1", "section_id": null, "question_order_in_section": 1,
                  "text": {"id": null, "type": "HTML", "content": "%s"}, "media_id": "",
                  "question_response_type": "AUTO", "question_type": "MCQS", "access_level": "public",
                  "auto_evaluation_json": "{\\"type\\":\\"MCQS\\",\\"data\\":{\\"correctOptionIds\\":[\\"2\\"]}}",
                  "options_json": null, "parsed_evaluation_object": {"correct_option": 2}, "evaluation_type": "auto",
                  "explanation_text": {"id": null, "type": "HTML", "content": ""}, "parent_rich_text_id": "prt_001",
                  "parent_rich_text": {"id": null, "type": "HTML", "content": ""}, "default_question_time_mins": 1,
                  "options": [
                   {"id": %s, "preview_id": "1", "question_id": null, "text": {"id": null, "type": "HTML", "content": "One"},
                    "media_id": "", "option_order": 0, "explanation_text": {"id": null, "type": "HTML", "content": ""}},
                   {"id": null, "preview_id": "2", "question_id": null, "text": {"id": null, "type": "HTML", "content": "Two"},
                    "media_id": "", "option_order": 1, "explanation_text": {"id": null, "type": "HTML", "content": ""}}],
                  "errors": [], "warnings": []}}
                """.formatted(slideId, text, file, order, file, text, id == null ? "null" : "\"option-1\"");
    }

    private static String drawingAsSent(String id, int order, String file) {
        return """
                {"id": "%s", "presentation_id": "", "title": "Slide", "source_id": "%s", "source": "excalidraw",
                 "status": "PUBLISHED", "interaction_status": "", "slide_order": %d, "default_time": 0,
                 "content": "%s", "added_question": null}
                """.formatted(id, file, order, file);
    }

    @Test
    void aSaveOfTheEditorIsStoredWhole() throws Exception {
        store.slide("old-1", deck, "excalidraw", "file-0", 2);
        String body = """
                {"id": "deck-1", "title": "Edited", "description": "", "cover_file_id": "", "status": "PUBLISHED",
                 "added_slides": [%s], "updated_slides": [%s, %s], "deleted_slides": [{"id": "old-1"}]}
                """.formatted(quizAsSent(null, 2, "file-12", "Third"), quizAsSent("quiz-1", 0, "file-10", "First"),
                drawingAsSent("drawing-1", 1, "file-11"));

        List<PresentationSlideDto> answer = manager.editPresentation(JSON.readValue(body, EditPresentationDto.class)).getBody();

        assertThat(answer).extracting(PresentationSlideDto::getSource).containsExactly("question", "excalidraw", "question");
        assertThat(answer).extracting(PresentationSlideDto::getContent).containsExactly("file-10", "file-11", "file-12");
        assertThat(answer.get(1).getSourceId()).isEqualTo("file-11");
        List<QuestionDTO> shown = new ArrayList<>(List.of(answer.get(0).getAddedQuestion(), answer.get(2).getAddedQuestion()));
        assertThat(shown).extracting(question -> question.getText().getContent()).containsExactly("First", "Third");
        assertThat(shown).allSatisfy(question -> {
            assertThat(question.getOptions()).hasSize(2);
            // The right option is the second one, under the id it got when it was stored.
            assertThat(question.getAutoEvaluationJson()).contains(question.getOptions().get(1).getId())
                    .doesNotContain(question.getOptions().get(0).getId());
        });
        assertThat(answer.get(0).getSourceId()).isEqualTo(shown.get(0).getId());
        assertThat(store.stored("old-1").getStatus()).isEqualTo("DELETED");
        assertThat(log.warnings()).isEmpty();
    }
}
