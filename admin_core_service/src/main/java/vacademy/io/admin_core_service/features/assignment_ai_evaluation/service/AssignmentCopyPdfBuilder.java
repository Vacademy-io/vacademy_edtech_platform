package vacademy.io.admin_core_service.features.assignment_ai_evaluation.service;

import org.apache.pdfbox.io.MemoryUsageSetting;
import org.apache.pdfbox.multipdf.PDFMergerUtility;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.springframework.stereotype.Component;
import vacademy.io.admin_core_service.features.learner_tracking.dto.AssignmentQuestionAnswerDTO;
import vacademy.io.common.exceptions.VacademyException;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Turns a learner's assignment upload - any mix of PDFs and photos - into the single
 * PDF the copy-check grader reads. Photos become one A4-wide page each, in upload order.
 */
@Component
public class AssignmentCopyPdfBuilder {

    /** ai_service refuses copies above 60 MB; stop well before downloading that much. */
    static final long MAX_TOTAL_BYTES = 50L * 1024 * 1024;

    public record SourceFile(String name, String fileType, String url) {
    }

    enum Kind { PDF, IMAGE, UNSUPPORTED }

    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    public byte[] build(List<SourceFile> files) {
        return build(files, List.of());
    }

    /**
     * The uploads followed by the answers the learner typed on screen, one block per question,
     * so the grader reads the whole submission. Either part may be empty, not both.
     */
    public byte[] build(List<SourceFile> files, List<AssignmentQuestionAnswerDTO> typed) {
        files = files == null ? List.of() : files;
        typed = typed == null ? List.of() : typed;
        if (files.isEmpty() && typed.isEmpty()) {
            throw new VacademyException("This submission has no uploaded files to evaluate");
        }
        for (SourceFile file : files) {
            if (kindOf(file) == Kind.UNSUPPORTED) {
                throw new VacademyException("The AI Evaluator reads PDF and image (JPG, PNG) uploads only - \""
                        + file.name() + "\" cannot be checked");
            }
        }
        long total = 0;
        try (PDDocument out = new PDDocument(MemoryUsageSetting.setupTempFileOnly())) {
            PDFMergerUtility merger = new PDFMergerUtility();
            for (SourceFile file : files) {
                byte[] bytes = download(file, MAX_TOTAL_BYTES - total);
                total += bytes.length;
                if (kindOf(file) == Kind.PDF) {
                    try (PDDocument part = PDDocument.load(bytes)) {
                        merger.appendDocument(out, part);
                    }
                } else {
                    addImagePage(out, bytes, file.name());
                }
            }
            if (!typed.isEmpty()) {
                addTypedAnswerPages(out, typed);
            }
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            out.save(buffer);
            return buffer.toByteArray();
        } catch (IOException e) {
            throw new VacademyException("Could not read the submitted files: " + e.getMessage());
        }
    }

    static Kind kindOf(SourceFile file) {
        String type = file.fileType() == null ? "" : file.fileType().toLowerCase(Locale.ROOT);
        String name = file.name() == null ? "" : file.name().toLowerCase(Locale.ROOT);
        if (type.contains("pdf") || name.endsWith(".pdf")) {
            return Kind.PDF;
        }
        if (type.contains("jpeg") || type.contains("jpg") || type.contains("png")
                || name.endsWith(".jpg") || name.endsWith(".jpeg") || name.endsWith(".png")) {
            return Kind.IMAGE;
        }
        return Kind.UNSUPPORTED;
    }

    /** True when the upload is already one PDF and can be graded as it is. */
    public static boolean isSinglePdf(List<SourceFile> files) {
        return files != null && files.size() == 1 && kindOf(files.get(0)) == Kind.PDF;
    }

    private static void addImagePage(PDDocument doc, byte[] bytes, String name) throws IOException {
        PDImageXObject image = PDImageXObject.createFromByteArray(doc, bytes, name);
        // Page as wide as A4, as tall as the photo's aspect needs: the pixels stay as
        // they are, only the page they sit on is scaled.
        float width = PDRectangle.A4.getWidth();
        float height = width * image.getHeight() / Math.max(1, image.getWidth());
        PDPage page = new PDPage(new PDRectangle(width, height));
        doc.addPage(page);
        try (PDPageContentStream content = new PDPageContentStream(doc, page)) {
            content.drawImage(image, 0, 0, width, height);
        }
    }

    static final float TEXT_MARGIN = 50f;
    static final float TEXT_SIZE = 11f;
    static final float TEXT_LEADING = 16f;

    /**
     * Scripts the copy's typed-answer pages draw faithfully: their letters need no joining or
     * reordering, which PDFBox does not do. Hindi (Devanagari and the other Indic scripts),
     * Arabic, Hebrew and the like would reach the grader garbled, so such answers are not put
     * on the copy (see {@link #typedAnswersFitTheCopy}).
     */
    private static final java.util.Set<Character.UnicodeScript> DRAWN_SCRIPTS = java.util.EnumSet.of(
            Character.UnicodeScript.COMMON, Character.UnicodeScript.INHERITED, Character.UnicodeScript.LATIN,
            Character.UnicodeScript.GREEK, Character.UnicodeScript.CYRILLIC, Character.UnicodeScript.ARMENIAN,
            Character.UnicodeScript.GEORGIAN);

    /** True when every typed answer (and chosen option) is in a script the copy pages draw well. */
    public static boolean typedAnswersFitTheCopy(List<AssignmentQuestionAnswerDTO> answers) {
        if (answers == null) {
            return true;
        }
        for (AssignmentQuestionAnswerDTO answer : answers) {
            if (!drawable(answer.getAnswerText())) {
                return false;
            }
            if (answer.getSelectedOptionTexts() != null) {
                for (String option : answer.getSelectedOptionTexts()) {
                    if (!drawable(option)) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    static boolean drawable(String text) {
        return text == null || text.codePoints().allMatch(cp -> DRAWN_SCRIPTS.contains(Character.UnicodeScript.of(cp)));
    }

    /** Typed answers as plain A4 text pages, in a font that has Turkish, French and other Latin letters. */
    static void addTypedAnswerPages(PDDocument doc, List<AssignmentQuestionAnswerDTO> answers) throws IOException {
        PDType0Font font;
        try (InputStream in = AssignmentCopyPdfBuilder.class.getResourceAsStream("/fonts/DejaVuSans.ttf")) {
            if (in == null) {
                throw new IOException("the typed-answer font is missing");
            }
            font = PDType0Font.load(doc, in);
        }
        Measure measure = new Measure(font);
        float width = PDRectangle.A4.getWidth() - 2 * TEXT_MARGIN;
        List<String> lines = new ArrayList<>();
        lines.add("Answers typed on screen");
        lines.add("");
        int number = 1;
        for (AssignmentQuestionAnswerDTO answer : answers) {
            String question = nullToEmpty(answer.getQuestionText());
            // The grader has the question text from the request; a label it cannot draw is replaced.
            String label = drawable(question) ? question : "Question " + number;
            measure.wrap(number++ + ". " + label, width, lines);
            String text = answer.getAnswerText() != null
                    ? answer.getAnswerText()
                    : String.join(", ", answer.getSelectedOptionTexts() == null ? List.of() : answer.getSelectedOptionTexts());
            boolean first = true;
            for (String paragraph : text.split("\\R", -1)) {
                measure.wrap((first ? "Answer: " : "") + paragraph, width, lines);
                first = false;
            }
            lines.add("");
        }

        int perPage = (int) ((PDRectangle.A4.getHeight() - 2 * TEXT_MARGIN) / TEXT_LEADING);
        for (int start = 0; start < lines.size(); start += perPage) {
            PDPage page = new PDPage(PDRectangle.A4);
            doc.addPage(page);
            try (PDPageContentStream content = new PDPageContentStream(doc, page)) {
                content.beginText();
                content.setFont(font, TEXT_SIZE);
                content.newLineAtOffset(TEXT_MARGIN, PDRectangle.A4.getHeight() - TEXT_MARGIN);
                for (String line : lines.subList(start, Math.min(lines.size(), start + perPage))) {
                    content.showText(line);
                    content.newLineAtOffset(0, -TEXT_LEADING);
                }
                content.endText();
            }
        }
    }

    /**
     * Character widths and encodability of the font, each looked up once, so wrapping a long
     * answer costs one pass over its letters.
     */
    static final class Measure {
        private final PDType0Font font;
        private final Map<Integer, Float> widths = new HashMap<>();

        Measure(PDType0Font font) {
            this.font = font;
        }

        /** Width of one code point at the text size, or -1 when the font cannot draw it. */
        float width(int codePoint) {
            return widths.computeIfAbsent(codePoint, cp -> {
                try {
                    return font.getStringWidth(new String(Character.toChars(cp))) / 1000f * TEXT_SIZE;
                } catch (Exception e) {
                    return -1f;
                }
            });
        }

        /** Tabs and control characters become spaces; a letter the font lacks becomes "?". */
        String printable(String text) {
            StringBuilder out = new StringBuilder(text.length());
            text.codePoints().forEach(cp -> {
                if (Character.isISOControl(cp) || Character.isWhitespace(cp)) {
                    out.append(' ');
                } else if (width(cp) < 0) {
                    out.append('?');
                } else {
                    out.appendCodePoint(cp);
                }
            });
            return out.toString();
        }

        float width(String text) {
            float total = 0;
            for (int i = 0; i < text.length(); ) {
                int cp = text.codePointAt(i);
                total += Math.max(0, width(cp));
                i += Character.charCount(cp);
            }
            return total;
        }

        /** Splits a paragraph into lines that fit the width; a word longer than a line is cut. */
        void wrap(String paragraph, float maxWidth, List<String> out) {
            String text = printable(paragraph);
            if (text.isBlank()) {
                out.add("");
                return;
            }
            float space = width(' ');
            StringBuilder line = new StringBuilder();
            float lineWidth = 0;
            for (String word : text.split(" ")) {
                float wordWidth = width(word);
                if (line.isEmpty() && wordWidth <= maxWidth) {
                    line.append(word);
                    lineWidth = wordWidth;
                    continue;
                }
                if (!line.isEmpty() && lineWidth + space + wordWidth <= maxWidth) {
                    line.append(' ').append(word);
                    lineWidth += space + wordWidth;
                    continue;
                }
                if (!line.isEmpty()) {
                    out.add(line.toString());
                    line.setLength(0);
                    lineWidth = 0;
                }
                if (wordWidth <= maxWidth) {
                    line.append(word);
                    lineWidth = wordWidth;
                    continue;
                }
                // A word wider than a line: cut it letter by letter, never inside a surrogate pair.
                for (int i = 0; i < word.length(); ) {
                    int cp = word.codePointAt(i);
                    float w = Math.max(0, width(cp));
                    if (!line.isEmpty() && lineWidth + w > maxWidth) {
                        out.add(line.toString());
                        line.setLength(0);
                        lineWidth = 0;
                    }
                    line.appendCodePoint(cp);
                    lineWidth += w;
                    i += Character.charCount(cp);
                }
            }
            if (!line.isEmpty()) {
                out.add(line.toString());
            }
        }
    }

    private static String nullToEmpty(String text) {
        return text == null ? "" : text;
    }

    private byte[] download(SourceFile file, long budget) throws IOException {
        if (file.url() == null || file.url().isBlank()) {
            throw new VacademyException("Could not get a link to \"" + file.name() + "\"");
        }
        HttpRequest request = HttpRequest.newBuilder(URI.create(file.url()))
                .timeout(Duration.ofSeconds(60))
                .GET()
                .build();
        try {
            HttpResponse<InputStream> response = httpClient.send(request, HttpResponse.BodyHandlers.ofInputStream());
            if (response.statusCode() / 100 != 2) {
                throw new VacademyException("Could not download \"" + file.name() + "\" (HTTP " + response.statusCode() + ")");
            }
            try (InputStream in = response.body()) {
                ByteArrayOutputStream buffer = new ByteArrayOutputStream();
                byte[] chunk = new byte[64 * 1024];
                long read = 0;
                int n;
                while ((n = in.read(chunk)) != -1) {
                    read += n;
                    if (read > budget) {
                        throw new VacademyException("The submitted files are larger than 50 MB together - too big for the AI Evaluator");
                    }
                    buffer.write(chunk, 0, n);
                }
                return buffer.toByteArray();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("download interrupted", e);
        }
    }
}
