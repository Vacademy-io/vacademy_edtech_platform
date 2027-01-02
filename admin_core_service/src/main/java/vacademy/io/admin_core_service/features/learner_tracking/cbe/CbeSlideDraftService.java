package vacademy.io.admin_core_service.features.learner_tracking.cbe;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.learner_tracking.cbe.dto.CbeAttemptResponse;
import vacademy.io.admin_core_service.features.learner_tracking.cbe.dto.CbeDraftRequest;
import vacademy.io.admin_core_service.features.slide.entity.Slide;
import vacademy.io.admin_core_service.features.slide.enums.SlideTypeEnum;
import vacademy.io.admin_core_service.features.slide.repository.SlideRepository;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;
import vacademy.io.common.exceptions.InvalidRequestException;
import vacademy.io.common.exceptions.ResourceNotFoundException;

/**
 * Server copy of a learner's unsent answer on a Spreadsheet &amp; Written Response question
 * slide, saved while they type (the browser keeps its own copy too). Read back by
 * my-attempts while it is newer than the latest submission; a submission removes it.
 * docs/CBE_RESPONSE_QUESTION.md section 5.2.
 */
@Slf4j
@Service
public class CbeSlideDraftService {

    /** The learner app refuses answers over 300 KB; the stored JSON gets twice that. */
    static final int MAX_DRAFT_CHARS = 600_000;

    private final CbeSlideDraftRepository draftRepository;
    private final SlideRepository slideRepository;
    private final ObjectMapper objectMapper;

    public CbeSlideDraftService(CbeSlideDraftRepository draftRepository, SlideRepository slideRepository,
            ObjectMapper objectMapper) {
        this.draftRepository = draftRepository;
        this.slideRepository = slideRepository;
        this.objectMapper = objectMapper;
    }

    /** Saves the draft (the latest save wins). True when a row was written. */
    @Transactional
    public boolean save(CbeDraftRequest request, CustomUserDetails user) {
        if (user == null || !StringUtils.hasText(user.getUserId())) {
            throw new ForbiddenException("Sign in to save your answer");
        }
        if (request == null || !StringUtils.hasText(request.getSlideId())) {
            throw new InvalidRequestException("slide_id is required");
        }
        JsonNode answer = request.getAnswer();
        if (answer == null || !answer.isObject() || !answer.path("parts").isObject()) {
            throw new InvalidRequestException("answer.parts is required");
        }
        Long savedAt = request.getSavedAtMillis();
        if (savedAt == null || savedAt <= 0) {
            throw new InvalidRequestException("saved_at_millis is required");
        }
        String json;
        try {
            json = objectMapper.writeValueAsString(answer);
        } catch (JsonProcessingException e) {
            throw new InvalidRequestException("The answer could not be read");
        }
        if (json.length() > MAX_DRAFT_CHARS) {
            throw new InvalidRequestException("The answer is too large to save");
        }
        Slide slide = slideRepository.findById(request.getSlideId())
                .orElseThrow(() -> new ResourceNotFoundException("This question is no longer available"));
        if (!SlideTypeEnum.QUESTION.name().equalsIgnoreCase(slide.getSourceType())
                || !("PUBLISHED".equals(slide.getStatus()) || "UNSYNC".equals(slide.getStatus()))) {
            throw new ResourceNotFoundException("This question is no longer available");
        }
        return draftRepository.upsert(user.getUserId(), request.getSlideId(), json, savedAt) > 0;
    }

    /** The draft newer than the learner's latest submission, or null. Never fails the caller. */
    public CbeAttemptResponse.Draft current(String userId, String slideId) {
        try {
            return draftRepository.findCurrent(userId, slideId)
                    .map(row -> {
                        JsonNode answer = readTree(row.getAnswerJson());
                        if (answer == null) {
                            return null;
                        }
                        CbeAttemptResponse.Draft draft = new CbeAttemptResponse.Draft();
                        draft.setAnswer(answer);
                        draft.setSavedAtMillis(row.getClientSavedAt());
                        return draft;
                    })
                    .orElse(null);
        } catch (RuntimeException e) {
            log.warn("[cbe-draft] reading the draft failed user={} slide={}: {}", userId, slideId, e.getMessage());
            return null;
        }
    }

    /**
     * Removes the draft once its answer has been submitted, in a transaction of its own. The
     * caller keeps any failure away from the submission.
     */
    @Transactional
    public void clear(String userId, String slideId) {
        draftRepository.delete(userId, slideId);
    }

    private JsonNode readTree(String json) {
        if (!StringUtils.hasText(json)) {
            return null;
        }
        try {
            return objectMapper.readTree(json);
        } catch (JsonProcessingException e) {
            return null;
        }
    }
}
