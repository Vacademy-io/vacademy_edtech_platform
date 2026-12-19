package vacademy.io.admin_core_service.features.commerce.label.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import vacademy.io.admin_core_service.features.commerce.label.enums.LabelTemplate;
import vacademy.io.common.exceptions.InvalidRequestException;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * The shop's print settings, stored in {@code COMMERCE_SETTING.printing}:
 * <pre>
 * { "labels":  { "defaultTemplate": "STICKER_50X25", "defaultLanguage": "both",
 *                "showQr": true, "showSku": true, "showVariant": true, "showPrice": true },
 *   "receipt": { "widthMm": 80, "footer": { "hi": "...", "en": "..." }, "showLogo": false } }
 * </pre>
 *
 * <p>The defaults are what labels and counter bills print today: the 50 x 25 mm sticker, Hindi
 * with English below, every line shown, the 80 mm bill with no footer line and no logo. A shop that
 * never saves prints exactly as before. A stored value that cannot be read (wrong type, unknown
 * size) reads as its default, one field at a time; a value staff send that is not allowed is
 * refused (400), never replaced.
 *
 * <p>Some lines are never switchable: on a label the product name, the code line under the
 * barcode, and the MRP with "incl. of all taxes" when the item has an MRP; on the bill the seller,
 * GSTIN, number and date, lines, tax rows and total (the bill is the tax document of a counter
 * sale). {@code showPrice} only decides whether an item <em>without</em> an MRP prints its selling
 * price. Pure: no database.
 */
public final class CommercePrintSettings {

    /** The key of the section in {@code COMMERCE_SETTING}. */
    public static final String KEY = "printing";
    /** The label languages: Hindi with English small below, Hindi only, English only. */
    public static final Set<String> LANGUAGES = Set.of("both", "hi", "en");
    /** The bill widths offered. 58 mm waits for the owner (contract Q5). */
    public static final Set<Integer> RECEIPT_WIDTHS = Set.of(80);
    /** The longest footer line per language. */
    public static final int MAX_FOOTER_LENGTH = 200;

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Set<String> BODY_KEYS = Set.of("labels", "receipt", "version");
    private static final Set<String> LABEL_KEYS = Set.of("default_template", "default_language", "show_qr",
            "show_sku", "show_variant", "show_price");
    private static final Set<String> RECEIPT_KEYS = Set.of("width_mm", "footer", "show_logo");

    private CommercePrintSettings() {
    }

    /** Label defaults and the lines a shop may switch off. */
    public record Labels(LabelTemplate defaultTemplate, String defaultLanguage, boolean showQr, boolean showSku,
                         boolean showVariant, boolean showPrice) {
    }

    /** The counter bill: width, the footer line per language (null = none), and the logo. */
    public record Receipt(int widthMm, String footerHi, String footerEn, boolean showLogo) {
    }

    public record Settings(Labels labels, Receipt receipt) {
    }

    public static Labels defaultLabels() {
        return new Labels(LabelTemplate.STICKER_50X25, "both", true, true, true, true);
    }

    public static Receipt defaultReceipt() {
        return new Receipt(80, null, null, false);
    }

    public static Settings defaults() {
        return new Settings(defaultLabels(), defaultReceipt());
    }

    /** The stored {@code printing} object; anything missing or unreadable takes its default. */
    public static Settings parse(JsonNode printing) {
        JsonNode labels = printing == null ? null : printing.get("labels");
        JsonNode receipt = printing == null ? null : printing.get("receipt");
        Labels d = defaultLabels();
        Receipt r = defaultReceipt();
        Labels parsedLabels = new Labels(
                template(text(labels, "defaultTemplate"), d.defaultTemplate()),
                language(text(labels, "defaultLanguage"), d.defaultLanguage()),
                bool(labels, "showQr", d.showQr()),
                bool(labels, "showSku", d.showSku()),
                bool(labels, "showVariant", d.showVariant()),
                bool(labels, "showPrice", d.showPrice()));
        JsonNode width = receipt == null ? null : receipt.get("widthMm");
        int widthMm = width != null && width.isIntegralNumber() && RECEIPT_WIDTHS.contains(width.intValue())
                ? width.intValue() : r.widthMm();
        JsonNode footer = receipt == null ? null : receipt.get("footer");
        Receipt parsedReceipt = new Receipt(widthMm, storedFooter(footer, "hi"), storedFooter(footer, "en"),
                bool(receipt, "showLogo", r.showLogo()));
        return new Settings(parsedLabels, parsedReceipt);
    }

    /**
     * The settings after a PUT body: {@code labels} and {@code receipt} objects whose keys are
     * each optional (a key left out keeps its value in {@code current}).
     *
     * @throws InvalidRequestException for an unknown key, a wrong type or a value out of range
     */
    public static Settings fromBody(JsonNode body, Settings current) {
        if (body == null || !body.isObject()) {
            throw new InvalidRequestException("invalid_request: the body is a JSON object");
        }
        onlyKeys(body, BODY_KEYS, "the body");
        Labels labels = current.labels();
        JsonNode l = body.get("labels");
        if (l != null && !l.isNull()) {
            if (!l.isObject()) {
                throw new InvalidRequestException("invalid_request: labels is a JSON object");
            }
            onlyKeys(l, LABEL_KEYS, "labels");
            LabelTemplate template = labels.defaultTemplate();
            if (l.has("default_template")) {
                template = template(textValue(l.get("default_template"), "labels.default_template"), null);
                if (template == null) {
                    throw new InvalidRequestException("invalid_request: labels.default_template is STICKER_50X25 "
                            + "or A4_65");
                }
            }
            String language = labels.defaultLanguage();
            if (l.has("default_language")) {
                language = language(textValue(l.get("default_language"), "labels.default_language"), null);
                if (language == null) {
                    throw new InvalidRequestException("invalid_request: labels.default_language is both, hi or en");
                }
            }
            labels = new Labels(template, language,
                    boolValue(l, "show_qr", labels.showQr(), "labels"),
                    boolValue(l, "show_sku", labels.showSku(), "labels"),
                    boolValue(l, "show_variant", labels.showVariant(), "labels"),
                    boolValue(l, "show_price", labels.showPrice(), "labels"));
        }
        Receipt receipt = current.receipt();
        JsonNode r = body.get("receipt");
        if (r != null && !r.isNull()) {
            if (!r.isObject()) {
                throw new InvalidRequestException("invalid_request: receipt is a JSON object");
            }
            onlyKeys(r, RECEIPT_KEYS, "receipt");
            int width = receipt.widthMm();
            if (r.has("width_mm")) {
                JsonNode w = r.get("width_mm");
                if (w == null || !w.isIntegralNumber() || !RECEIPT_WIDTHS.contains(w.intValue())) {
                    throw new InvalidRequestException("invalid_request: receipt.width_mm is 80 (no other paper "
                            + "width is offered yet)");
                }
                width = w.intValue();
            }
            String footerHi = receipt.footerHi();
            String footerEn = receipt.footerEn();
            if (r.has("footer")) {
                JsonNode footer = r.get("footer");
                if (footer == null || footer.isNull()) {
                    footerHi = null;
                    footerEn = null;
                } else {
                    if (!footer.isObject()) {
                        throw new InvalidRequestException("invalid_request: receipt.footer is a JSON object with hi "
                                + "and en");
                    }
                    onlyKeys(footer, Set.of("hi", "en"), "receipt.footer");
                    if (footer.has("hi")) {
                        footerHi = footerText(footer.get("hi"), "hi");
                    }
                    if (footer.has("en")) {
                        footerEn = footerText(footer.get("en"), "en");
                    }
                }
            }
            receipt = new Receipt(width, footerHi, footerEn, boolValue(r, "show_logo", receipt.showLogo(), "receipt"));
        }
        return new Settings(labels, receipt);
    }

    /** The stored form (camelCase, a footer language left out when it has no text). */
    public static ObjectNode toStored(Settings settings) {
        ObjectNode out = MAPPER.createObjectNode();
        ObjectNode labels = out.putObject("labels");
        labels.put("defaultTemplate", settings.labels().defaultTemplate().name());
        labels.put("defaultLanguage", settings.labels().defaultLanguage());
        labels.put("showQr", settings.labels().showQr());
        labels.put("showSku", settings.labels().showSku());
        labels.put("showVariant", settings.labels().showVariant());
        labels.put("showPrice", settings.labels().showPrice());
        ObjectNode receipt = out.putObject("receipt");
        receipt.put("widthMm", settings.receipt().widthMm());
        ObjectNode footer = receipt.putObject("footer");
        if (settings.receipt().footerHi() != null) {
            footer.put("hi", settings.receipt().footerHi());
        }
        if (settings.receipt().footerEn() != null) {
            footer.put("en", settings.receipt().footerEn());
        }
        receipt.put("showLogo", settings.receipt().showLogo());
        return out;
    }

    /** The answer (snake_case); a footer language with no text is null. */
    public static Map<String, Object> view(Settings settings) {
        Map<String, Object> labels = new LinkedHashMap<>();
        labels.put("default_template", settings.labels().defaultTemplate().name());
        labels.put("default_language", settings.labels().defaultLanguage());
        labels.put("show_qr", settings.labels().showQr());
        labels.put("show_sku", settings.labels().showSku());
        labels.put("show_variant", settings.labels().showVariant());
        labels.put("show_price", settings.labels().showPrice());
        Map<String, Object> footer = new LinkedHashMap<>();
        footer.put("hi", settings.receipt().footerHi());
        footer.put("en", settings.receipt().footerEn());
        Map<String, Object> receipt = new LinkedHashMap<>();
        receipt.put("width_mm", settings.receipt().widthMm());
        receipt.put("footer", footer);
        receipt.put("show_logo", settings.receipt().showLogo());
        Map<String, Object> answer = new LinkedHashMap<>();
        answer.put("labels", labels);
        answer.put("receipt", receipt);
        return answer;
    }

    private static void onlyKeys(JsonNode node, Set<String> allowed, String where) {
        Iterator<String> names = node.fieldNames();
        while (names.hasNext()) {
            String name = names.next();
            if (!allowed.contains(name)) {
                throw new InvalidRequestException("invalid_request: " + where + " has no key " + name);
            }
        }
    }

    private static LabelTemplate template(String value, LabelTemplate fallback) {
        if (value == null) {
            return fallback;
        }
        for (LabelTemplate template : LabelTemplate.values()) {
            if (template.name().equals(value.trim().toUpperCase())) {
                return template;
            }
        }
        return fallback;
    }

    private static String language(String value, String fallback) {
        if (value == null) {
            return fallback;
        }
        String lower = value.trim().toLowerCase();
        return LANGUAGES.contains(lower) ? lower : fallback;
    }

    private static String text(JsonNode node, String key) {
        JsonNode value = node == null ? null : node.get(key);
        return value != null && value.isTextual() ? value.asText() : null;
    }

    private static boolean bool(JsonNode node, String key, boolean fallback) {
        JsonNode value = node == null ? null : node.get(key);
        return value != null && value.isBoolean() ? value.asBoolean() : fallback;
    }

    private static String textValue(JsonNode value, String field) {
        if (value == null || !value.isTextual()) {
            throw new InvalidRequestException("invalid_request: " + field + " is text");
        }
        return value.asText();
    }

    private static boolean boolValue(JsonNode node, String key, boolean current, String where) {
        if (!node.has(key)) {
            return current;
        }
        JsonNode value = node.get(key);
        if (value == null || !value.isBoolean()) {
            throw new InvalidRequestException("invalid_request: " + where + "." + key + " is true or false");
        }
        return value.asBoolean();
    }

    /** A footer line as sent: trimmed, at most 200 characters; null or blank clears it. */
    private static String footerText(JsonNode value, String lang) {
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isTextual()) {
            throw new InvalidRequestException("invalid_request: receipt.footer." + lang + " is text");
        }
        String text = value.asText().trim();
        if (text.length() > MAX_FOOTER_LENGTH) {
            throw new InvalidRequestException("invalid_request: receipt.footer." + lang + " is at most "
                    + MAX_FOOTER_LENGTH + " characters");
        }
        return text.isEmpty() ? null : text;
    }

    /** A stored footer line; anything but non-blank text of at most 200 characters reads as none. */
    private static String storedFooter(JsonNode footer, String lang) {
        JsonNode value = footer == null ? null : footer.get(lang);
        if (value == null || !value.isTextual()) {
            return null;
        }
        String text = value.asText().trim();
        return text.isEmpty() || text.length() > MAX_FOOTER_LENGTH ? null : text;
    }
}
