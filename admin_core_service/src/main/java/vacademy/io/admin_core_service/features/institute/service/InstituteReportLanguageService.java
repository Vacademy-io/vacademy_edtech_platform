package vacademy.io.admin_core_service.features.institute.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import vacademy.io.admin_core_service.features.institute.dto.settings.InstituteSettingDto;
import vacademy.io.admin_core_service.features.institute.dto.settings.SettingDto;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.common.institute.entity.Institute;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * The language an institute's AI-written reports and feedback are written in (Settings ->
 * Language -> "Reports & AI feedback language", saved as LANGUAGE_SETTING.report_language).
 * Not set = English, as before the setting existed.
 *
 * <p>Only the words the model writes change. JSON keys and the fixed values a format lists
 * (HIGH/MEDIUM/LOW, Expert/Proficient/...) stay in English, because the apps read them.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class InstituteReportLanguageService {

    public static final String DEFAULT_CODE = "en";

    /** Code -> the English name the model is told to write in. Same list as the admin FE picker. */
    public static final Map<String, String> LANGUAGES = languages();

    private final InstituteRepository instituteRepository;
    private final ObjectMapper objectMapper;

    /** The institute's report language code, or "en" when unset, unknown or unreadable. */
    public String getCode(String instituteId) {
        if (instituteId == null || instituteId.isBlank()) return DEFAULT_CODE;
        try {
            Institute institute = instituteRepository.findById(instituteId).orElse(null);
            if (institute == null || institute.getSetting() == null) return DEFAULT_CODE;
            InstituteSettingDto settingDto = objectMapper.readValue(institute.getSetting(), InstituteSettingDto.class);
            Map<String, SettingDto> settings = settingDto.getSetting();
            if (settings == null) return DEFAULT_CODE;
            SettingDto language = settings.get("LANGUAGE_SETTING");
            if (language == null || !(language.getData() instanceof Map<?, ?> data)) return DEFAULT_CODE;
            return normalize(data.get("report_language"));
        } catch (Exception e) {
            log.warn("[report-language] falling back to English for institute {}: {}", instituteId, e.getMessage());
            return DEFAULT_CODE;
        }
    }

    /** A listed code ("fr", "FR", "tr-TR" -> "tr"), or "en" for anything else. */
    public static String normalize(Object value) {
        if (value == null) return DEFAULT_CODE;
        String code = value.toString().trim().toLowerCase(Locale.ROOT).replace('_', '-');
        if (LANGUAGES.containsKey(code)) return code;
        String head = code.split("-")[0];
        return LANGUAGES.containsKey(head) ? head : DEFAULT_CODE;
    }

    public static boolean isEnglish(String code) {
        return DEFAULT_CODE.equals(normalize(code));
    }

    /**
     * The OUTPUT LANGUAGE rule appended to a JSON-returning report prompt, or "" for English
     * so an English institute's prompt stays exactly as it was.
     */
    public static String promptRule(String code) {
        String normalized = normalize(code);
        if (DEFAULT_CODE.equals(normalized)) return "";
        String name = LANGUAGES.get(normalized);
        return "\n\nOUTPUT LANGUAGE: this institute reads its reports in " + name + ". Write every "
                + "human-readable text value in " + name + ", in its own script, never in English: summaries, "
                + "paragraphs, sentences, list items, insights, recommendations, suggestions, explanations, "
                + "flashcards, and Markdown text and headers. Keep every JSON key, and every fixed value the "
                + "format above lists (such as HIGH, MEDIUM, LOW or Expert, Proficient, Developing, Beginner), "
                + "exactly as written in English. Names of people, courses, subjects and chapters, and words "
                + "quoted from a question or an answer, stay exactly as they appear in the data.\n";
    }

    private static Map<String, String> languages() {
        // Only languages every output can show: the web report, the report PDF (DejaVu Sans for
        // Latin and Cyrillic, shaped Devanagari - StudentReportPdfService) and the checked copy.
        // Other Indian scripts, Arabic/Urdu and CJK need PDF fonts and shaping first.
        Map<String, String> m = new LinkedHashMap<>();
        m.put("en", "English");
        m.put("hi", "Hindi");
        m.put("sa", "Sanskrit");
        m.put("mr", "Marathi");
        m.put("ne", "Nepali");
        m.put("fr", "French");
        m.put("es", "Spanish");
        m.put("de", "German");
        m.put("pt", "Portuguese");
        m.put("it", "Italian");
        m.put("id", "Indonesian");
        m.put("tr", "Turkish");
        m.put("ru", "Russian");
        m.put("kk", "Kazakh");
        return Collections.unmodifiableMap(m);
    }
}
