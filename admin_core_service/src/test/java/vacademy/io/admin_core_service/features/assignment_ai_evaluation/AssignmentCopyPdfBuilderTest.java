package vacademy.io.admin_core_service.features.assignment_ai_evaluation;

import com.sun.net.httpserver.HttpServer;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.assignment_ai_evaluation.service.AssignmentCopyPdfBuilder;
import vacademy.io.admin_core_service.features.assignment_ai_evaluation.service.AssignmentCopyPdfBuilder.SourceFile;
import vacademy.io.admin_core_service.features.learner_tracking.dto.AssignmentQuestionAnswerDTO;
import vacademy.io.common.exceptions.VacademyException;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class AssignmentCopyPdfBuilderTest {

    @Test
    void singlePdfIsUsedAsItIs() {
        assertTrue(AssignmentCopyPdfBuilder.isSinglePdf(List.of(new SourceFile("a.pdf", "application/pdf", "u"))));
        assertTrue(AssignmentCopyPdfBuilder.isSinglePdf(List.of(new SourceFile("a.PDF", null, "u"))));
        assertFalse(AssignmentCopyPdfBuilder.isSinglePdf(List.of(new SourceFile("a.jpg", "image/jpeg", "u"))));
        assertFalse(AssignmentCopyPdfBuilder.isSinglePdf(List.of(
                new SourceFile("a.pdf", "application/pdf", "u"), new SourceFile("b.pdf", "application/pdf", "u"))));
    }

    @Test
    void unsupportedFilesAreRefusedBeforeAnyDownload() {
        AssignmentCopyPdfBuilder builder = new AssignmentCopyPdfBuilder();
        VacademyException e = assertThrows(VacademyException.class, () -> builder.build(List.of(
                new SourceFile("page.jpg", "image/jpeg", "http://unreachable.invalid/a"),
                new SourceFile("essay.docx", "application/vnd.openxmlformats", "http://unreachable.invalid/b"))));
        assertTrue(e.getMessage().contains("essay.docx"));
    }

    @Test
    void emptyUploadIsRefused() {
        assertThrows(VacademyException.class, () -> new AssignmentCopyPdfBuilder().build(List.of()));
    }

    @Test
    void typedAnswersBecomeReadablePagesWithTurkishAndFrenchLetters() throws Exception {
        AssignmentQuestionAnswerDTO essay = new AssignmentQuestionAnswerDTO();
        essay.setQuestionText("Décrivez votre ville.");
        essay.setAnswerText("Ağaçlı bir şehir, très calme.\n" + "mot ".repeat(1500).trim());
        AssignmentQuestionAnswerDTO choice = new AssignmentQuestionAnswerDTO();
        choice.setQuestionText("Le passé composé de aller ?");
        choice.setSelectedOptionTexts(List.of("je suis allé"));

        byte[] pdf = new AssignmentCopyPdfBuilder().build(List.of(), List.of(essay, choice));

        try (PDDocument doc = PDDocument.load(pdf)) {
            assertTrue(doc.getNumberOfPages() >= 2, "a long answer runs over pages");
            String text = new PDFTextStripper().getText(doc);
            assertTrue(text.contains("Answers typed on screen"));
            assertTrue(text.contains("1. Décrivez votre ville."));
            assertTrue(text.contains("Answer: Ağaçlı bir şehir, très calme."), text.substring(0, 200));
            assertTrue(text.contains("2. Le passé composé de aller ?"));
            assertTrue(text.contains("Answer: je suis allé"));
        }
    }

    @Test
    void aLongAnswerWithNoSpacesIsCutQuickly() throws Exception {
        AssignmentQuestionAnswerDTO answer = new AssignmentQuestionAnswerDTO();
        answer.setQuestionText("Q");
        answer.setAnswerText("x".repeat(20_000) + "\uD83D\uDE00");

        long started = System.nanoTime();
        byte[] pdf = new AssignmentCopyPdfBuilder().build(List.of(), List.of(answer));
        long millis = (System.nanoTime() - started) / 1_000_000;

        assertTrue(millis < 5_000, "took " + millis + " ms");
        try (PDDocument doc = PDDocument.load(pdf)) {
            String text = new PDFTextStripper().getText(doc).replaceAll("\\s", "");
            assertEquals(20_000, text.chars().filter(c -> c == 'x').count(), "no letter is lost at a cut");
        }
    }

    @Test
    void scriptsThatNeedJoiningAreNotPutOnTheCopy() {
        assertTrue(AssignmentCopyPdfBuilder.typedAnswersFitTheCopy(List.of(
                typed("Ağaçlı bir şehir, très calme"), typed("Привет, мир"), typed("x² + 3 = 7 ✓"))));
        assertFalse(AssignmentCopyPdfBuilder.typedAnswersFitTheCopy(List.of(typed("मेरा नाम राम है"))));
        assertFalse(AssignmentCopyPdfBuilder.typedAnswersFitTheCopy(List.of(typed("مرحبا"))));
        AssignmentQuestionAnswerDTO option = new AssignmentQuestionAnswerDTO();
        option.setSelectedOptionTexts(List.of("सही"));
        assertFalse(AssignmentCopyPdfBuilder.typedAnswersFitTheCopy(List.of(option)));
    }

    private static AssignmentQuestionAnswerDTO typed(String text) {
        AssignmentQuestionAnswerDTO answer = new AssignmentQuestionAnswerDTO();
        answer.setAnswerText(text);
        return answer;
    }

    @Test
    void photosAndPdfsAreMergedInUploadOrder() throws Exception {
        byte[] twoPagePdf;
        try (PDDocument doc = new PDDocument()) {
            doc.addPage(new PDPage());
            doc.addPage(new PDPage());
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            doc.save(out);
            twoPagePdf = out.toByteArray();
        }
        Map<String, byte[]> served = Map.of(
                "/a.jpg", image("jpg", 400, 800),
                "/b.pdf", twoPagePdf,
                "/c.png", image("png", 800, 400));
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            byte[] body = served.get(exchange.getRequestURI().getPath());
            exchange.sendResponseHeaders(body == null ? 404 : 200, body == null ? -1 : body.length);
            if (body != null) {
                exchange.getResponseBody().write(body);
            }
            exchange.close();
        });
        server.start();
        try {
            String base = "http://127.0.0.1:" + server.getAddress().getPort();
            byte[] merged = new AssignmentCopyPdfBuilder().build(List.of(
                    new SourceFile("a.jpg", "image/jpeg", base + "/a.jpg"),
                    new SourceFile("b.pdf", "application/pdf", base + "/b.pdf"),
                    new SourceFile("c.png", "image/png", base + "/c.png")));
            try (PDDocument doc = PDDocument.load(merged)) {
                assertEquals(4, doc.getNumberOfPages());
                // Photos sit on A4-wide pages that keep their aspect ratio.
                assertEquals(2.0, doc.getPage(0).getMediaBox().getHeight() / doc.getPage(0).getMediaBox().getWidth(), 0.01);
                assertEquals(0.5, doc.getPage(3).getMediaBox().getHeight() / doc.getPage(3).getMediaBox().getWidth(), 0.01);
            }
        } finally {
            server.stop(0);
        }
    }

    private static byte[] image(String format, int width, int height) throws IOException {
        BufferedImage img = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, format, out);
        return out.toByteArray();
    }
}
