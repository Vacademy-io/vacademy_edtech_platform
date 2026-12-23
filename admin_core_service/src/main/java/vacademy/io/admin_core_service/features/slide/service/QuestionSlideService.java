package vacademy.io.admin_core_service.features.slide.service;

import vacademy.io.admin_core_service.features.content_scope.service.ContentScopeGuard;
import org.hibernate.proxy.HibernateProxy;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.common.service.RichTextDataService;
import vacademy.io.admin_core_service.features.slide.cbe.CbeConfigSecrets;
import vacademy.io.admin_core_service.features.slide.dto.OptionDTO;
import vacademy.io.admin_core_service.features.slide.dto.QuestionSlideDTO;
import vacademy.io.admin_core_service.features.slide.dto.SlideDTO;
import vacademy.io.admin_core_service.features.slide.entity.Option;
import vacademy.io.admin_core_service.features.slide.entity.QuestionSlide;
import vacademy.io.admin_core_service.features.slide.entity.Slide;
import vacademy.io.admin_core_service.features.slide.enums.SlideStatus;
import vacademy.io.admin_core_service.features.slide.enums.SlideTypeEnum;
import vacademy.io.admin_core_service.features.slide.repository.OptionRepository;
import vacademy.io.admin_core_service.features.slide.repository.QuestionSlideRepository;
import vacademy.io.common.ai.dto.RichTextDataDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.VacademyException;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

@Service
public class QuestionSlideService {

    @Autowired
    private SlideService slideService;

    @Autowired
    private QuestionSlideRepository questionSlideRepository;

    @Autowired
    private RichTextDataService richTextDataService;

    @Autowired
    private OptionRepository optionRepository;

    @Autowired
    private ContentScopeGuard contentScopeGuard;

    @Autowired
    private SlidePartIdsGuard slidePartIds;

    public String addOrUpdateQuestionSlide(SlideDTO slideDTO, String chapterId,String moduleId,String subjectId,String packageSessionId, CustomUserDetails userDetails) {
        contentScopeGuard.requireSlideEdit(userDetails, chapterId, slideDTO);
        if (slideDTO.isNewSlide()) {
            return addQuestionSlide(slideDTO, chapterId, userDetails);
        }
        return updateQuestionSlide(slideDTO, chapterId,moduleId,subjectId,packageSessionId, userDetails);
    }

    public String addOrUpdateQuestionSlideRequest(SlideDTO slideDTO, String chapterId, CustomUserDetails userDetails) {
        slideDTO.setStatus(SlideStatus.PENDING_APPROVAL.name());
        return addQuestionSlide(slideDTO, chapterId, userDetails);
    }

    public String addQuestionSlide(SlideDTO slideDTO, String chapterId) {
        return addQuestionSlide(slideDTO, chapterId, null);
    }

    public String addQuestionSlide(SlideDTO slideDTO, String chapterId, CustomUserDetails user) {
        partsNamedAreOfThisSlide(slideDTO, null, user);
        separateCbeSecretForCreate(slideDTO.getQuestionSlide());
        QuestionSlide questionSlide = new QuestionSlide(slideDTO.getQuestionSlide());
        QuestionSlide savedQuestionSlide = questionSlideRepository.save(questionSlide);
        return slideService.saveSlide(slideDTO.getId(), savedQuestionSlide.getId(), SlideTypeEnum.QUESTION.name(),
                slideDTO.getStatus(), slideDTO.getTitle(), slideDTO.getDescription(),
                slideDTO.getImageFileId(), slideDTO.getSlideOrder(), chapterId);
    }

    public String updateQuestionSlide(SlideDTO slideDTO, String chapterId,String moduleId,String subjectId,String packageSessionId) {
        return updateQuestionSlide(slideDTO, chapterId, moduleId, subjectId, packageSessionId, null);
    }

    public String updateQuestionSlide(SlideDTO slideDTO, String chapterId,String moduleId,String subjectId,String packageSessionId, CustomUserDetails user) {
        QuestionSlideDTO questionSlideDTO = slideDTO.getQuestionSlide();
        QuestionSlide questionSlide = questionSlideRepository.findById(questionSlideDTO.getId())
                .orElseThrow(() -> new VacademyException("Question slide not found"));

        List<Option> optionsRead = partsNamedAreOfThisSlide(slideDTO, questionSlide, user);

        updateData(questionSlideDTO, questionSlide, optionsRead);

        questionSlideRepository.save(questionSlide);
        slideService.updateSlide(slideDTO.getId(), slideDTO.getStatus(), slideDTO.getTitle(),
                slideDTO.getDescription(), slideDTO.getImageFileId(), slideDTO.getSlideOrder(), chapterId,packageSessionId,moduleId,subjectId);

        return "success";
    }

    /**
     * CBE_RESPONSE: the solution, marking scheme and grading notes never stay in
     * auto_evaluation_json, which learners receive. Whatever the client sent, they are moved
     * into evaluation_secret_json here. Any other question type stores no secret.
     */
    void separateCbeSecretForCreate(QuestionSlideDTO dto) {
        if (dto == null) {
            return;
        }
        if (!CbeConfigSecrets.isCbe(dto.getQuestionType(), dto.getAutoEvaluationJson())) {
            dto.setEvaluationSecretJson(null);
            return;
        }
        CbeConfigSecrets.Split split = CbeConfigSecrets.split(dto.getAutoEvaluationJson(),
                dto.getEvaluationSecretJson());
        dto.setAutoEvaluationJson(split.redactedConfig());
        dto.setEvaluationSecretJson(split.resolve(null));
    }

    /**
     * As {@link #separateCbeSecretForCreate}, on an update. A request that carries no secret
     * (neither secret keys in the config nor a non-blank evaluation_secret_json) leaves the
     * stored one alone: only an explicit secret replaces it.
     */
    void applyCbeSecretOnUpdate(QuestionSlideDTO dto, QuestionSlide questionSlide) {
        String type = dto.getQuestionType() != null ? dto.getQuestionType() : questionSlide.getQuestionType();
        if (!CbeConfigSecrets.isCbe(type, dto.getAutoEvaluationJson())) {
            return;
        }
        CbeConfigSecrets.Split split = CbeConfigSecrets.split(dto.getAutoEvaluationJson(),
                dto.getEvaluationSecretJson());
        dto.setAutoEvaluationJson(split.redactedConfig());
        String secret = split.resolve(questionSlide.getEvaluationSecretJson());
        if (secret != null) {
            questionSlide.setEvaluationSecretJson(secret);
        }
    }

    /**
     * The rule of {@link SlidePartIdsGuard} for a question slide, before anything of the save is stored.
     *
     * <p>A new slide is saved with its options built from the ids as they were sent: those ids are
     * asked about with one statement. A stored slide is saved by {@link #updateData}, which reads
     * the options by the ids sent wherever they are and changes them: they are read here in its
     * place, the ones of another slide are counted, and the rows are handed on so that they are read
     * once. A text is addressed by the id sent only where the slide, or the option read, has no text
     * of its own to take the id from: those ids are asked about with one statement.
     *
     * @param stored the question slide as it was read, or null when the save creates it
     * @return the options read by the ids sent, for {@link #updateOptions}; null when they were not read
     */
    private List<Option> partsNamedAreOfThisSlide(SlideDTO slideDTO, QuestionSlide stored, CustomUserDetails user) {
        if (slidePartIds.isOff()) {
            return null;
        }
        AtomicReference<List<Option>> optionsRead = new AtomicReference<>();
        slidePartIds.beforeStoring(slideDTO.getId(), user, named -> {
            QuestionSlideDTO dto = slideDTO.getQuestionSlide();
            if (dto == null || dto.getId() == null) {
                return;
            }
            List<OptionDTO> optionDTOs = dto.getOptions() == null ? List.of()
                    : dto.getOptions().stream().filter(Objects::nonNull).toList();
            if (stored == null) {
                named.ids(SlidePartIdsGuard.Kind.OPTION,
                        optionDTOs.stream().map(OptionDTO::getId).filter(Objects::nonNull).toList(),
                        ids -> optionRepository.findIdsNotOfQuestionSlide(ids, dto.getId()));
                return;
            }
            Set<String> textIds = new LinkedHashSet<>();
            addIdSentForMissingText(textIds, dto.getParentRichText(), stored.getParentRichText());
            addIdSentForMissingText(textIds, dto.getTextData(), stored.getTextData());
            addIdSentForMissingText(textIds, dto.getExplanationTextData(), stored.getExplanationTextData());
            if (!optionDTOs.isEmpty()) {
                List<Option> options = optionRepository.findAllById(
                        optionDTOs.stream().map(OptionDTO::getId).filter(StringUtils::hasText).collect(Collectors.toList()));
                optionsRead.set(options);
                Map<String, Option> optionsById = options.stream()
                        .collect(Collectors.toMap(Option::getId, option -> option, (first, second) -> first));
                named.rowsOfOtherSlides(SlidePartIdsGuard.Kind.OPTION, (int) options.stream()
                        .filter(option -> !dto.getId().equals(questionSlideIdOf(option))).count());
                for (OptionDTO optionDTO : optionDTOs) {
                    Option option = StringUtils.hasText(optionDTO.getId()) ? optionsById.get(optionDTO.getId()) : null;
                    if (option != null) {
                        addIdSentForMissingText(textIds, optionDTO.getText(), option.getText());
                        addIdSentForMissingText(textIds, optionDTO.getExplanationTextData(), option.getExplanationTextData());
                    }
                }
            }
            named.ids(SlidePartIdsGuard.Kind.TEXT, textIds,
                    ids -> questionSlideRepository.findTextIdsNotOfSlide(ids, dto.getId()));
        });
        return optionsRead.get();
    }

    /** {@code sent}'s id, when {@link #updateData} would address a stored text by it: there is no {@code own}. */
    private static void addIdSentForMissingText(Set<String> ids, RichTextDataDTO sent, Object own) {
        if (sent != null && own == null && StringUtils.hasText(sent.getId())) {
            ids.add(sent.getId());
        }
    }

    /** The id of the question slide an option belongs to, read without loading that slide; null when it has none. */
    private static String questionSlideIdOf(Option option) {
        QuestionSlide slide = option.getQuestionSlide();
        if (slide instanceof HibernateProxy proxy) {
            return (String) proxy.getHibernateLazyInitializer().getIdentifier();
        }
        return slide == null ? null : slide.getId();
    }

    public void updateData(QuestionSlideDTO dto, QuestionSlide questionSlide) {
        updateData(dto, questionSlide, null);
    }

    /** @param optionsRead the options already read by the ids {@code dto} names, or null to read them here */
    private void updateData(QuestionSlideDTO dto, QuestionSlide questionSlide, List<Option> optionsRead) {
        if (dto.getId() != null) {
            questionSlide.setId(dto.getId());
        }

        applyCbeSecretOnUpdate(dto, questionSlide);

        List<RichTextDataDTO> richTextDTOs = new ArrayList<>();

        if (dto.getParentRichText() != null) {
            if (questionSlide.getParentRichText() != null) {
                dto.getParentRichText().setId(questionSlide.getParentRichText().getId());
            }
            richTextDTOs.add(dto.getParentRichText());
        }

        if (dto.getTextData() != null) {
            if (questionSlide.getTextData() != null) {
                dto.getTextData().setId(questionSlide.getTextData().getId());
            }
            richTextDTOs.add(dto.getTextData());
        }

        if (dto.getExplanationTextData() != null) {
            if (questionSlide.getExplanationTextData() != null) {
                dto.getExplanationTextData().setId(questionSlide.getExplanationTextData().getId());
            }
            richTextDTOs.add(dto.getExplanationTextData());
        }

        if (!richTextDTOs.isEmpty()) {
            richTextDataService.updateRichTextDataInBulk(richTextDTOs);
        }

        if (StringUtils.hasText(dto.getMediaId())) {
            questionSlide.setMediaId(dto.getMediaId());
        }
        if (dto.getQuestionResponseType() != null) {
            questionSlide.setQuestionResponseType(dto.getQuestionResponseType());
        }
        if (dto.getQuestionType() != null) {
            questionSlide.setQuestionType(dto.getQuestionType());
        }
        if (dto.getAccessLevel() != null) {
            questionSlide.setAccessLevel(dto.getAccessLevel());
        }
        if (dto.getAutoEvaluationJson() != null && !dto.getAutoEvaluationJson().isEmpty()) {
            questionSlide.setAutoEvaluationJson(dto.getAutoEvaluationJson());
        }
        if (dto.getEvaluationType() != null) {
            questionSlide.setEvaluationType(dto.getEvaluationType());
        }
        if (dto.getDefaultQuestionTimeMins() != null) {
            questionSlide.setDefaultQuestionTimeMins(dto.getDefaultQuestionTimeMins());
        }
        if (dto.getOptions() != null && !dto.getOptions().isEmpty()) {
            updateOptions(dto.getOptions(), optionsRead);
        }
        if (dto.getPoints() != null){
            questionSlide.setPoints(dto.getPoints());
        }
        if (dto.getReAttemptCount() != null){
            questionSlide.setReAttemptCount(dto.getReAttemptCount());
        }
        if (dto.getShowAnswerAfterSubmit() != null) {
            questionSlide.setShowAnswerAfterSubmit(dto.getShowAnswerAfterSubmit());
        }
        if (StringUtils.hasText(dto.getSourceType())){
            questionSlide.setSourceType(dto.getSourceType());
        }
    }

    private void updateOptions(List<OptionDTO> optionDTOS, List<Option> optionsRead) {
        if (optionDTOS == null || optionDTOS.isEmpty()) {
            return;
        }

        List<String> optionIds = optionDTOS.stream()
                .map(OptionDTO::getId)
                .filter(StringUtils::hasText)
                .collect(Collectors.toList());

        List<Option> existingOptions = optionsRead != null ? optionsRead : optionRepository.findAllById(optionIds);
        Map<String, Option> optionMap = existingOptions.stream()
                .collect(Collectors.toMap(Option::getId, o -> o));

        List<RichTextDataDTO> richTextDTOs = new ArrayList<>();
        List<Option> optionsToSave = new ArrayList<>();

        for (OptionDTO optionDTO : optionDTOS) {
            if (optionDTO == null || !StringUtils.hasText(optionDTO.getId())) continue;

            Option option = optionMap.get(optionDTO.getId());
            if (option == null) continue;

            if (optionDTO.getText() != null) {
                if (option.getText() != null) {
                    optionDTO.getText().setId(option.getText().getId());
                }
                richTextDTOs.add(optionDTO.getText());
            }

            if (StringUtils.hasText(optionDTO.getMediaId())) {
                option.setMediaId(optionDTO.getMediaId());
            }

            if (optionDTO.getExplanationTextData() != null) {
                if (option.getExplanationTextData() != null) {
                    optionDTO.getExplanationTextData().setId(option.getExplanationTextData().getId());
                }
                richTextDTOs.add(optionDTO.getExplanationTextData());
            }

            optionsToSave.add(option);
        }

        if (!richTextDTOs.isEmpty()) {
            richTextDataService.updateRichTextDataInBulk(richTextDTOs);
        }

        if (!optionsToSave.isEmpty()) {
            optionRepository.saveAll(optionsToSave);
        }
    }
}
