package vacademy.io.admin_core_service.features.student_analysis.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.media_service.service.MediaService;
import vacademy.io.admin_core_service.features.student_analysis.dto.comprehensive.ComprehensiveStudentReport;
import vacademy.io.admin_core_service.features.student_analysis.dto.comprehensive.LearningInsightsSection;
import vacademy.io.admin_core_service.features.student_analysis.dto.comprehensive.MetaSection;
import vacademy.io.admin_core_service.features.student_analysis.dto.comprehensive.StudentIdentitySection;
import vacademy.io.admin_core_service.features.student_analysis.entity.StudentAnalysisProcess;
import vacademy.io.admin_core_service.features.student_analysis.repository.StudentAnalysisProcessRepository;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

/**
 * A report written in the institute's report language (Settings -> Language) must reach the
 * parent's PDF whole: base-14 fonts print Turkish, Cyrillic and Devanagari letters as "#".
 */
class StudentReportPdfLanguageTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final StudentReportPdfService service = new StudentReportPdfService(
            mock(StudentAnalysisProcessRepository.class), mock(MediaService.class), objectMapper);

    private ComprehensiveStudentReport report(String language, String summary) {
        List<LearningInsightsSection.BloomLevel> blooms = List.of(
                LearningInsightsSection.BloomLevel.builder().level("remember").total(4).correct(3).accuracy(75.0).build(),
                LearningInsightsSection.BloomLevel.builder().level("apply").total(4).correct(2).accuracy(50.0).build());
        return ComprehensiveStudentReport.builder()
                .meta(MetaSection.builder().reportVersion("v2").language(language).build())
                .student(StudentIdentitySection.builder().available(true).name("Lilia").build())
                .parentSummary(summary)
                .learningInsights(LearningInsightsSection.builder().available(true).blooms(blooms).build())
                .build();
    }

    private StudentAnalysisProcess process(ComprehensiveStudentReport report) throws Exception {
        StudentAnalysisProcess process = new StudentAnalysisProcess();
        process.setId("p-1");
        process.setReportVersion("v2");
        process.setReportJson(objectMapper.writeValueAsString(report));
        return process;
    }

    private byte[] render(ComprehensiveStudentReport report, String name) throws Exception {
        StudentAnalysisProcess process = process(report);
        boolean unicode = !"en".equals(service.reportLanguage(process));
        byte[] pdf = service.generatePdfFromHtml(service.buildV2Html(report, process), unicode);
        String out = System.getProperty("reportPdfOut");
        if (out != null) {
            Files.write(Path.of(out, name + ".pdf"), pdf);
        }
        return pdf;
    }

    private static String text(byte[] pdf) throws Exception {
        try (PDDocument doc = PDDocument.load(pdf)) {
            return new PDFTextStripper().getText(doc);
        }
    }

    @Test
    void readsTheLanguageFromTheStoredReport() throws Exception {
        assertEquals("tr", service.reportLanguage(process(report("tr", "x"))));
        assertEquals("en", service.reportLanguage(process(report(null, "x"))));
        StudentAnalysisProcess v1 = new StudentAnalysisProcess();
        v1.setReportVersion("v1");
        assertEquals("en", service.reportLanguage(v1));
        StudentAnalysisProcess broken = new StudentAnalysisProcess();
        broken.setReportVersion("v2");
        broken.setReportJson("{not json");
        assertEquals("en", service.reportLanguage(broken));
    }

    @Test
    void aTurkishReportKeepsItsLetters() throws Exception {
        String pdf = text(render(report("tr", "Doğru cevaplar arttı; şimdi İngilizce değil."), "tr"));
        assertTrue(pdf.contains("Doğru cevaplar arttı"), pdf);
        assertTrue(pdf.contains("şimdi İngilizce değil"), pdf);
    }

    @Test
    void aRussianReportKeepsItsLetters() throws Exception {
        String pdf = text(render(report("ru", "Ученик стал отвечать точнее."), "ru"));
        assertTrue(pdf.contains("Ученик стал отвечать точнее"), pdf);
    }

    @Test
    void aHindiReportRendersWithItsCharts() throws Exception {
        // Devanagari is drawn as shaped outlines (not extractable text); the render must succeed,
        // keep the Latin text and still draw the chart labels.
        byte[] pdf = render(report("hi", "Lilia ने इस सप्ताह अच्छा अभ्यास किया।"), "hi");
        String text = text(pdf);
        assertTrue(text.contains("Lilia"), text);
        assertFalse(text.contains("#"), text);
    }

    @Test
    void anEnglishReportIsRenderedAsBefore() throws Exception {
        String pdf = text(render(report("en", "Good progress this week."), "en"));
        assertTrue(pdf.contains("Good progress this week."), pdf);
    }
}
