package vacademy.io.community_service.feature.presentation.manager;


import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.community_service.feature.presentation.dto.question.AddPresentationDto;
import vacademy.io.community_service.feature.presentation.dto.question.EditPresentationDto;
import vacademy.io.community_service.feature.presentation.dto.question.PresentationSlideDto;
import vacademy.io.community_service.feature.presentation.dto.question.QuestionDTO;
import vacademy.io.community_service.feature.presentation.entity.Presentation;
import vacademy.io.community_service.feature.presentation.entity.PresentationSlide;
import vacademy.io.community_service.feature.presentation.entity.question.Question;
import vacademy.io.community_service.feature.presentation.repository.PresentationRepository;
import vacademy.io.community_service.feature.presentation.repository.PresentationSlideRepository;
import vacademy.io.community_service.feature.presentation.repository.QuestionRepository;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Stores and reads decks. A question slide shows the question made from the request, or keeps the one it
 * is stored with; the {@code source_id} of a request names the file of an excalidraw slide.
 */
@Slf4j
@Component
public class PresentationCrudManager {

    @Autowired
    PresentationRepository presentationRepository;

    @Autowired
    PresentationSlideRepository presentationSlideRepository;

    @Autowired
    AddQuestionManager addQuestionManager;

    @Autowired
    QuestionRepository questionRepository;


    public ResponseEntity<AddPresentationDto> addPresentation(AddPresentationDto addPresentationDto, String instituteId) {
        Presentation newPresentation = createPresentation(addPresentationDto, instituteId);

        List<PresentationSlideDto> questionSlides = new ArrayList<>();
        List<PresentationSlideDto> excalidrawSlides = new ArrayList<>();
        sortBySource(addPresentationDto.getAddedSlides(), questionSlides, excalidrawSlides);
        Map<String, PresentationSlide> stored = checkedSlides(newPresentation, questionSlides, excalidrawSlides, List.of());

        List<String> madeQuestionIds = makeQuestions(questionSlides);
        newPresentation = presentationRepository.save(newPresentation);
        saveQuestionSlides(newPresentation, questionSlides, madeQuestionIds, stored);
        saveExcalidrawSlides(newPresentation, excalidrawSlides, stored);

        AddPresentationDto presentationDto = new AddPresentationDto();
        presentationDto.setId(newPresentation.getId());
        presentationDto.setTitle(newPresentation.getTitle());
        presentationDto.setDescription(newPresentation.getDescription());
        presentationDto.setCoverFileId(newPresentation.getCoverFileId());
        presentationDto.setAddedSlides(getPresentationSlides(newPresentation));
        return ResponseEntity.ok(presentationDto);

    }

    private Presentation createPresentation(AddPresentationDto addPresentationDto, String instituteId) {
        return Presentation.builder().title(addPresentationDto.getTitle()).coverFileId(addPresentationDto.getCoverFileId()).description(addPresentationDto.getDescription()).instituteId(instituteId).status("PUBLISHED").build();
    }

    private static void sortBySource(List<PresentationSlideDto> slides, List<PresentationSlideDto> questionSlides, List<PresentationSlideDto> excalidrawSlides) {
        for (PresentationSlideDto presentationSlideDto : slides) {
            if (presentationSlideDto.getSource().equalsIgnoreCase("excalidraw")) {
                excalidrawSlides.add(presentationSlideDto);
            } else if (presentationSlideDto.getSource().equalsIgnoreCase("question")) {
                questionSlides.add(presentationSlideDto);
            }
        }
    }

    /**
     * The stored slides a request names, by id, read with one query. What a save is refused for is found
     * here, before its first write: a slide to save that is unknown or of another deck, a question slide
     * without a question, a slide to delete that is of another deck.
     */
    private Map<String, PresentationSlide> checkedSlides(Presentation presentation, List<PresentationSlideDto> questionSlides, List<PresentationSlideDto> excalidrawSlides, List<PresentationSlideDto> deletedSlides) {
        Set<String> ids = new LinkedHashSet<>();
        for (List<PresentationSlideDto> slides : List.of(questionSlides, excalidrawSlides, deletedSlides)) {
            for (PresentationSlideDto slide : slides) {
                if (slide.getId() != null) ids.add(slide.getId());
            }
        }
        Map<String, PresentationSlide> stored = new HashMap<>();
        if (!ids.isEmpty()) {
            presentationSlideRepository.findAllById(ids).forEach(slide -> stored.put(slide.getId(), slide));
        }
        for (PresentationSlideDto slide : questionSlides) {
            requireOwnSlide(presentation, slide.getId(), stored);
            requireQuestion(slide, stored.get(slide.getId()));
        }
        for (PresentationSlideDto slide : excalidrawSlides) {
            requireOwnSlide(presentation, slide.getId(), stored);
        }
        for (PresentationSlideDto slide : deletedSlides) {
            if (stored.containsKey(slide.getId())) {
                requireOwnSlide(presentation, slide.getId(), stored);
            }
        }
        return stored;
    }

    private List<PresentationSlide> saveQuestionSlides(Presentation presentation, List<PresentationSlideDto> questionSlides, List<String> madeQuestionIds, Map<String, PresentationSlide> stored) {
        noteIgnoredSource(presentation, questionSlides, stored);
        List<PresentationSlide> presentationSlides = new ArrayList<>();
        for (int i = 0; i < questionSlides.size(); i++) {
            PresentationSlide presentationSlide = savedSlide(presentation, questionSlides.get(i), stored);
            if (madeQuestionIds.get(i) != null)
                presentationSlide.setSourceId(madeQuestionIds.get(i));
            presentationSlides.add(presentationSlide);
        }

        return presentationSlideRepository.saveAll(presentationSlides);
    }

    /** The stored slide with the values of the request, or a new one when the request names no id. */
    private PresentationSlide savedSlide(Presentation presentation, PresentationSlideDto presentationSlideDto, Map<String, PresentationSlide> stored) {
        if (presentationSlideDto.getId() != null) {
            return updatePresentationSlide(presentation, presentationSlideDto, stored.get(presentationSlideDto.getId()));
        }
        return createNewPresentationSlide(presentation, presentationSlideDto);
    }

    /**
     * The id of the question made for each slide, null for a slide that brings none. Called before the deck
     * or a slide is changed, so a question that cannot be stored leaves them as they are.
     */
    private List<String> makeQuestions(List<PresentationSlideDto> questionSlides) {
        List<String> madeQuestionIds = new ArrayList<>();
        for (PresentationSlideDto presentationSlideDto : questionSlides) {
            madeQuestionIds.add(makeQuestion(presentationSlideDto));
        }
        return madeQuestionIds;
    }

    /** Stores the question a slide brings and gives its id, or null when it brings none. */
    private String makeQuestion(PresentationSlideDto presentationSlideDto) {
        String madeQuestionId = null;
        if (presentationSlideDto.getAddedQuestion() != null) {
            List<Question> addedQuestions = addQuestionManager.addQuestions(List.of(presentationSlideDto.getAddedQuestion()));
            if (addedQuestions != null && !addedQuestions.isEmpty())
                madeQuestionId = addedQuestions.get(0).getId();
        }
        if (presentationSlideDto.getUpdatedQuestion() != null) {
            List<Question> updatedQuestions = addQuestionManager.saveEditQuestions(List.of(presentationSlideDto.getUpdatedQuestion()));
            if (updatedQuestions != null && !updatedQuestions.isEmpty())
                madeQuestionId = updatedQuestions.get(0).getId();
        }
        return madeQuestionId;
    }

    /** The question of a slide is made from the request, or is the one the stored slide shows. */
    private static void requireQuestion(PresentationSlideDto slide, PresentationSlide stored) {
        String shown = stored != null && isQuestion(stored.getSource()) && StringUtils.hasText(stored.getSourceId())
                ? stored.getSourceId() : null;
        QuestionDTO updated = slide.getUpdatedQuestion();
        if (updated != null && (shown == null || !shown.equals(updated.getId()))) {
            throw new VacademyException("Question not found");
        }
        // AddQuestionManager makes no question from an added one that has an id.
        boolean made = slide.getAddedQuestion() != null && slide.getAddedQuestion().getId() == null;
        if (!made && shown == null) {
            throw new VacademyException("A question slide needs a question");
        }
    }

    private static boolean isQuestion(String source) {
        return "question".equalsIgnoreCase(source);
    }

    /**
     * One line for a request that names another source for a question slide than its stored question. The
     * editor sends the id of the slide's file as both source_id and content; that is not worth a line.
     */
    private static void noteIgnoredSource(Presentation presentation, List<PresentationSlideDto> questionSlides, Map<String, PresentationSlide> storedSlides) {
        for (PresentationSlideDto slide : questionSlides) {
            String named = slide.getSourceId();
            PresentationSlide stored = storedSlides.get(slide.getId());
            if (StringUtils.hasText(named) && !named.equals(slide.getContent())
                    && !(stored != null && named.equals(stored.getSourceId()))) {
                log.warn("PRESENTATION_SLIDE_SOURCE_IGNORED presentation={} slide={}", presentation.getId(),
                        stored == null ? "new" : stored.getId());
                return;
            }
        }
    }

    /** A question slide has no source id until its question is made, and keeps the one it is stored with. */
    private static void setSource(PresentationSlide presentationSlide, PresentationSlideDto presentationSlideDto) {
        if (!isQuestion(presentationSlideDto.getSource())) {
            presentationSlide.setSourceId(presentationSlideDto.getSourceId());
        }
        presentationSlide.setSource(presentationSlideDto.getSource());
    }

    private List<PresentationSlide> saveExcalidrawSlides(Presentation presentation, List<PresentationSlideDto> excalidrawSlides, Map<String, PresentationSlide> stored) {
        List<PresentationSlide> presentationSlides = new ArrayList<>();
        for (PresentationSlideDto presentationSlideDto : excalidrawSlides) {
            presentationSlides.add(savedSlide(presentation, presentationSlideDto, stored));
        }

        return presentationSlideRepository.saveAll(presentationSlides);
    }

    /**
     * A slide id of a request, when there is one, is that of a stored slide of the deck being edited. A
     * slide id from another deck (or institute) is refused instead of being moved into this one.
     */
    private static void requireOwnSlide(Presentation presentation, String slideId, Map<String, PresentationSlide> stored) {
        if (slideId == null) {
            return;
        }
        PresentationSlide slide = stored.get(slideId);
        if (slide == null) {
            throw new VacademyException("Slide not found: " + slideId);
        }
        if (slide.getPresentation() == null || presentation.getId() == null
                || !presentation.getId().equals(slide.getPresentation().getId())) {
            throw new VacademyException("Slide " + slideId + " does not belong to this presentation");
        }
    }

    /** Institute that owns the deck, or null when the deck is unknown. */
    public String getPresentationInstituteId(String presentationId) {
        if (presentationId == null) {
            return null;
        }
        return presentationRepository.findById(presentationId).map(Presentation::getInstituteId).orElse(null);
    }

    private PresentationSlide createNewPresentationSlide(Presentation presentation, PresentationSlideDto presentationSlideDto) {
        PresentationSlide presentationSlide = new PresentationSlide();
        presentationSlide.setPresentation(presentation);
        presentationSlide.setTitle(presentationSlideDto.getTitle());
        setSource(presentationSlide, presentationSlideDto);
        presentationSlide.setInteractionStatus(presentationSlideDto.getInteractionStatus());
        presentationSlide.setDefaultTime(presentationSlideDto.getDefaultTime());
        presentationSlide.setStatus("PUBLISHED");
        presentationSlide.setContent(presentationSlideDto.getContent());
        presentationSlide.setSlideOrder(presentationSlideDto.getSlideOrder());
        return presentationSlide;
    }

    private PresentationSlide updatePresentationSlide(Presentation presentation, PresentationSlideDto presentationSlideDto, PresentationSlide presentationSlide) {
        presentationSlide.setPresentation(presentation);
        presentationSlide.setTitle(presentationSlideDto.getTitle());
        setSource(presentationSlide, presentationSlideDto);
        presentationSlide.setInteractionStatus(presentationSlideDto.getInteractionStatus());
        presentationSlide.setDefaultTime(presentationSlideDto.getDefaultTime());
        presentationSlide.setContent(presentationSlideDto.getContent());
        presentationSlide.setStatus("PUBLISHED");
        presentationSlide.setSlideOrder(presentationSlideDto.getSlideOrder());
        return presentationSlide;
    }


    public ResponseEntity<List<PresentationSlideDto>> editPresentation(EditPresentationDto editPresentationDto) {
        Optional<Presentation> presentation = presentationRepository.findById(editPresentationDto.getId());

        if (presentation.isEmpty())
            throw new VacademyException("Presentation not found");

        List<PresentationSlideDto> questionSlides = new ArrayList<>();
        List<PresentationSlideDto> excalidrawSlides = new ArrayList<>();
        sortBySource(editPresentationDto.getAddedSlides(), questionSlides, excalidrawSlides);
        sortBySource(editPresentationDto.getUpdatedSlides(), questionSlides, excalidrawSlides);
        Map<String, PresentationSlide> stored = checkedSlides(presentation.get(), questionSlides, excalidrawSlides, editPresentationDto.getDeletedSlides());
        List<String> madeQuestionIds = makeQuestions(questionSlides);

        if (editPresentationDto.getTitle() != null) {
            presentation.get().setTitle(editPresentationDto.getTitle());
        }
        if (editPresentationDto.getDescription() != null) {
            presentation.get().setDescription(editPresentationDto.getDescription());
        }
        if (editPresentationDto.getCoverFileId() != null) {
            presentation.get().setCoverFileId(editPresentationDto.getCoverFileId());
        }
        if (editPresentationDto.getStatus() != null) {
            presentation.get().setStatus(editPresentationDto.getStatus());
        }
        presentationRepository.save(presentation.get());

        saveQuestionSlides(presentation.get(), questionSlides, madeQuestionIds, stored);
        saveExcalidrawSlides(presentation.get(), excalidrawSlides, stored);

        List<PresentationSlide> deletedSlides = new ArrayList<>();
        for (PresentationSlideDto presentationSlideDto : editPresentationDto.getDeletedSlides()) {
            PresentationSlide presentationSlide = stored.get(presentationSlideDto.getId());
            if (presentationSlide == null) continue;
            presentationSlide.setStatus("DELETED");
            deletedSlides.add(presentationSlide);
        }

        presentationSlideRepository.saveAll(deletedSlides);

        return ResponseEntity.ok(getPresentationSlides(presentation.get()));

    }

    public ResponseEntity<AddPresentationDto> getPresentation(String presentationId) {
        Optional<Presentation> presentation = presentationRepository.findById(presentationId);
        if (presentation.isEmpty())
            throw new VacademyException("Presentation not found");

        AddPresentationDto presentationDto = new AddPresentationDto();
        presentationDto.setId(presentation.get().getId());
        presentationDto.setTitle(presentation.get().getTitle());
        presentationDto.setDescription(presentation.get().getDescription());
        presentationDto.setCoverFileId(presentation.get().getCoverFileId());
        presentationDto.setAddedSlides(getPresentationSlides(presentation.get()));
        return ResponseEntity.ok(presentationDto);
    }

    List<PresentationSlideDto> getPresentationSlides(Presentation presentation) {
        List<PresentationSlide> presentationSlides = presentationSlideRepository.findAllByPresentationAndStatusNotOrderBySlideOrderAsc(presentation, "DELETED");
        List<PresentationSlideDto> presentationSlideDtos = new ArrayList<>();
        for (PresentationSlide presentationSlide : presentationSlides) {
            PresentationSlideDto presentationSlideDto = new PresentationSlideDto();
            presentationSlideDto.setId(presentationSlide.getId());
            presentationSlideDto.setTitle(presentationSlide.getTitle());
            presentationSlideDto.setSourceId(presentationSlide.getSourceId());
            presentationSlideDto.setSource(presentationSlide.getSource());
            presentationSlideDto.setInteractionStatus(presentationSlide.getInteractionStatus());
            presentationSlideDto.setDefaultTime(presentationSlide.getDefaultTime());
            presentationSlideDto.setContent(presentationSlide.getContent());
            presentationSlideDto.setSlideOrder(presentationSlide.getSlideOrder());
            if (presentationSlideDto.getSource().equalsIgnoreCase("question")) {
                Question question = questionRepository.findById(presentationSlideDto.getSourceId()).get();
                presentationSlideDto.setAddedQuestion(new QuestionDTO(question, true));
            }
            presentationSlideDtos.add(presentationSlideDto);

        }
        return presentationSlideDtos;
    }

    public ResponseEntity<List<AddPresentationDto>> getAllPresentation(String instituteId) {

        if (instituteId == null)
            throw new VacademyException("Institute id not found");
        return ResponseEntity.ok(presentationRepository.findAllByInstituteIdAndStatusIn(instituteId, List.of("PUBLISHED")).stream().map(AddPresentationDto::new).toList());
    }

    // In class PresentationCrudManager

    public ResponseEntity<PresentationSlideDto> addSlideAfterIndex(String presentationId, Integer afterSlideOrder, PresentationSlideDto newSlideDto) {
        // 1. Find the presentation
        Optional<Presentation> presentationOptional = presentationRepository.findById(presentationId);
        if (presentationOptional.isEmpty()) {
            throw new VacademyException("Presentation not found with id: " + presentationId);
        }
        Presentation presentation = presentationOptional.get();

        // 2. Check the slide and store its question before the order of the other slides changes
        List<PresentationSlideDto> questionSlides = new ArrayList<>();
        List<PresentationSlideDto> excalidrawSlides = new ArrayList<>();
        sortBySource(List.of(newSlideDto), questionSlides, excalidrawSlides);
        if (questionSlides.isEmpty() && excalidrawSlides.isEmpty()) {
            throw new VacademyException("Unknown slide source: " + newSlideDto.getSource());
        }
        newSlideDto.setSlideOrder(afterSlideOrder + 1);
        Map<String, PresentationSlide> stored = checkedSlides(presentation, questionSlides, excalidrawSlides, List.of());
        List<String> madeQuestionIds = makeQuestions(questionSlides);

        // 3. Fetch all non-deleted slides, sorted by their current order
        List<PresentationSlide> slides = presentationSlideRepository.findAllByPresentationAndStatusNotOrderBySlideOrderAsc(presentation, "DELETED");

        // 4. Make space for the new slide by incrementing the order of subsequent slides
        List<PresentationSlide> slidesToUpdate = new ArrayList<>();
        for (PresentationSlide slide : slides) {
            if (slide.getSlideOrder() != null && slide.getSlideOrder() > afterSlideOrder) {
                slide.setSlideOrder(slide.getSlideOrder() + 1);
                slidesToUpdate.add(slide);
            }
        }
        presentationSlideRepository.saveAll(slidesToUpdate);

        // 5. Create and save the new slide using existing logic
        List<PresentationSlide> newSlides = questionSlides.isEmpty()
                ? saveExcalidrawSlides(presentation, excalidrawSlides, stored)
                : saveQuestionSlides(presentation, questionSlides, madeQuestionIds, stored);

        if (newSlides == null || newSlides.isEmpty()) {
            throw new VacademyException("Failed to create the new slide.");
        }

        // 6. Create a DTO from the newly saved slide entity and return it
        PresentationSlide newSlideEntity = newSlides.get(0);
        PresentationSlideDto resultDto = new PresentationSlideDto();
        resultDto.setId(newSlideEntity.getId());
        resultDto.setPresentationId(newSlideEntity.getPresentation().getId());
        resultDto.setTitle(newSlideEntity.getTitle());
        resultDto.setSourceId(newSlideEntity.getSourceId());
        resultDto.setSource(newSlideEntity.getSource());
        resultDto.setSlideOrder(newSlideEntity.getSlideOrder());
        resultDto.setContent(newSlideEntity.getContent());
        resultDto.setStatus(newSlideEntity.getStatus());
        resultDto.setDefaultTime(newSlideEntity.getDefaultTime());

        return ResponseEntity.ok(resultDto);
    }
}
