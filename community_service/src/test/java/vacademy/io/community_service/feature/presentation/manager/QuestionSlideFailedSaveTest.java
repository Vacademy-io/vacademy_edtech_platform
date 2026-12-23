package vacademy.io.community_service.feature.presentation.manager;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import vacademy.io.community_service.feature.presentation.dto.question.EditPresentationDto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;

/** A drawing that a save turns into a question slide: it stays a drawing when its question cannot be stored. */
class QuestionSlideFailedSaveTest {

    private final DeckStore store = new DeckStore();

    /** Deck-1 with one drawing, and a save that sends a question for it. */
    private EditPresentationDto save(String questionType) throws Exception {
        store.question("question-2");
        store.slide("drawing-1", store.deck("deck-1", "institute-1"), "excalidraw", "question-2", 0);
        return new ObjectMapper().readValue("""
                {"id":"deck-1","added_slides":[],"deleted_slides":[],"updated_slides":[{"id":"drawing-1",
                 "source":"question","slide_order":0,"added_question":{"question_type":"%s",
                 "text":{"type":"HTML","content":"Sent"},
                 "options":[{"preview_id":"1","text":{"type":"HTML","content":"One"}}],
                 "auto_evaluation_json":"{\\"type\\":\\"MCQS\\",\\"data\\":{\\"correctOptionIds\\":[\\"1\\"]}}"}}]}
                """.formatted(questionType), EditPresentationDto.class);
    }

    @Test
    void whenTheOptionsCannotBeStored() throws Exception {
        EditPresentationDto save = save("MCQS");
        doThrow(new IllegalStateException("not stored")).when(store.options).saveAll(any());
        assertThatThrownBy(() -> store.manager.editPresentation(save)).hasMessage("not stored");
        assertThat(store.stored("drawing-1").getSource()).isEqualTo("excalidraw");
        assertThat(store.stored("drawing-1").getSourceId()).isEqualTo("question-2");
    }

    @Test
    void whenTheQuestionCannotBeMade() throws Exception {
        EditPresentationDto save = save("NO_SUCH_TYPE");
        assertThatThrownBy(() -> store.manager.editPresentation(save)).isInstanceOf(IllegalArgumentException.class);
        assertThat(store.stored("drawing-1").getSource()).isEqualTo("excalidraw");
        assertThat(store.stored("drawing-1").getSourceId()).isEqualTo("question-2");
    }

    /** The first slide of the request keeps its question when the question of the second cannot be stored. */
    @Test
    void whenTheQuestionOfALaterSlideCannotBeMade() throws Exception {
        EditPresentationDto save = save("NO_SUCH_TYPE");
        store.question("question-1");
        store.slide("quiz-1", store.presentations.findById("deck-1").orElseThrow(), "question", "question-1", 1);
        EditPresentationDto good = new ObjectMapper().readValue("""
                {"updated_slides":[{"id":"quiz-1","source":"question","title":"Sent title","slide_order":1,
                 "added_question":{"question_type":"LONG_ANSWER","text":{"type":"HTML","content":"Sent"}}}]}
                """, EditPresentationDto.class);
        save.getUpdatedSlides().add(0, good.getUpdatedSlides().get(0));
        assertThatThrownBy(() -> store.manager.editPresentation(save)).isInstanceOf(IllegalArgumentException.class);
        assertThat(store.stored("quiz-1").getSourceId()).isEqualTo("question-1");
        assertThat(store.stored("quiz-1").getTitle()).isEqualTo("Title of quiz-1");

        save.getUpdatedSlides().remove(1);
        store.manager.editPresentation(save);
        assertThat(store.stored("quiz-1").getSourceId()).startsWith("made-question-");
        assertThat(store.stored("quiz-1").getTitle()).isEqualTo("Sent title");
    }

    @Test
    void aSaveThatWorksMakesItAQuestionSlide() throws Exception {
        store.manager.editPresentation(save("MCQS"));
        assertThat(store.stored("drawing-1").getSource()).isEqualTo("question");
        assertThat(store.stored("drawing-1").getSourceId()).startsWith("made-question-");
    }
}
