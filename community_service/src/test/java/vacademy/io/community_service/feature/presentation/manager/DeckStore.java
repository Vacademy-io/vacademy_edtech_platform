package vacademy.io.community_service.feature.presentation.manager;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.community_service.feature.presentation.entity.Presentation;
import vacademy.io.community_service.feature.presentation.entity.PresentationSlide;
import vacademy.io.community_service.feature.presentation.entity.question.Question;
import vacademy.io.community_service.feature.presentation.repository.OptionRepository;
import vacademy.io.community_service.feature.presentation.repository.PresentationRepository;
import vacademy.io.community_service.feature.presentation.repository.PresentationSlideRepository;
import vacademy.io.community_service.feature.presentation.repository.QuestionRepository;
import vacademy.io.community_service.feature.rich_text.entity.AssessmentRichTextData;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.StreamSupport;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

/**
 * The real {@link PresentationCrudManager} and {@link AddQuestionManager} over tables kept in memory. A row is
 * the object the manager works with, so a change that was made but not saved is seen as well.
 */
public final class DeckStore {

    public final PresentationRepository presentations = mock(PresentationRepository.class);
    public final PresentationSlideRepository slides = mock(PresentationSlideRepository.class);
    public final QuestionRepository questions = mock(QuestionRepository.class);
    public final OptionRepository options = mock(OptionRepository.class);
    public final PresentationCrudManager manager = new PresentationCrudManager();

    private final Map<String, Presentation> decks = new LinkedHashMap<>();
    private final Map<String, PresentationSlide> slideRows = new LinkedHashMap<>();
    private final Map<String, Question> questionRows = new LinkedHashMap<>();
    private int made;

    public DeckStore() {
        lenient().when(presentations.findById(anyString()))
                .thenAnswer(call -> Optional.ofNullable(decks.get(call.<String>getArgument(0))));
        lenient().when(presentations.save(any(Presentation.class))).thenAnswer(call -> {
            Presentation deck = call.getArgument(0);
            if (deck.getId() == null) deck.setId("made-deck-" + ++made);
            decks.put(deck.getId(), deck);
            return deck;
        });
        lenient().when(slides.findById(anyString()))
                .thenAnswer(call -> Optional.ofNullable(slideRows.get(call.<String>getArgument(0))));
        lenient().when(slides.findAllById(any())).thenAnswer(call -> StreamSupport
                .stream(call.<Iterable<String>>getArgument(0).spliterator(), false)
                .map(slideRows::get).filter(java.util.Objects::nonNull).toList());
        lenient().when(slides.saveAll(any())).thenAnswer(call -> {
            List<PresentationSlide> rows = call.getArgument(0);
            for (PresentationSlide row : rows) {
                if (row.getId() == null) row.setId("made-slide-" + ++made);
                slideRows.put(row.getId(), row);
            }
            return rows;
        });
        lenient().when(slides.findAllByPresentationAndStatusNotOrderBySlideOrderAsc(any(), anyString()))
                .thenAnswer(call -> slideRows.values().stream()
                        .filter(row -> row.getPresentation().equals(call.getArgument(0))
                                && !call.getArgument(1).equals(row.getStatus()))
                        .sorted(Comparator.comparing(PresentationSlide::getSlideOrder)).toList());
        lenient().when(questions.findById(anyString()))
                .thenAnswer(call -> Optional.ofNullable(questionRows.get(call.<String>getArgument(0))));
        lenient().when(questions.saveAll(any())).thenAnswer(call -> {
            List<Question> rows = call.getArgument(0);
            for (Question row : rows) {
                if (row.getId() == null) row.setId("made-question-" + ++made);
                questionRows.put(row.getId(), row);
            }
            return rows;
        });
        AddQuestionManager questionMaker = new AddQuestionManager();
        questionMaker.questionRepository = questions;
        questionMaker.optionRepository = options;
        questionMaker.questionEvaluationService = new QuestionEvaluationService();
        ReflectionTestUtils.setField(questionMaker.questionEvaluationService, "objectMapper", new ObjectMapper());
        manager.presentationRepository = presentations;
        manager.presentationSlideRepository = slides;
        manager.questionRepository = questions;
        manager.addQuestionManager = questionMaker;
    }

    public Presentation deck(String id, String instituteId) {
        Presentation deck = Presentation.builder().id(id).title("Title of " + id).instituteId(instituteId)
                .status("PUBLISHED").build();
        decks.put(id, deck);
        return deck;
    }

    /** A stored question whose text, marking data and explanation name it. */
    public Question question(String id) {
        Question question = new Question(id);
        question.setQuestionType("LONG_ANSWER");
        question.setQuestionResponseType("LONG_ANSWER");
        question.setTextData(new AssessmentRichTextData(id + "-text", "HTML", "Text of " + id));
        question.setAutoEvaluationJson("{\"type\":\"LONG_ANSWER\",\"data\":{\"answer\":\"Answer of " + id + "\"}}");
        question.setExplanationTextData(new AssessmentRichTextData(id + "-why", "HTML", "Explanation of " + id));
        questionRows.put(id, question);
        return question;
    }

    public PresentationSlide slide(String id, Presentation deck, String source, String sourceId, int order) {
        PresentationSlide slide = new PresentationSlide();
        slide.setId(id);
        slide.setPresentation(deck);
        slide.setSource(source);
        slide.setSourceId(sourceId);
        slide.setContent("file-of-" + id);
        slide.setTitle("Title of " + id);
        slide.setStatus("PUBLISHED");
        slide.setSlideOrder(order);
        slideRows.put(id, slide);
        return slide;
    }

    public PresentationSlide stored(String slideId) {
        return slideRows.get(slideId);
    }

    public Question storedQuestion(String questionId) {
        return questionRows.get(questionId);
    }

    /** Every stored deck, slide and question, one line each. */
    public List<String> everything() {
        List<String> rows = new java.util.ArrayList<>();
        decks.values().forEach(deck -> rows.add("deck " + deck.getId() + " " + deck.getTitle() + " " + deck.getStatus()));
        slideRows.values().forEach(row -> rows.add("slide " + row.getId() + " of " + row.getPresentation().getId() + " "
                + row.getSource() + " " + row.getSourceId() + " " + row.getContent() + " " + row.getTitle() + " "
                + row.getStatus() + " " + row.getSlideOrder()));
        questionRows.keySet().forEach(id -> rows.add("question " + id));
        return rows;
    }
}
