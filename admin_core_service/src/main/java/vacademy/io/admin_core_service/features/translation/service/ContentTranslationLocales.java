package vacademy.io.admin_core_service.features.translation.service;

import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.institute.service.InstituteReportLanguageService;
import vacademy.io.common.core.i18n.LocaleRegistry;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Languages course content may be translated into: every language the platform
 * supports anywhere, built from the existing lists rather than kept by hand —
 * the UI locales ({@link LocaleRegistry#SUPPORTED}) and the report languages
 * ({@link InstituteReportLanguageService#LANGUAGES}). A language added to either
 * list becomes a translation language with no change here.
 *
 * <p>A language that is not a UI locale is "translation-only": {@link LocaleRegistry}
 * does not know it, so the slide delivery queries, which swap content for the request
 * locale, never serve it in place of the original. It is shown next to the original,
 * by the side-by-side quiz translation.
 */
public final class ContentTranslationLocales {

    /** Every content translation language, in display order: UI locales first, then the others. */
    public static final List<String> ALL;

    /** The content translation languages that are not UI locales. */
    public static final Set<String> TRANSLATION_ONLY;

    /**
     * Native names for languages LocaleRegistry has no label for. Optional: a language
     * missing here is shown by its English name from the report language list.
     */
    private static final Map<String, String> NATIVE_NAMES = Map.of(
            "sa", "संस्कृतम्",
            "ne", "नेपाली",
            "de", "Deutsch",
            "pt", "Português",
            "it", "Italiano",
            "id", "Bahasa Indonesia",
            "tr", "Türkçe",
            "ru", "Русский",
            "kk", "Қазақша");

    static {
        Set<String> all = new LinkedHashSet<>(LocaleRegistry.SUPPORTED);
        all.addAll(InstituteReportLanguageService.LANGUAGES.keySet());
        ALL = List.copyOf(all);
        Set<String> only = new LinkedHashSet<>(all);
        LocaleRegistry.SUPPORTED.forEach(only::remove);
        TRANSLATION_ONLY = Collections.unmodifiableSet(only);
    }

    private ContentTranslationLocales() {
    }

    /**
     * The canonical code of a content translation language ("pt-BR" gives "pt",
     * "hi_IN" gives "hi"), or null when the tag is not one.
     */
    public static String normalizeOrNull(String tag) {
        if (!StringUtils.hasText(tag)) {
            return null;
        }
        String cleaned = tag.trim().toLowerCase(Locale.ROOT).replace('_', '-');
        if (ALL.contains(cleaned)) {
            return cleaned;
        }
        int dash = cleaned.indexOf('-');
        String primary = dash > 0 ? cleaned.substring(0, dash) : cleaned;
        return ALL.contains(primary) ? primary : null;
    }

    public static boolean isSupported(String tag) {
        return normalizeOrNull(tag) != null;
    }

    /** True for a language kept only as a translation (never a UI locale). */
    public static boolean isTranslationOnly(String tag) {
        String normalized = normalizeOrNull(tag);
        return normalized != null && TRANSLATION_ONLY.contains(normalized);
    }

    /** Native name ("Français", "Deutsch"); its English name, or the tag itself, when there is none. */
    public static String label(String tag) {
        String normalized = normalizeOrNull(tag);
        if (normalized == null) {
            return tag;
        }
        String uiLabel = LocaleRegistry.NATIVE_LABELS.get(normalized);
        if (uiLabel != null) {
            return uiLabel;
        }
        String nativeName = NATIVE_NAMES.get(normalized);
        if (nativeName != null) {
            return nativeName;
        }
        return InstituteReportLanguageService.LANGUAGES.getOrDefault(normalized, normalized);
    }
}
