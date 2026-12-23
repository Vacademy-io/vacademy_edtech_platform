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
import java.util.List;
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
        newPresentation = presentationRepository.save(newPresentation);

        List<PresentationSlideDto> questionSlides = new ArrayList<>();
        List<PresentationSlideDto> excalidrawSlides = new ArrayList<>();
        for (PresentationSlideDto presentationSlideDto : addPresentationDto.getAddedSlides()) {
            if (presentationSlideDto.getSource().equalsIgnoreCase("excalidraw")) {
                excalidrawSlides.add(presentationSlideDto);
            } else if (presentationSlideDto.getSource().equalsIgnoreCase("question")) {
                questionSlides.add(presentationSlideDto);
            }
        }

        addEditQuestionSlides(newPresentation, questionSlides);
        addEditExcalidrawSlides(newPresentation, excalidrawSlides);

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

    private List<PresentationSlide> addEditQuestionSlides(Presentation presentation, List<PresentationSlideDto> questionSlides) {
        List<PresentationSlide> storedSlides = new ArrayList<>();
        for (PresentationSlideDto presentationSlideDto : questionSlides) {
            PresentationSlide stored = presentationSlideDto.getId() == null ? null : ownSlide(presentation, presentationSlideDto.getId());
            requireQuestion(presentationSlideDto, stored);
            storedSlides.add(stored);
        }
        noteIgnoredSource(presentation, questionSlides, storedSlides);

        // The questions first: a stored slide is changed only once every question is stored.
        List<String> madeQuestionIds = new ArrayList<>();
        for (PresentationSlideDto presentationSlideDto : questionSlides) {
            madeQuestionIds.add(makeQuestion(presentationSlideDto));
        }

        List<PresentationSlide> presentationSlides = new ArrayList<>();
        for (int i = 0; i < questionSlides.size(); i++) {
            PresentationSlide presentationSlide = storedSlides.get(i);
            if (presentationSlide != null) {
                updatePresentationSlide(presentation, questionSlides.get(i), presentationSlide);
            } else presentationSlide = createNewPresentationSlide(presentation, questionSlides.get(i));
            if (madeQuestionIds.get(i) != null)
                presentationSlide.setSourceId(madeQuestionIds.get(i));
            presentationSlides.add(presentationSlide);
        }

        return presentationSlideRepository.saveAll(presentationSlides);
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
    private static void noteIgnoredSource(Presentation presentation, List<PresentationSlideDto> questionSlides, List<PresentationSlide> storedSlides) {
        for (int i = 0; i < questionSlides.size(); i++) {
            String named = questionSlides.get(i).getSourceId();
            PresentationSlide stored = storedSlides.get(i);
            if (StringUtils.hasText(named) && !named.equals(questionSlides.get(i).getContent())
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

    private List<PresentationSlide> addEditExcalidrawSlides(Presentation presentation, List<PresentationSlideDto> excalidrawSlides) {
        List<PresentationSlide> presentationSlides = new ArrayList<>();
        for (PresentationSlideDto presentationSlideDto : excalidrawSlides) {
            PresentationSlide presentationSlide = null;
            if (presentationSlideDto.getId() != null) {
                presentationSlide = ownSlide(presentation, presentationSlideDto.getId());
                presentationSlide = updatePresentationSlide(presentation, presentationSlideDto, presentationSlide);
            } else presentationSlide = createNewPresentationSlide(presentation, presentationSlideDto);
            presentationSlides.add(presentationSlide);
        }

        return presentationSlideRepository.saveAll(presentationSlides);
    }

    /**
     * The slide with this id, only if it belongs to the deck being edited. A slide id from
     * another deck (or institute) is refused instead of being moved into this one.
     */
    private PresentationSlide ownSlide(Presentation presentation, String slideId) {
        PresentationSlide slide = presentationSlideRepository.findById(slideId)
                .orElseThrow(() -> new VacademyException("Slide not found: " + slideId));
        if (slide.getPresentation() == null || presentation.getId() == null
                || !presentation.getId().equals(slide.getPresentation().getId())) {
            throw new VacademyException("Slide " + slideId + " does not belong to this presentation");
        }
        return slide;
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

        List<PresentationSlideDto> questionSlides = new ArrayList<>();
        List<PresentationSlideDto> excalidrawSlides = new ArrayList<>();
        for (PresentationSlideDto presentationSlideDto : editPresentationDto.getAddedSlides()) {
            if (presentationSlideDto.getSource().equalsIgnoreCase("excalidraw")) {
                excalidrawSlides.add(presentationSlideDto);
            } else if (presentationSlideDto.getSource().equalsIgnoreCase("question")) {
                questionSlides.add(presentationSlideDto);
            }
        }


        for (PresentationSlideDto presentationSlideDto : editPresentationDto.getUpdatedSlides()) {
            if (presentationSlideDto.getSource().equalsIgnoreCase("excalidraw")) {
                excalidrawSlides.add(presentationSlideDto);
            } else if (presentationSlideDto.getSource().equalsIgnoreCase("question")) {
                questionSlides.add(presentationSlideDto);
            }
        }


        addEditQuestionSlides(presentation.get(), questionSlides);
        addEditExcalidrawSlides(presentation.get(), excalidrawSlides);

        List<PresentationSlide> deletedSlides = new ArrayList<>();
        for (PresentationSlideDto presentationSlideDto : editPresentationDto.getDeletedSlides()) {
            if (presentationSlideDto.getId() == null) continue;
            Optional<PresentationSlide> presentationSlide = presentationSlideRepository.findById(presentationSlideDto.getId());
            if(presentationSlide.isEmpty()) continue;
            if (presentationSlide.get().getPresentation() == null
                    || !presentation.get().getId().equals(presentationSlide.get().getPresentation().getId())) {
                throw new VacademyException("Slide " + presentationSlideDto.getId() + " does not belong to this presentation");
            }
            presentationSlide.get().setStatus("DELETED");
            deletedSlides.add(presentationSlide.get());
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

        // 2. Fetch all non-deleted slides, sorted by their current order
        List<PresentationSlide> slides = presentationSlideRepository.findAllByPresentationAndStatusNotOrderBySlideOrderAsc(presentation, "DELETED");

        // 3. Make space for the new slide by incrementing the order of subsequent slides
        List<PresentationSlide> slidesToUpdate = new ArrayList<>();
        for (PresentationSlide slide : slides) {
            if (slide.getSlideOrder() != null && slide.getSlideOrder() > afterSlideOrder) {
                slide.setSlideOrder(slide.getSlideOrder() + 1);
                slidesToUpdate.add(slide);
            }
        }
        presentationSlideRepository.saveAll(slidesToUpdate);

        // 4. Set the order for the new slide
        newSlideDto.setSlideOrder(afterSlideOrder + 1);

        // 5. Create and save the new slide using existing logic
        List<PresentationSlide> newSlides;
        if (newSlideDto.getSource().equalsIgnoreCase("excalidraw")) {
            newSlides = addEditExcalidrawSlides(presentation, List.of(newSlideDto));
        } else if (newSlideDto.getSource().equalsIgnoreCase("question")) {
            newSlides = addEditQuestionSlides(presentation, List.of(newSlideDto));
        } else {
            throw new VacademyException("Unknown slide source: " + newSlideDto.getSource());
        }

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
