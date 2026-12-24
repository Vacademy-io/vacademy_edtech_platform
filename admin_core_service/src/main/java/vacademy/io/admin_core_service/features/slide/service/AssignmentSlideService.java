package vacademy.io.admin_core_service.features.slide.service;

import vacademy.io.admin_core_service.features.content_scope.service.ContentScopeGuard;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.common.entity.RichTextData;
import vacademy.io.admin_core_service.features.common.service.RichTextDataService;
import vacademy.io.admin_core_service.features.slide.dto.AssignmentSlideDTO;
import vacademy.io.admin_core_service.features.slide.dto.AssignmentSlideQuestionDTO;
import vacademy.io.admin_core_service.features.slide.dto.AssignmentSlideQuestionOptionDTO;
import vacademy.io.admin_core_service.features.slide.dto.SlideDTO;
import vacademy.io.admin_core_service.features.slide.entity.AssignmentSlide;
import vacademy.io.admin_core_service.features.slide.entity.AssignmentSlideQuestion;
import vacademy.io.admin_core_service.features.slide.entity.Slide;
import vacademy.io.admin_core_service.features.slide.enums.SlideTypeEnum;
import vacademy.io.admin_core_service.features.slide.repository.AssignmentSlideRepository;
import vacademy.io.common.ai.dto.RichTextDataDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.VacademyException;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class AssignmentSlideService {

    @Autowired
    private SlideService slideService;

    @Autowired
    private AssignmentSlideRepository assignmentSlideRepository;

    @Autowired
    private RichTextDataService richTextDataService;

    @Autowired
    private ContentScopeGuard contentScopeGuard;

    @Autowired
    private SlidePartIdsGuard slidePartIds;

    public String addOrUpdateAssignmentSlide(SlideDTO slideDTO, String chapterId, String packageSessionId,
            String moduleId, String subjectId, CustomUserDetails userDetails) {
        contentScopeGuard.requireSlideEdit(userDetails, chapterId, slideDTO);
        if (slideDTO.isNewSlide()) {
            return addAssignmentSlide(slideDTO, chapterId, userDetails);
        }
        return updateAssignmentSlide(slideDTO, chapterId, packageSessionId, moduleId, subjectId, userDetails);
    }

    public String addOrUpdateAssignmentSlideRequest(SlideDTO slideDTO, String chapterId,
            CustomUserDetails userDetails) {
        return addAssignmentSlide(slideDTO, chapterId, userDetails);
    }

    public String addAssignmentSlide(SlideDTO slideDTO, String chapterId) {
        return addAssignmentSlide(slideDTO, chapterId, null);
    }

    public String addAssignmentSlide(SlideDTO slideDTO, String chapterId, CustomUserDetails user) {
        AssignmentSlideDTO assignmentSlideDTO = slideDTO.getAssignmentSlide();
        validateWindow(
                assignmentSlideDTO != null ? assignmentSlideDTO.getLiveDate() : null,
                assignmentSlideDTO != null ? assignmentSlideDTO.getEndDate() : null);
        partsNamedAreOfThisSlide(slideDTO, null, user);
        AssignmentSlide assignmentSlide = new AssignmentSlide(assignmentSlideDTO);
        AssignmentSlide savedAssignmentSlide = assignmentSlideRepository.save(assignmentSlide);
        return slideService.saveSlide(
                slideDTO.getId(),
                savedAssignmentSlide.getId(),
                SlideTypeEnum.ASSIGNMENT.name(),
                slideDTO.getStatus(),
                slideDTO.getTitle(),
                slideDTO.getDescription(),
                slideDTO.getImageFileId(),
                slideDTO.getSlideOrder(),
                chapterId);
    }

    public String updateAssignmentSlide(SlideDTO slideDTO, String chapterId, String packageSessionId, String moduleId,
            String subjectId) {
        return updateAssignmentSlide(slideDTO, chapterId, packageSessionId, moduleId, subjectId, null);
    }

    public String updateAssignmentSlide(SlideDTO slideDTO, String chapterId, String packageSessionId, String moduleId,
            String subjectId, CustomUserDetails user) {
        AssignmentSlideDTO assignmentSlideDTO = slideDTO.getAssignmentSlide();
        AssignmentSlide assignmentSlide = assignmentSlideRepository.findById(assignmentSlideDTO.getId())
                .orElseThrow(() -> new VacademyException("Assignment slide not found"));

        partsNamedAreOfThisSlide(slideDTO, assignmentSlide, user);

        updateData(assignmentSlideDTO, assignmentSlide);

        assignmentSlideRepository.save(assignmentSlide);
        slideService.updateSlide(
                slideDTO.getId(),
                slideDTO.getStatus(),
                slideDTO.getTitle(),
                slideDTO.getDescription(),
                slideDTO.getImageFileId(),
                slideDTO.getSlideOrder(),
                chapterId,
                packageSessionId,
                moduleId,
                subjectId);

        return "success";
    }

    /**
     * The rule of {@link SlidePartIdsGuard} for an assignment slide, before anything of the save is
     * stored. {@link #updateData} addresses the slide's two texts by the ids sent, changes a question
     * that is among the slide's own in place (its options are left as they are) and builds every
     * other question, with its options, from the ids as they were sent; a new slide is built that way
     * throughout, with new texts. The ids that are not the slide's own are asked about: one statement
     * for the texts, one for the questions and one for the options.
     *
     * @param stored the assignment slide as it was read, or null when the save creates it
     */
    private void partsNamedAreOfThisSlide(SlideDTO slideDTO, AssignmentSlide stored, CustomUserDetails user) {
        if (slidePartIds.isOff()) {
            return;
        }
        slidePartIds.beforeStoring(slideDTO.getId(), user, named -> {
            AssignmentSlideDTO dto = slideDTO.getAssignmentSlide();
            if (dto == null || dto.getId() == null) {
                return;
            }
            Set<String> textIds = new LinkedHashSet<>();
            if (stored != null) {
                addIdSent(textIds, dto.getParentRichText());
                addIdSent(textIds, dto.getTextData());
                removeIdOf(textIds, stored.getParentRichText());
                removeIdOf(textIds, stored.getTextData());
            }
            Set<String> questionIds = new LinkedHashSet<>();
            Set<String> optionIds = new LinkedHashSet<>();
            if (dto.getQuestions() != null && !dto.getQuestions().isEmpty()) {
                Set<String> ownQuestionIds = new HashSet<>();
                if (stored != null && stored.getAssignmentSlideQuestions() != null) {
                    stored.getAssignmentSlideQuestions().forEach(question -> ownQuestionIds.add(question.getId()));
                }
                for (AssignmentSlideQuestionDTO question : dto.getQuestions()) {
                    if (question == null || (question.getId() != null && ownQuestionIds.contains(question.getId()))) {
                        continue;
                    }
                    if (question.getId() != null) {
                        questionIds.add(question.getId());
                    }
                    if (question.getOptions() == null) {
                        continue;
                    }
                    for (AssignmentSlideQuestionOptionDTO option : question.getOptions()) {
                        if (option != null && option.getId() != null) {
                            optionIds.add(option.getId());
                        }
                    }
                }
            }
            named.ids(SlidePartIdsGuard.Kind.TEXT, textIds,
                    ids -> assignmentSlideRepository.findTextIdsNotOfSlide(ids, dto.getId()));
            named.ids(SlidePartIdsGuard.Kind.ASSIGNMENT_QUESTION, questionIds,
                    ids -> assignmentSlideRepository.findQuestionIdsNotOfSlide(ids, dto.getId()));
            named.ids(SlidePartIdsGuard.Kind.ASSIGNMENT_OPTION, optionIds,
                    ids -> assignmentSlideRepository.findOptionIdsNotOfSlide(ids, dto.getId()));
        });
    }

    private static void addIdSent(Set<String> ids, RichTextDataDTO sent) {
        if (sent != null && StringUtils.hasText(sent.getId())) {
            ids.add(sent.getId());
        }
    }

    private static void removeIdOf(Set<String> ids, RichTextData own) {
        if (own != null) {
            ids.remove(own.getId());
        }
    }

    public void updateData(AssignmentSlideDTO dto, AssignmentSlide assignmentSlide) {
        // Validate the FINAL window state, not the DTO alone — admin could be
        // updating only one bound, in which case we need to check it against
        // the existing entity value.
        Instant finalLive = dto.getLiveDate() != null ? dto.getLiveDate() : assignmentSlide.getLiveDate();
        Instant finalEnd = dto.getEndDate() != null ? dto.getEndDate() : assignmentSlide.getEndDate();
        validateWindow(finalLive, finalEnd);

        if (dto.getId() != null) {
            assignmentSlide.setId(dto.getId());
        }

        List<RichTextDataDTO> richTextDTOs = new ArrayList<>();
        if (dto.getParentRichText() != null)
            richTextDTOs.add(dto.getParentRichText());
        if (dto.getTextData() != null)
            richTextDTOs.add(dto.getTextData());

        if (!richTextDTOs.isEmpty()) {
            richTextDataService.updateRichTextDataInBulk(richTextDTOs);
        }

        if (dto.getLiveDate() != null) {
            assignmentSlide.setLiveDate(dto.getLiveDate());
        }
        if (dto.getEndDate() != null) {
            assignmentSlide.setEndDate(dto.getEndDate());
        }
        if (dto.getReAttemptCount() != null) {
            assignmentSlide.setReAttemptCount(dto.getReAttemptCount());
        }
        if (StringUtils.hasText(dto.getCommaSeparatedMediaIds())) {
            assignmentSlide.setCommaSeparatedMediaIds(dto.getCommaSeparatedMediaIds());
        }
        if (dto.getTotalMarks() != null) {
            assignmentSlide.setTotalMarks(dto.getTotalMarks());
        }
        if (dto.getPassingMarks() != null) {
            assignmentSlide.setPassingMarks(dto.getPassingMarks());
        }

        updateQuestionsInPlace(assignmentSlide, dto.getQuestions());
    }

    private void validateWindow(Instant liveDate, Instant endDate) {
        if (liveDate != null && endDate != null && !liveDate.isBefore(endDate)) {
            throw new VacademyException(HttpStatus.BAD_REQUEST,
                    "Assignment start time must be before end time");
        }
    }

    private void updateQuestionsInPlace(AssignmentSlide assignmentSlide, List<AssignmentSlideQuestionDTO> questionDTOs) {
        List<AssignmentSlideQuestion> existingQuestions = assignmentSlide.getAssignmentSlideQuestions();

        if (questionDTOs == null || questionDTOs.isEmpty()) {
            existingQuestions.clear();
            return;
        }

        Map<String, AssignmentSlideQuestion> existingById = existingQuestions.stream()
                .filter(q -> q.getId() != null)
                .collect(Collectors.toMap(AssignmentSlideQuestion::getId, q -> q));

        Set<String> incomingIds = questionDTOs.stream()
                .map(AssignmentSlideQuestionDTO::getId)
                .filter(id -> id != null && !id.isEmpty())
                .collect(Collectors.toSet());

        existingQuestions.removeIf(q -> q.getId() == null || !incomingIds.contains(q.getId()));

        for (AssignmentSlideQuestionDTO questionDTO : questionDTOs) {
            String dtoId = questionDTO.getId();
            if (dtoId != null && existingById.containsKey(dtoId)) {
                AssignmentSlideQuestion existing = existingById.get(dtoId);
                existing.setQuestionOrder(questionDTO.getQuestionOrder());
                existing.setStatus(questionDTO.getStatus());
                // An editor that loaded the slide without the type sends it blank; keep the stored
                // one rather than turning a long-answer or MCQ question into plain text.
                if (StringUtils.hasText(questionDTO.getQuestionType())) {
                    existing.setQuestionType(questionDTO.getQuestionType());
                }
                if (questionDTO.getTextData() != null) {
                    if (existing.getTextData() != null) {
                        existing.getTextData().setContent(questionDTO.getTextData().getContent());
                        existing.getTextData().setType(questionDTO.getTextData().getType());
                    } else {
                        existing.setTextData(new RichTextData(questionDTO.getTextData()));
                    }
                }
            } else {
                existingQuestions.add(new AssignmentSlideQuestion(questionDTO, assignmentSlide));
            }
        }
    }

    /**
     * Copy assignment slide and return new assignment slide ID
     */
//    public String copyAssignmentSlide(String sourceAssignmentSlideId) {
//        AssignmentSlide originalAssignmentSlide = assignmentSlideRepository.findById(sourceAssignmentSlideId)
//                .orElseThrow(() -> new VacademyException("Assignment slide not found"));
//
//        AssignmentSlide newAssignmentSlide = new AssignmentSlide();
//        newAssignmentSlide.setId(UUID.randomUUID().toString());
//        newAssignmentSlide.setLiveDate(originalAssignmentSlide.getLiveDate());
//        newAssignmentSlide.setEndDate(originalAssignmentSlide.getEndDate());
//        newAssignmentSlide.setReAttemptCount(originalAssignmentSlide.getReAttemptCount());
//        newAssignmentSlide.setCommaSeparatedMediaIds(originalAssignmentSlide.getCommaSeparatedMediaIds());
//
//        // Copy RichTextData if they exist
//        if (originalAssignmentSlide.getParentRichText() != null) {
//            RichTextData newParentRichText = new RichTextData();
//            newParentRichText.setId(UUID.randomUUID().toString());
//            newParentRichText.setType(originalAssignmentSlide.getParentRichText().getType());
//            newParentRichText.setContent(originalAssignmentSlide.getParentRichText().getContent());
//            newAssignmentSlide.setParentRichText(newParentRichText);
//        }
//
//        if (originalAssignmentSlide.getTextData() != null) {
//            RichTextData newTextData = new RichTextData();
//            newTextData.setId(UUID.randomUUID().toString());
//            newTextData.setType(originalAssignmentSlide.getTextData().getType());
//            newTextData.setContent(originalAssignmentSlide.getTextData().getContent());
//            newAssignmentSlide.setTextData(newTextData);
//        }
//
//        // Copy questions if they exist
//        if (originalAssignmentSlide.getAssignmentSlideQuestions() != null
//                && !originalAssignmentSlide.getAssignmentSlideQuestions().isEmpty()) {
//            List<AssignmentSlideQuestion> newQuestions = originalAssignmentSlide.getAssignmentSlideQuestions().stream()
//                    .map(this::copyAssignmentSlideQuestion)
//                    .toList();
//            newAssignmentSlide.setAssignmentSlideQuestions(newQuestions);
//        }
//
//        AssignmentSlide savedAssignmentSlide = assignmentSlideRepository.save(newAssignmentSlide);
//        return savedAssignmentSlide.getId();
//    }
//
//    /**
//     * Copy individual assignment slide question
//     */
//    private AssignmentSlideQuestion copyAssignmentSlideQuestion(AssignmentSlideQuestion originalQuestion) {
//        AssignmentSlideQuestion newQuestion = new AssignmentSlideQuestion();
//        newQuestion.setId(UUID.randomUUID().toString());
//        newQuestion.setQuestionOrder(originalQuestion.getQuestionOrder());
//        newQuestion.setStatus(originalQuestion.getStatus());
//
//        // Copy RichTextData if it exists
//        if (originalQuestion.getTextData() != null) {
//            RichTextData newTextData = new RichTextData();
//            newTextData.setId(UUID.randomUUID().toString());
//            newTextData.setType(originalQuestion.getTextData().getType());
//            newTextData.setContent(originalQuestion.getTextData().getContent());
//            newQuestion.setTextData(newTextData);
//        }
//
//        return newQuestion;
//    }
}
