package vacademy.io.admin_core_service.features.invoice.util;

import com.itextpdf.styledxmlparser.jsoup.Jsoup;
import com.itextpdf.styledxmlparser.jsoup.nodes.Document;
import com.itextpdf.styledxmlparser.jsoup.nodes.Element;
import com.itextpdf.styledxmlparser.jsoup.nodes.Entities;
import com.itextpdf.styledxmlparser.jsoup.nodes.Node;
import com.itextpdf.styledxmlparser.jsoup.nodes.TextNode;
import com.openhtmltopdf.css.constants.CSSName;
import com.openhtmltopdf.css.constants.IdentValue;
import com.openhtmltopdf.css.parser.FSColor;
import com.openhtmltopdf.css.parser.FSRGBColor;
import com.openhtmltopdf.css.sheet.FontFaceRule;
import com.openhtmltopdf.css.style.CssContext;
import com.openhtmltopdf.extend.OutputDevice;
import com.openhtmltopdf.extend.SVGDrawer;
import com.openhtmltopdf.extend.UserAgentCallback;
import com.openhtmltopdf.layout.SharedContext;
import com.openhtmltopdf.outputdevice.helper.BaseRendererBuilder;
import com.openhtmltopdf.pdfboxout.PdfRendererBuilder;
import com.openhtmltopdf.render.Box;
import com.openhtmltopdf.render.RenderingContext;
import lombok.extern.slf4j.Slf4j;

import java.awt.Color;
import java.awt.Font;
import java.awt.FontFormatException;
import java.awt.RenderingHints;
import java.awt.font.FontRenderContext;
import java.awt.font.GlyphVector;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Hindi / Marathi (Devanagari) text for openhtmltopdf.
 *
 * <p>The PDF renderer places one glyph per character, so even with a Devanagari font the vowel
 * sign of "वि" lands on the wrong side and conjuncts such as "ज्ञ" fall apart. java.awt does
 * shape the script, so each Devanagari word is swapped for a placeholder element and drawn as
 * the shaped outline, in the colour, size and weight the surrounding CSS gives it. The words
 * stay separate elements, so lines still wrap between them. The outlines are vector shapes:
 * sharp at any zoom, but not selectable as text.
 *
 * <p>A document without Devanagari is returned untouched and renders exactly as before. Any
 * failure also leaves the document as it was, so an invoice is never lost over this.
 */
@Slf4j
public final class PdfDevanagariText {

    static final String ATTRIBUTE = "data-shaped-text";

    // The Devanagari block plus the joiners that steer how a conjunct is formed.
    private static final Pattern RUN = Pattern.compile("[\\u0900-\\u097F\\u200C\\u200D]+");
    private static final Pattern DEVANAGARI = Pattern.compile("[\\u0900-\\u097F]");
    private static final FontRenderContext FRC = new FontRenderContext(null, true, true);

    private PdfDevanagariText() {
    }

    /**
     * Prepares {@code html} and registers the drawer on {@code builder}. Returns the HTML to
     * render, which is the input itself when there is nothing to shape.
     */
    public static String apply(String html, PdfRendererBuilder builder) {
        return apply(html, builder, null);
    }

    /**
     * As {@link #apply(String, PdfRendererBuilder)}, for a document that also has its own inline
     * SVG (charts): every svg that is not a shaped word is handed to {@code fallback}, the drawer
     * the document already used. A null fallback leaves those blank, as for an invoice.
     */
    public static String apply(String html, PdfRendererBuilder builder, SVGDrawer fallback) {
        if (html == null || !DEVANAGARI.matcher(html).find()) {
            return html;
        }
        try {
            Fonts fonts = Fonts.load();
            String marked = mark(html, fonts);
            builder.useSVGDrawer(new Drawer(fonts, fallback));
            return marked;
        } catch (Throwable t) { // java.awt can fail with an Error on a host without font support
            log.warn("Could not prepare Devanagari text for the PDF, rendering it unshaped", t);
            return html;
        }
    }

    private static String mark(String html, Fonts fonts) {
        Document doc = Jsoup.parse(html);
        // XHTML for the renderer, and no re-indenting: that would add spaces inside a line.
        doc.outputSettings().syntax(Document.OutputSettings.Syntax.xml);
        doc.outputSettings().escapeMode(Entities.EscapeMode.xhtml);
        doc.outputSettings().prettyPrint(false);
        List<TextNode> targets = new ArrayList<>();
        collect(doc.body(), targets);

        float descent = fonts.regular.deriveFont(100f).getLineMetrics("क", FRC).getDescent() / 100f;
        String style = String.format(Locale.ROOT, "display:inline-block;vertical-align:-%.3fem", descent);

        for (TextNode node : targets) {
            String text = node.getWholeText();
            Matcher run = RUN.matcher(text);
            List<Node> parts = new ArrayList<>();
            int end = 0;
            while (run.find()) {
                if (run.start() > end) {
                    parts.add(new TextNode(text.substring(end, run.start())));
                }
                Element word = new Element("svg");
                word.attr(ATTRIBUTE, run.group());
                word.attr("style", style);
                parts.add(word);
                end = run.end();
            }
            if (end < text.length()) {
                parts.add(new TextNode(text.substring(end)));
            }
            for (Node part : parts) {
                node.before(part);
            }
            node.remove();
        }
        return doc.html();
    }

    private static void collect(Node node, List<TextNode> out) {
        if (node instanceof TextNode) {
            if (DEVANAGARI.matcher(((TextNode) node).getWholeText()).find()) {
                out.add((TextNode) node);
            }
            return;
        }
        if (node instanceof Element) {
            String tag = ((Element) node).tagName().toLowerCase(Locale.ROOT);
            if (tag.equals("style") || tag.equals("script") || tag.equals("svg")) {
                return;
            }
        }
        for (Node child : node.childNodes()) {
            collect(child, out);
        }
    }

    private record Fonts(Font regular, Font bold) {

        static Fonts load() throws Exception {
            return new Fonts(read("/fonts/NotoSansDevanagari-Regular.ttf"),
                    read("/fonts/NotoSansDevanagari-Bold.ttf"));
        }

        private static Font read(String path) throws Exception {
            try (InputStream in = PdfDevanagariText.class.getResourceAsStream(path)) {
                if (in == null) {
                    throw new IllegalStateException("Font not bundled: " + path);
                }
                return Font.createFont(Font.TRUETYPE_FONT, in);
            }
        }
    }

    /** openhtmltopdf's hook for replaced elements; it hands over the element's computed style. */
    private static final class Drawer implements SVGDrawer {

        private final Fonts fonts;
        /** The document's own svg drawer, for every svg that is not a shaped word; may be null. */
        private final SVGDrawer fallback;

        Drawer(Fonts fonts, SVGDrawer fallback) {
            this.fonts = fonts;
            this.fallback = fallback;
        }

        @Override
        public SVGImage buildSVGImage(org.w3c.dom.Element element, Box box, CssContext css,
                double cssWidth, double cssHeight, double dotsPerPixel) {
            String text = element.getAttribute(ATTRIBUTE);
            if (text == null || text.isEmpty()) {
                if (fallback != null) {
                    return fallback.buildSVGImage(element, box, css, cssWidth, cssHeight, dotsPerPixel);
                }
                return new Word(null, null, 0, 0, 0, dotsPerPixel); // a template's own svg: left blank, as before
            }
            float size = box.getStyle().getFSFont(css).getSize2D();
            IdentValue weight = box.getStyle().getIdent(CSSName.FONT_WEIGHT);
            boolean bold = weight == IdentValue.BOLD || weight == IdentValue.BOLDER
                    || weight == IdentValue.FONT_WEIGHT_600 || weight == IdentValue.FONT_WEIGHT_700
                    || weight == IdentValue.FONT_WEIGHT_800 || weight == IdentValue.FONT_WEIGHT_900;
            Font font = (bold ? fonts.bold : fonts.regular).deriveFont(size);
            char[] chars = text.toCharArray();
            GlyphVector glyphs = font.layoutGlyphVector(FRC, chars, 0, chars.length, Font.LAYOUT_LEFT_TO_RIGHT);
            float ascent = font.getLineMetrics(text, FRC).getAscent();
            float descent = font.getLineMetrics(text, FRC).getDescent();
            return new Word(glyphs, awtColor(box.getStyle().getColor()),
                    (float) glyphs.getLogicalBounds().getWidth(), ascent + descent, ascent, dotsPerPixel);
        }

        private static Color awtColor(FSColor color) {
            if (color instanceof FSRGBColor rgb) {
                return new Color(rgb.getRed(), rgb.getGreen(), rgb.getBlue());
            }
            return Color.BLACK;
        }

        @Override
        public void importFontFaceRules(List<FontFaceRule> rules, SharedContext context) {
            // Only the bundled Devanagari fonts are used for the words.
            if (fallback != null) {
                fallback.importFontFaceRules(rules, context);
            }
        }

        @Override
        public void withUserAgent(UserAgentCallback userAgentCallback) {
            if (fallback != null) {
                fallback.withUserAgent(userAgentCallback);
            }
        }

        @Override
        public void addFontFile(File file, String family, Integer weight, BaseRendererBuilder.FontStyle style)
                throws IOException, FontFormatException {
            // Only the bundled Devanagari fonts are used for the words.
            if (fallback != null) {
                fallback.addFontFile(file, family, weight, style);
            }
        }

        @Override
        public void close() throws IOException {
            // Nothing of its own held open.
            if (fallback != null) {
                fallback.close();
            }
        }
    }

    /** Sizes are in the renderer's dots; its drawing surface is measured in CSS pixels. */
    private record Word(GlyphVector glyphs, Color color, float width, float height, float ascent,
            double dotsPerPixel) implements SVGDrawer.SVGImage {

        @Override
        public int getIntrinsicWidth() {
            return (int) Math.ceil(width);
        }

        @Override
        public int getIntrinsicHeight() {
            return (int) Math.ceil(height);
        }

        @Override
        public void drawSVG(OutputDevice device, RenderingContext context, double x, double y) {
            if (glyphs == null) {
                return;
            }
            // One spare pixel each way, so a mark that overhangs its advance width is not clipped.
            float surfaceWidth = (float) Math.ceil(width / dotsPerPixel) + 1;
            float surfaceHeight = (float) Math.ceil(height / dotsPerPixel) + 1;
            device.drawWithGraphics((float) x, (float) y, surfaceWidth, surfaceHeight, graphics -> {
                graphics.scale(1 / dotsPerPixel, 1 / dotsPerPixel);
                graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                graphics.setColor(color);
                graphics.fill(glyphs.getOutline(0, ascent));
            });
        }
    }
}
