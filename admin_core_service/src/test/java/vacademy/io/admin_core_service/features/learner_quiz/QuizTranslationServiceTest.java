package vacademy.io.admin_core_service.features.learner_quiz;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.course_settings.service.PackageSettingService;
import vacademy.io.admin_core_service.features.institute.service.setting.InstituteSettingService;
import vacademy.io.admin_core_service.features.learner_quiz.dto.QuizTranslationResponse;
import vacademy.io.admin_core_service.features.learner_quiz.repository.QuizTranslationRepository;
import vacademy.io.admin_core_service.features.learner_quiz.repository.QuizTranslationRepository.QuizTextTranslationRow;
import vacademy.io.admin_core_service.features.learner_quiz.repository.QuizTranslationRepository.QuizTranslationTargetRow;
import vacademy.io.admin_core_service.features.learner_quiz.service.LearnerQuizAccessService;
import vacademy.io.admin_core_service.features.learner_quiz.service.QuizTranslationService;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("Side-by-side quiz translation for the learner")
class QuizTranslationServiceTest {

    private final LearnerQuizAccessService access = mock(LearnerQuizAccessService.class);
    private final QuizTranslationRepository repository = mock(QuizTranslationRepository.class);
    private final PackageSettingService settings = mock(PackageSettingService.class);
    private final InstituteSettingService instituteSettings = mock(InstituteSettingService.class);
    private final QuizTranslationService service =
            new QuizTranslationService(access, repository, settings, instituteSettings, new ObjectMapper());
    private final CustomUserDetails user = mock(CustomUserDetails.class);

    @BeforeEach
    void setUp() {
        when(access.requireAccess(any(), eq("slide-1"), any(), any(), any()))
                .thenReturn(new LearnerQuizAccessService.Access("inst", "ps-1", "ch-1"));
        when(repository.findPackageIdOfSession("ps-1")).thenReturn(Optional.of("pkg-1"));
        instituteFeature(true);
    }

    private void instituteFeature(Object enabled) {
        when(instituteSettings.getSettingByInstituteIdAndKey("inst", "COURSE_SETTING"))
                .thenReturn(enabled == null ? Map.of("newSlidePosition", "TOP") : Map.of("quizTranslationEnabled", enabled));
    }

    private void quiz(boolean showTranslation) {
        QuizTranslationTargetRow row = mock(QuizTranslationTargetRow.class);
        when(row.getQuizId()).thenReturn("quiz-1");
        when(row.getShowTranslation()).thenReturn(showTranslation);
        when(repository.findQuizBySlideId("slide-1")).thenReturn(Optional.of(row));
    }

    private void courseLocale(Object locale) {
        when(settings.getSettingData("pkg-1", QuizTranslationService.SETTING_KEY))
                .thenReturn(locale == null ? null : Map.of("locale", locale));
    }

    private static QuizTextTranslationRow text(String id, String translated) {
        return text(id, "<p>original " + id + "</p>", translated);
    }

    private static QuizTextTranslationRow text(String id, String source, String translated) {
        QuizTextTranslationRow row = mock(QuizTextTranslationRow.class);
        when(row.getRichTextId()).thenReturn(id);
        when(row.getSourceContent()).thenReturn(source);
        when(row.getTranslatedContent()).thenReturn(translated);
        return row;
    }

    @Test
    @DisplayName("returns the course language, its label and the current translations")
    void returnsTranslations() {
        quiz(true);
        courseLocale("de");
        List<QuizTextTranslationRow> rows = List.of(
                text("rt-q", "<p>Gestern ___ ich ins Kino gegangen.</p>"),
                text("rt-o", "<p>bin</p>"));
        when(repository.findQuizTextTranslations("quiz-1", "de")).thenReturn(rows);

        QuizTranslationResponse response = service.forLearner(user, "slide-1", "ps-1", "inst");

        assertThat(response.locale()).isEqualTo("de");
        assertThat(response.label()).isEqualTo("Deutsch");
        assertThat(response.translations()).containsExactly(
                Map.entry("rt-q", "<p>Gestern ___ ich ins Kino gegangen.</p>"),
                Map.entry("rt-o", "<p>bin</p>"));
        assertThat(response.originals()).containsOnlyKeys("rt-q", "rt-o");
    }

    @Test
    @DisplayName("leaves out blank translations")
    void leavesOutBlankTranslations() {
        quiz(true);
        courseLocale("es");
        List<QuizTextTranslationRow> rows = List.of(
                text("rt-blank", "  "),
                text("rt-ok", "<p>vale</p>"));
        when(repository.findQuizTextTranslations("quiz-1", "es")).thenReturn(rows);

        QuizTranslationResponse response = service.forLearner(user, "slide-1", "ps-1", "inst");

        assertThat(response.translations()).containsOnlyKeys("rt-ok");
        assertThat(response.originals()).containsOnlyKeys("rt-ok");
    }

    @Test
    @DisplayName("the quiz switch is off: nothing, and no translation is read")
    void quizSwitchOff() {
        quiz(false);
        courseLocale("fr");

        QuizTranslationResponse response = service.forLearner(user, "slide-1", "ps-1", "inst");

        assertThat(response.locale()).isNull();
        assertThat(response.translations()).isEmpty();
        verify(repository, never()).findQuizTextTranslations(anyString(), anyString());
    }

    @Test
    @DisplayName("the course has no quiz translation language (or an unknown one): nothing")
    void noCourseLanguage() {
        quiz(true);
        courseLocale(null);
        assertThat(service.forLearner(user, "slide-1", "ps-1", "inst").translations()).isEmpty();

        courseLocale("xx");
        assertThat(service.forLearner(user, "slide-1", "ps-1", "inst").locale()).isNull();
        verify(repository, never()).findQuizTextTranslations(anyString(), anyString());
    }

    @Test
    @DisplayName("sends the original with each translation, so the left side is never the translation twice")
    void sendsOriginals() {
        quiz(true);
        courseLocale("hi");
        List<QuizTextTranslationRow> rows = List.of(text("rt-q", "<p>What is 2+2?</p>", "<p>2+2 कितना है?</p>"));
        when(repository.findQuizTextTranslations("quiz-1", "hi")).thenReturn(rows);

        QuizTranslationResponse response = service.forLearner(user, "slide-1", "ps-1", "inst");

        assertThat(response.originals()).containsExactly(Map.entry("rt-q", "<p>What is 2+2?</p>"));
        assertThat(response.translations()).containsExactly(Map.entry("rt-q", "<p>2+2 कितना है?</p>"));
    }

    @Test
    @DisplayName("a platform language works the same way (Hindi next to an English quiz)")
    void platformLanguage() {
        quiz(true);
        courseLocale("hi-IN");
        List<QuizTextTranslationRow> rows = List.of(
                text("rt-q", "<p>2+2 कितना है?</p>"));
        when(repository.findQuizTextTranslations("quiz-1", "hi")).thenReturn(rows);

        QuizTranslationResponse response = service.forLearner(user, "slide-1", "ps-1", "inst");

        assertThat(response.locale()).isEqualTo("hi");
        assertThat(response.label()).isEqualTo("हिन्दी");
        assertThat(response.translations()).containsOnlyKeys("rt-q");
    }

    @Test
    @DisplayName("the institute has the feature off (the default): nothing, even for a quiz switched on")
    void instituteFeatureOff() {
        quiz(true);
        courseLocale("fr");
        instituteFeature(null);
        assertThat(service.forLearner(user, "slide-1", "ps-1", "inst").locale()).isNull();
        instituteFeature(false);
        assertThat(service.forLearner(user, "slide-1", "ps-1", "inst").locale()).isNull();
        when(instituteSettings.getSettingByInstituteIdAndKey("inst", "COURSE_SETTING"))
                .thenThrow(new RuntimeException("Institute Not Found"));
        assertThat(service.forLearner(user, "slide-1", "ps-1", "inst").locale()).isNull();
        verify(repository, never()).findQuizTextTranslations(anyString(), anyString());
    }

    @Test
    @DisplayName("a caller who may not open the quiz is refused before anything is read")
    void refused() {
        when(access.requireAccess(any(), eq("slide-2"), any(), any(), any()))
                .thenThrow(new ForbiddenException(LearnerQuizAccessService.NOT_ENROLLED));

        assertThatThrownBy(() -> service.forLearner(user, "slide-2", "ps-1", "inst"))
                .isInstanceOf(ForbiddenException.class);
        verify(repository, never()).findQuizBySlideId(anyString());
    }
}
