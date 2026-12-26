package vacademy.io.admin_core_service.features.learner_quiz.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.course_settings.service.PackageSettingService;
import vacademy.io.admin_core_service.features.institute.service.setting.InstituteSettingService;
import vacademy.io.admin_core_service.features.learner_quiz.dto.QuizTranslationResponse;
import vacademy.io.admin_core_service.features.learner_quiz.repository.QuizTranslationRepository;
import vacademy.io.admin_core_service.features.learner_quiz.repository.QuizTranslationRepository.QuizTextTranslationRow;
import vacademy.io.admin_core_service.features.learner_quiz.repository.QuizTranslationRepository.QuizTranslationTargetRow;
import vacademy.io.admin_core_service.features.translation.service.ContentTranslationLocales;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Side-by-side quiz translation: the learner sees each question, passage and option in
 * the original and, next to it, in the course's quiz translation language.
 *
 * <p>Shown only when all of these hold: the institute has the feature on (Settings, Course:
 * {@code COURSE_SETTING.quizTranslationEnabled}, off unless an admin turns it on), the quiz
 * has "Show translation" on, the course has a quiz translation language ({@code package.course_setting}, key
 * {@value #SETTING_KEY}, {@code data.locale}), and a published translation exists.
 *
 * <p>Like the rest of course translation, PUBLISHED and STALE translations are both shown
 * (a slightly old translation beats a blank). Saving a quiz sends every question's HTML
 * again, so a source-hash check could hide all translations after a settings-only save.
 * After editing a question, run Translate again: unchanged texts come from translation memory.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class QuizTranslationService {

    /** Course setting key in package.course_setting. */
    public static final String SETTING_KEY = "QUIZ_TRANSLATION_SETTING";

    /** Institute switch for the whole feature, in the institute COURSE_SETTING. Off when absent. */
    public static final String INSTITUTE_SETTING_KEY = "COURSE_SETTING";
    public static final String INSTITUTE_FLAG = "quizTranslationEnabled";

    private final LearnerQuizAccessService accessService;
    private final QuizTranslationRepository repository;
    private final PackageSettingService packageSettingService;
    private final InstituteSettingService instituteSettingService;
    private final ObjectMapper objectMapper;

    @Transactional(readOnly = true)
    public QuizTranslationResponse forLearner(CustomUserDetails user, String slideId, String packageSessionId,
            String clientInstituteId) {
        // Same gate as grading: a live membership in a batch that has the slide, or staff previewing it.
        LearnerQuizAccessService.Access access = accessService.requireAccess(user, slideId, clientInstituteId,
                packageSessionId, null);

        if (!instituteEnabled(access.instituteId())) {
            return QuizTranslationResponse.none();
        }
        Optional<QuizTranslationTargetRow> quiz = repository.findQuizBySlideId(slideId);
        if (quiz.isEmpty() || !Boolean.TRUE.equals(quiz.get().getShowTranslation())) {
            return QuizTranslationResponse.none();
        }
        String batch = StringUtils.hasText(access.packageSessionId()) ? access.packageSessionId() : packageSessionId;
        if (!StringUtils.hasText(batch)) {
            return QuizTranslationResponse.none();
        }
        String locale = repository.findPackageIdOfSession(batch).map(this::courseLocale).orElse(null);
        if (locale == null) {
            return QuizTranslationResponse.none();
        }

        Map<String, String> translations = new LinkedHashMap<>();
        Map<String, String> originals = new LinkedHashMap<>();
        for (QuizTextTranslationRow row : repository.findQuizTextTranslations(quiz.get().getQuizId(), locale)) {
            if (StringUtils.hasText(row.getTranslatedContent())) {
                translations.put(row.getRichTextId(), row.getTranslatedContent());
                if (row.getSourceContent() != null) {
                    originals.put(row.getRichTextId(), row.getSourceContent());
                }
            }
        }
        return new QuizTranslationResponse(locale, ContentTranslationLocales.label(locale), translations,
                originals);
    }

    /** The institute turned the feature on; false when unset or unreadable. */
    boolean instituteEnabled(String instituteId) {
        if (!StringUtils.hasText(instituteId)) {
            return false;
        }
        try {
            Object data = instituteSettingService.getSettingByInstituteIdAndKey(instituteId, INSTITUTE_SETTING_KEY);
            if (data instanceof Map<?, ?> map) {
                Object flag = map.get(INSTITUTE_FLAG);
                return Boolean.TRUE.equals(flag) || "true".equals(String.valueOf(flag));
            }
            return false;
        } catch (RuntimeException e) {
            log.warn("[quiz-translation] unreadable {} for institute {}: {}", INSTITUTE_SETTING_KEY, instituteId,
                    e.getMessage());
            return false;
        }
    }

    /** {@code setting.QUIZ_TRANSLATION_SETTING.data.locale} of the course, or null. */
    String courseLocale(String packageId) {
        try {
            Object data = packageSettingService.getSettingData(packageId, SETTING_KEY);
            if (data == null) {
                return null;
            }
            Map<?, ?> map = objectMapper.convertValue(data, Map.class);
            Object locale = map.get("locale");
            return locale == null ? null : ContentTranslationLocales.normalizeOrNull(String.valueOf(locale));
        } catch (RuntimeException e) {
            log.warn("[quiz-translation] unreadable setting for package {}: {}", packageId, e.getMessage());
            return null;
        }
    }
}
