package vacademy.io.admin_core_service.features.translation;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.institute.service.InstituteReportLanguageService;
import vacademy.io.admin_core_service.features.translation.service.ContentTranslationLocales;
import vacademy.io.common.core.i18n.LocaleRegistry;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("Content translation languages: every language the platform supports, from its own lists")
class ContentTranslationLocalesTest {

    @Test
    @DisplayName("every UI locale and every report language is a translation language")
    void everySupportedLanguage() {
        assertThat(ContentTranslationLocales.ALL).containsAll(LocaleRegistry.SUPPORTED);
        assertThat(ContentTranslationLocales.ALL).containsAll(InstituteReportLanguageService.LANGUAGES.keySet());
        assertThat(ContentTranslationLocales.ALL).doesNotHaveDuplicates();
        // UI locales come first, in their own order.
        assertThat(ContentTranslationLocales.ALL.subList(0, LocaleRegistry.SUPPORTED.size()))
                .containsExactlyElementsOf(LocaleRegistry.SUPPORTED);
        for (String code : ContentTranslationLocales.ALL) {
            assertThat(ContentTranslationLocales.normalizeOrNull(code)).isEqualTo(code);
            assertThat(ContentTranslationLocales.label(code)).isNotBlank();
        }
    }

    @Test
    @DisplayName("a language that is not a UI locale is translation-only, and the request locale chain does not know it")
    void translationOnly() {
        for (String code : ContentTranslationLocales.ALL) {
            boolean ui = LocaleRegistry.SUPPORTED.contains(code);
            assertThat(ContentTranslationLocales.isTranslationOnly(code)).as(code).isEqualTo(!ui);
            if (!ui) {
                // A browser in this language still reads the original: nothing is swapped in place.
                assertThat(LocaleRegistry.isSupported(code)).as(code).isFalse();
            }
        }
        assertThat(ContentTranslationLocales.TRANSLATION_ONLY).isNotEmpty();
    }

    @Test
    @DisplayName("region and underscore spellings resolve to the language; labels are native names")
    void spellingsAndLabels() {
        assertThat(ContentTranslationLocales.normalizeOrNull("PT-br")).isEqualTo("pt");
        assertThat(ContentTranslationLocales.normalizeOrNull("hi_IN")).isEqualTo("hi");
        assertThat(ContentTranslationLocales.label("fr")).isEqualTo("Français");
        assertThat(ContentTranslationLocales.label("de")).isEqualTo("Deutsch");
        assertThat(ContentTranslationLocales.label("hi")).isEqualTo("हिन्दी");
    }

    @Test
    @DisplayName("anything else is not a translation language")
    void unknown() {
        assertThat(ContentTranslationLocales.normalizeOrNull(null)).isNull();
        assertThat(ContentTranslationLocales.normalizeOrNull(" ")).isNull();
        assertThat(ContentTranslationLocales.normalizeOrNull("xx")).isNull();
        assertThat(ContentTranslationLocales.isSupported("xx")).isFalse();
        assertThat(ContentTranslationLocales.label("xx")).isEqualTo("xx");
    }
}
