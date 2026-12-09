package vacademy.io.admin_core_service.features.invoice.util;

import com.openhtmltopdf.pdfboxout.PdfRendererBuilder;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.junit.jupiter.api.Test;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PdfDevanagariTextTest {

    @Test
    void documentsWithoutDevanagariAreReturnedUntouched() {
        String html = "<html><body><p>Invoice for a course</p></body></html>";

        assertSame(html, PdfDevanagariText.apply(html, new PdfRendererBuilder()));
    }

    @Test
    void devanagariWordsAreDrawnInTheSurroundingColour() throws Exception {
        PdfRendererBuilder builder = new PdfRendererBuilder();
        String html = PdfDevanagariText.apply(
                "<html><head><style>p{color:#ff0000;font-size:40px}</style></head>"
                        + "<body><p>विज्ञान शिक्षा</p></body></html>",
                builder);
        assertTrue(html.contains(PdfDevanagariText.ATTRIBUTE + "=\"विज्ञान\""));
        assertTrue(html.contains(PdfDevanagariText.ATTRIBUTE + "=\"शिक्षा\""));

        ByteArrayOutputStream pdf = new ByteArrayOutputStream();
        builder.useFastMode();
        builder.withHtmlContent(html, "file:///");
        builder.toStream(pdf);
        builder.run();

        try (PDDocument document = PDDocument.load(pdf.toByteArray())) {
            BufferedImage page = new PDFRenderer(document).renderImage(0);
            int[] ink = redInkBounds(page);
            assertTrue(ink != null, "the shaped words should be painted in the CSS colour");
            // Two short words at 40px (30pt) on a 72 dpi page: about one line, not a poster.
            assertTrue(ink[2] - ink[0] > 60 && ink[2] - ink[0] < 300, "width " + (ink[2] - ink[0]));
            assertTrue(ink[3] - ink[1] > 15 && ink[3] - ink[1] < 50, "height " + (ink[3] - ink[1]));
        }
    }

    @Test
    void textInStylesIsLeftAlone() {
        String html = PdfDevanagariText.apply(
                "<html><head><style>/* हिन्दी */</style></head><body><p>x</p></body></html>",
                new PdfRendererBuilder());

        assertFalse(html.contains(PdfDevanagariText.ATTRIBUTE));
    }

    /** {minX, minY, maxX, maxY} of the red pixels, or null when there are none. */
    private static int[] redInkBounds(BufferedImage image) {
        int[] box = null;
        for (int x = 0; x < image.getWidth(); x++) {
            for (int y = 0; y < image.getHeight(); y++) {
                int rgb = image.getRGB(x, y);
                if (((rgb >> 16) & 0xff) > 200 && ((rgb >> 8) & 0xff) < 60 && (rgb & 0xff) < 60) {
                    if (box == null) {
                        box = new int[] { x, y, x, y };
                    }
                    box[0] = Math.min(box[0], x);
                    box[1] = Math.min(box[1], y);
                    box[2] = Math.max(box[2], x);
                    box[3] = Math.max(box[3], y);
                }
            }
        }
        return box;
    }
}
