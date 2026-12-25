package vacademy.io.admin_core_service.features.slide.service;

import vacademy.io.admin_core_service.features.content_scope.service.ContentScopeGuard;
import jakarta.transaction.Transactional;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.common.entity.RichTextData;
import vacademy.io.admin_core_service.features.common.service.RichTextDataService;
import vacademy.io.admin_core_service.features.learner_quiz.answerkey.AnswerKeyAccess;
import vacademy.io.admin_core_service.features.learner_quiz.answerkey.AnswerKeySurface;
import vacademy.io.admin_core_service.features.slide.cbe.CbeConfigSecrets;
import vacademy.io.admin_core_service.features.slide.dto.QuizSlideDTO;
import vacademy.io.admin_core_service.features.slide.dto.QuizSlideQuestionDTO;
import vacademy.io.admin_core_service.features.slide.dto.QuizSlideQuestionOptionDTO;
import vacademy.io.admin_core_service.features.slide.dto.SlideDTO;
import vacademy.io.admin_core_service.features.slide.entity.QuizSlide;
import vacademy.io.admin_core_service.features.slide.entity.QuizSlideQuestion;
import vacademy.io.admin_core_service.features.slide.entity.QuizSlideQuestionOption;
import vacademy.io.admin_core_service.features.slide.enums.SlideTypeEnum;
import vacademy.io.admin_core_service.features.slide.repository.QuizSlideRepository;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.VacademyException;

import java.time.LocalDateTime;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class QuizSlideService {

    @Autowired
    private AnswerKeyAccess answerKeyAccess;

    @Autowired
    private SlideService slideService;

    @Autowired
    private QuizSlideRepository quizSlideRepository;

    @Autowired
    private RichTextDataService richTextDataService;

    @Autowired
    private ContentScopeGuard contentScopeGuard;

    @Autowired
    private SlidePartIdsGuard slidePartIds;

    @Transactional
    public String addOrUpdateQuizSlide(SlideDTO slideDTO, String chapterId, String packageSessionId, String moduleId,
            String subjectId, CustomUserDetails userDetails) {
        contentScopeGuard.requireSlideEdit(userDetails, chapterId, slideDTO);
        if (slideDTO.isNewSlide()) {
            return addQuizSlide(slideDTO, chapterId, userDetails);
        }
        return updateQuizSlide(slideDTO, chapterId, packageSessionId, moduleId, subjectId, userDetails);
    }

    public String addOrUpdateQuizSlideRequest(SlideDTO slideDTO, String chapterId, CustomUserDetails userDetails) {
        return addQuizSlide(slideDTO, chapterId, userDetails);
    }

    public String addQuizSlide(SlideDTO slideDTO, String chapterId, CustomUserDetails user) {
        partsNamedAreOfThisSlide(slideDTO, null, user);

        QuizSlide quizSlide = new QuizSlide(slideDTO.getQuizSlide());

        QuizSlide savedQuizSlide = quizSlideRepository.save(quizSlide);

        String slideId = slideService.saveSlide(
                slideDTO.getId(),
                savedQuizSlide.getId(),
                SlideTypeEnum.QUIZ.name(),
                slideDTO.getStatus(),
                slideDTO.getTitle(),
                slideDTO.getDescription(),
                slideDTO.getImageFileId(),
                slideDTO.getSlideOrder(),
                chapterId
                /* , user */ // TODO: restore once SlideService audit refactor is pushed
        );

        return slideId;
    }

    public String updateQuizSlide(SlideDTO slideDTO, String chapterId, String packageSessionId, String moduleId,
            String subjectId, CustomUserDetails user) {
        QuizSlideDTO quizSlideDTO = slideDTO.getQuizSlide();

        QuizSlide quizSlide = quizSlideRepository.findById(quizSlideDTO.getId())
                .orElseThrow(() -> new VacademyException("Quiz slide not found"));

        partsNamedAreOfThisSlide(slideDTO, quizSlide, user);

        updateData(quizSlideDTO, quizSlide);

        quizSlideRepository.save(quizSlide);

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
                subjectId
                /* , user */ // TODO: restore once SlideService audit refactor is pushed
        );

        return "success";
    }

    /**
     * The rule of {@link SlidePartIdsGuard} for a quiz slide, before anything of the save is stored.
     * A question is the slide's own when it is among {@code stored}'s questions, an option when it is
     * among the options of the stored question it is sent under: {@link #updateData} changes exactly
     * those in place and builds every other one with the id as it was sent. The ids of those others
     * are asked about, one statement for the questions and one for the options.
     *
     * @param stored the quiz slide as it was read, or null when the save creates it
     */
    private void partsNamedAreOfThisSlide(SlideDTO slideDTO, QuizSlide stored, CustomUserDetails user) {
        if (slidePartIds.isOff()) {
            return;
        }
        slidePartIds.beforeStoring(slideDTO.getId(), user, named -> {
            QuizSlideDTO dto = slideDTO.getQuizSlide();
            if (dto == null || dto.getId() == null || dto.getQuestions() == null) {
                return;
            }
            Map<String, QuizSlideQuestion> ownQuestions = new HashMap<>();
            if (stored != null && stored.getQuestions() != null) {
                stored.getQuestions().forEach(question -> ownQuestions.put(question.getId(), question));
            }
            Set<String> questionIds = new LinkedHashSet<>();
            Set<String> optionIds = new LinkedHashSet<>();
            for (QuizSlideQuestionDTO question : dto.getQuestions()) {
                if (question == null) {
                    continue;
                }
                QuizSlideQuestion ownQuestion = question.getId() == null ? null : ownQuestions.get(question.getId());
                if (ownQuestion == null && question.getId() != null) {
                    questionIds.add(question.getId());
                }
                if (question.getOptions() == null) {
                    continue;
                }
                Set<String> ownOptions = new HashSet<>();
                if (ownQuestion != null && ownQuestion.getQuizSlideQuestionOptions() != null) {
                    ownQuestion.getQuizSlideQuestionOptions().forEach(option -> ownOptions.add(option.getId()));
                }
                for (QuizSlideQuestionOptionDTO option : question.getOptions()) {
                    if (option != null && option.getId() != null && !ownOptions.contains(option.getId())) {
                        optionIds.add(option.getId());
                    }
                }
            }
            named.ids(SlidePartIdsGuard.Kind.QUIZ_QUESTION, questionIds,
                    ids -> quizSlideRepository.findQuestionIdsNotOfSlide(ids, dto.getId()));
            named.ids(SlidePartIdsGuard.Kind.QUIZ_OPTION, optionIds,
                    ids -> quizSlideRepository.findOptionIdsNotOfSlide(ids, dto.getId()));
        });
    }

    public void updateData(QuizSlideDTO dto, QuizSlide quizSlide) {
        quizSlide.setDescriptionRichText(new RichTextData(dto.getDescription()));
        quizSlide.setTimeLimitInMinutes(dto.getTimeLimitInMinutes());
        quizSlide.setMarksPerQuestion(dto.getMarksPerQuestion() != null ? dto.getMarksPerQuestion() : 1.0);
        quizSlide.setNegativeMarking(dto.getNegativeMarking() != null ? dto.getNegativeMarking() : 0.0);
        quizSlide.setPassPercentage(dto.getPassPercentage());
        // Null = the caller does not know about this setting (older payload builders):
        // keep what is stored rather than silently switching partial marking off.
        if (dto.getPartialMarking() != null) {
            quizSlide.setPartialMarking(dto.getPartialMarking());
        }
        quizSlide.setReAttemptCount(dto.getReAttemptCount());
        // Null = an older payload builder that does not know this setting: keep what is stored.
        if (dto.getShowAnswerAfterEachQuestion() != null) {
            quizSlide.setShowAnswerAfterEachQuestion(dto.getShowAnswerAfterEachQuestion());
        }
        // Same rule: null keeps the stored side-by-side translation switch.
        if (dto.getShowTranslation() != null) {
            quizSlide.setShowTranslation(dto.getShowTranslation());
        }
        // The title column is otherwise write-once. A "Document + Quiz" slide keeps its
        // document reference there, so accept a new marker (the admin replaced the
        // document). Plain titles are still ignored, exactly as before.
        if (DocumentQuizMarker.isMarker(dto.getTitle())) {
            quizSlide.setTitle(dto.getTitle());
        }
        addOrUpdateQuestionsInBulk(quizSlide, dto.getQuestions());
    }

    private void addOrUpdateQuestionsInBulk(QuizSlide quizSlide, List<QuizSlideQuestionDTO> quizSlideQuestionDTOs) {
        if (quizSlide.getQuestions() == null) {
            quizSlide.setQuestions(new ArrayList<>());
        }

        if (quizSlideQuestionDTOs == null || quizSlideQuestionDTOs.isEmpty()) {
            quizSlide.getQuestions().clear();
            return;
        }

        Map<String, QuizSlideQuestion> existingQuestionsMap = quizSlide.getQuestions().stream()
                .collect(Collectors.toMap(QuizSlideQuestion::getId, Function.identity()));

        List<QuizSlideQuestion> updatedQuestions = new ArrayList<>();

        for (QuizSlideQuestionDTO dto : quizSlideQuestionDTOs) {
            if (dto.getId() != null && existingQuestionsMap.containsKey(dto.getId())) {
                QuizSlideQuestion existingQuestion = existingQuestionsMap.get(dto.getId());
                updateExistingQuestion(existingQuestion, dto);
                updatedQuestions.add(existingQuestion);
            } else {
                QuizSlideQuestion newQuestion = new QuizSlideQuestion(dto, quizSlide);
                if (newQuestion.getId() == null) {
                    newQuestion.setId(UUID.randomUUID().toString());
                }
                updatedQuestions.add(newQuestion);
            }
        }

        quizSlide.getQuestions().clear();
        quizSlide.getQuestions().addAll(updatedQuestions);
    }

    private void updateExistingQuestion(QuizSlideQuestion existingQuestion, QuizSlideQuestionDTO dto) {
        // Update basic properties
        if (dto.getParentRichText() != null) {
            if (existingQuestion.getParentRichText() != null) {
                existingQuestion.getParentRichText().setContent(dto.getParentRichText().getContent());
                existingQuestion.getParentRichText().setType(dto.getParentRichText().getType());
            } else {
                existingQuestion.setParentRichText(new RichTextData(dto.getParentRichText()));
            }
        } else {
            existingQuestion.setParentRichText(null);
        }

        if (dto.getText() != null) {
            String incomingTextContent = dto.getText().getContent();
            if (existingQuestion.getText() != null) {
                // Only overwrite if the incoming content is non-empty, to avoid wiping
                // existing titles when the frontend sends an empty string on passthrough.
                if (incomingTextContent != null && !incomingTextContent.isEmpty()) {
                    existingQuestion.getText().setContent(incomingTextContent);
                    existingQuestion.getText().setType(dto.getText().getType());
                }
            } else if (incomingTextContent != null && !incomingTextContent.isEmpty()) {
                existingQuestion.setText(new RichTextData(dto.getText()));
            }
        } else {
            existingQuestion.setText(null);
        }

        if (dto.getExplanationText() != null) {
            if (existingQuestion.getExplanationText() != null) {
                existingQuestion.getExplanationText().setContent(dto.getExplanationText().getContent());
                existingQuestion.getExplanationText().setType(dto.getExplanationText().getType());
            } else {
                existingQuestion.setExplanationText(new RichTextData(dto.getExplanationText()));
            }
        } else if (!answerKeyAccess.isOn(AnswerKeySurface.AUTHORING)) {
            existingQuestion.setExplanationText(null);
        }

        existingQuestion.setMediaId(dto.getMediaId());
        existingQuestion.setStatus(dto.getStatus());

        if (dto.getQuestionResponseType() != null) {
            existingQuestion.setQuestionResponseType(dto.getQuestionResponseType());
        }

        if (dto.getQuestionType() != null) {
            existingQuestion.setQuestionType(dto.getQuestionType());
        }

        if (dto.getAccessLevel() != null) {
            existingQuestion.setAccessLevel(dto.getAccessLevel());
        }

        applyCbeSecretOnUpdate(dto, existingQuestion);

        // Once authoring reads can come back without answers, a save built from one must not
        // erase what is stored. Until then a save does what it always has.
        if (!answerKeyAccess.isOn(AnswerKeySurface.AUTHORING) || StringUtils.hasText(dto.getAutoEvaluationJson())) {
            existingQuestion.setAutoEvaluationJson(dto.getAutoEvaluationJson());
        }
        existingQuestion.setEvaluationType(dto.getEvaluationType());
        existingQuestion.setQuestionOrder(dto.getQuestionOrder());
        existingQuestion.setCanSkip(dto.getCanSkip());
        existingQuestion.setMarks(dto.getMarks());
        existingQuestion.setNegativeMarking(dto.getNegativeMarking());
        existingQuestion.setUpdatedAt(LocalDateTime.now());

        // Update options
        updateQuestionOptions(existingQuestion, dto.getOptions());
    }

    /**
     * CBE_RESPONSE: the solution, marking scheme and grading notes never stay in
     * auto_evaluation_json, which learners receive with the quiz; they move into
     * evaluation_secret_json. A save that carries no secret (neither secret keys in the config
     * nor a non-blank evaluation_secret_json, as when the editor could not load it) keeps the
     * stored one. A question that stops being CBE drops its secret.
     */
    void applyCbeSecretOnUpdate(QuizSlideQuestionDTO dto, QuizSlideQuestion question) {
        String type = dto.getQuestionType() != null ? dto.getQuestionType() : question.getQuestionType();
        if (!CbeConfigSecrets.isCbe(type, dto.getAutoEvaluationJson())) {
            question.setEvaluationSecretJson(null);
            return;
        }
        CbeConfigSecrets.Split split = CbeConfigSecrets.split(dto.getAutoEvaluationJson(),
                dto.getEvaluationSecretJson());
        dto.setAutoEvaluationJson(split.redactedConfig());
        String secret = split.resolve(question.getEvaluationSecretJson());
        if (secret != null) {
            question.setEvaluationSecretJson(secret);
        }
    }

    private void updateQuestionOptions(QuizSlideQuestion question, List<QuizSlideQuestionOptionDTO> optionDTOs) {
        if (question.getQuizSlideQuestionOptions() == null) {
            question.setQuizSlideQuestionOptions(new ArrayList<>());
        }

        if (optionDTOs == null || optionDTOs.isEmpty()) {
            question.getQuizSlideQuestionOptions().clear();
            return;
        }

        Map<String, QuizSlideQuestionOption> existingOptionsMap = question.getQuizSlideQuestionOptions().stream()
                .collect(Collectors.toMap(QuizSlideQuestionOption::getId, Function.identity()));

        List<QuizSlideQuestionOption> updatedOptions = new ArrayList<>();

        for (QuizSlideQuestionOptionDTO dto : optionDTOs) {
            if (dto.getId() != null && existingOptionsMap.containsKey(dto.getId())) {
                QuizSlideQuestionOption existingOption = existingOptionsMap.get(dto.getId());
                updateExistingOption(existingOption, dto);
                updatedOptions.add(existingOption);
            } else {
                QuizSlideQuestionOption newOption = new QuizSlideQuestionOption(dto, question);
                if (newOption.getId() == null) {
                    newOption.setId(UUID.randomUUID().toString());
                }
                updatedOptions.add(newOption);
            }
        }

        QuizSlideQuestionOption.numberInListOrder(updatedOptions);
        question.getQuizSlideQuestionOptions().clear();
        question.getQuizSlideQuestionOptions().addAll(updatedOptions);
    }

    private void updateExistingOption(QuizSlideQuestionOption existingOption, QuizSlideQuestionOptionDTO dto) {
        if (dto.getText() != null) {
            String incomingOptionContent = dto.getText().getContent();
            if (existingOption.getText() != null) {
                // Only overwrite if the incoming content is non-empty
                if (incomingOptionContent != null && !incomingOptionContent.isEmpty()) {
                    existingOption.getText().setContent(incomingOptionContent);
                    existingOption.getText().setType(dto.getText().getType());
                }
            } else if (incomingOptionContent != null && !incomingOptionContent.isEmpty()) {
                existingOption.setText(new RichTextData(dto.getText()));
            }
        } else {
            existingOption.setText(null);
        }

        if (dto.getExplanationText() != null) {
            if (existingOption.getExplanationText() != null) {
                existingOption.getExplanationText().setContent(dto.getExplanationText().getContent());
                existingOption.getExplanationText().setType(dto.getExplanationText().getType());
            } else {
                existingOption.setExplanationText(new RichTextData(dto.getExplanationText()));
            }
        } else if (!answerKeyAccess.isOn(AnswerKeySurface.AUTHORING)) {
            existingOption.setExplanationText(null);
        }

        existingOption.setMediaId(dto.getMediaId());
        existingOption.setUpdatedOn(LocalDateTime.now());
    }

    /**
     * Copy quiz slide and return new quiz slide ID
     */
    public String copyQuizSlide(String sourceQuizSlideId) {
        QuizSlide originalQuizSlide = quizSlideRepository.findById(sourceQuizSlideId)
                .orElseThrow(() -> new VacademyException("Quiz slide not found"));

        QuizSlide newQuizSlide = new QuizSlide();
        newQuizSlide.setId(UUID.randomUUID().toString());
        newQuizSlide.setTitle(originalQuizSlide.getTitle());
        newQuizSlide.setTimeLimitInMinutes(originalQuizSlide.getTimeLimitInMinutes());
        newQuizSlide.setMarksPerQuestion(originalQuizSlide.getMarksPerQuestion() != null ? originalQuizSlide.getMarksPerQuestion() : 1.0);
        newQuizSlide.setNegativeMarking(originalQuizSlide.getNegativeMarking() != null ? originalQuizSlide.getNegativeMarking() : 0.0);
        newQuizSlide.setPassPercentage(originalQuizSlide.getPassPercentage());
        newQuizSlide.setPartialMarking(Boolean.TRUE.equals(originalQuizSlide.getPartialMarking()));
        newQuizSlide.setReAttemptCount(originalQuizSlide.getReAttemptCount());
        newQuizSlide.setShowAnswerAfterEachQuestion(Boolean.TRUE.equals(originalQuizSlide.getShowAnswerAfterEachQuestion()));
        newQuizSlide.setShowTranslation(Boolean.TRUE.equals(originalQuizSlide.getShowTranslation()));

        // Copy description RichTextData if it exists
        if (originalQuizSlide.getDescriptionRichText() != null) {
            RichTextData newDescriptionRichText = new RichTextData();
            newDescriptionRichText.setId(UUID.randomUUID().toString());
            newDescriptionRichText.setType(originalQuizSlide.getDescriptionRichText().getType());
            newDescriptionRichText.setContent(originalQuizSlide.getDescriptionRichText().getContent());
            newQuizSlide.setDescriptionRichText(newDescriptionRichText);
        }

        // Copy questions if they exist
        if (originalQuizSlide.getQuestions() != null && !originalQuizSlide.getQuestions().isEmpty()) {
            List<QuizSlideQuestion> newQuestions = originalQuizSlide.getQuestions().stream()
                    .map(this::copyQuizSlideQuestion)
                    .collect(Collectors.toList());
            newQuizSlide.setQuestions(newQuestions);
        }

        QuizSlide savedQuizSlide = quizSlideRepository.save(newQuizSlide);
        return savedQuizSlide.getId();
    }

    /**
     * Copy individual quiz slide question
     */
    private QuizSlideQuestion copyQuizSlideQuestion(QuizSlideQuestion originalQuestion) {
        QuizSlideQuestion newQuestion = new QuizSlideQuestion();
        newQuestion.setId(UUID.randomUUID().toString());
        newQuestion.setMediaId(originalQuestion.getMediaId());
        newQuestion.setStatus(originalQuestion.getStatus());
        newQuestion.setQuestionResponseType(originalQuestion.getQuestionResponseType());
        newQuestion.setQuestionType(originalQuestion.getQuestionType());
        newQuestion.setAccessLevel(originalQuestion.getAccessLevel());
        newQuestion.setAutoEvaluationJson(originalQuestion.getAutoEvaluationJson());
        // CBE_RESPONSE: the solution and marking scheme live apart from auto_evaluation_json.
        newQuestion.setEvaluationSecretJson(originalQuestion.getEvaluationSecretJson());
        newQuestion.setEvaluationType(originalQuestion.getEvaluationType());
        newQuestion.setQuestionOrder(originalQuestion.getQuestionOrder());
        newQuestion.setCanSkip(originalQuestion.getCanSkip());
        newQuestion.setCreatedAt(LocalDateTime.now());
        newQuestion.setUpdatedAt(LocalDateTime.now());

        // Copy RichTextData if they exist
        if (originalQuestion.getParentRichText() != null) {
            RichTextData newParentRichText = new RichTextData();
            newParentRichText.setId(UUID.randomUUID().toString());
            newParentRichText.setType(originalQuestion.getParentRichText().getType());
            newParentRichText.setContent(originalQuestion.getParentRichText().getContent());
            newQuestion.setParentRichText(newParentRichText);
        }

        if (originalQuestion.getText() != null) {
            RichTextData newText = new RichTextData();
            newText.setId(UUID.randomUUID().toString());
            newText.setType(originalQuestion.getText().getType());
            newText.setContent(originalQuestion.getText().getContent());
            newQuestion.setText(newText);
        }

        if (originalQuestion.getExplanationText() != null) {
            RichTextData newExplanationText = new RichTextData();
            newExplanationText.setId(UUID.randomUUID().toString());
            newExplanationText.setType(originalQuestion.getExplanationText().getType());
            newExplanationText.setContent(originalQuestion.getExplanationText().getContent());
            newQuestion.setExplanationText(newExplanationText);
        }

        return newQuestion;
    }
}