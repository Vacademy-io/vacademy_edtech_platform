package vacademy.io.admin_core_service.features.fee_reminder;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The words of each fee reminder, filled in for one student. The reminder job puts the result in
 * the workflow context, so the institute's workflow only has to send it:
 * <ul>
 *   <li>{@code messageText} / {@code messageHtml} / {@code messageSubject}: for email;</li>
 *   <li>{@code whatsappTemplate} plus {@code wa1..waN}: for a WhatsApp template the institute
 *       registers once with Meta (its body is {@link #whatsappBody}).</li>
 * </ul>
 *
 * <p>Six messages: before / on / after the due date, each for one invoice or several. The
 * institute may replace any text (FEE_REMINDER_SETTING.messages, keyed BEFORE_SINGLE … and
 * POPUP_DUE / POPUP_OVERDUE); words in {{double brackets}} are filled per student.
 */
public final class FeeReminderMessages {

    private FeeReminderMessages() {}

    public static final List<String> KEYS = List.of("BEFORE_SINGLE", "BEFORE_MULTI", "DUE_SINGLE", "DUE_MULTI",
            "OVERDUE_SINGLE", "OVERDUE_MULTI");
    public static final List<String> POPUP_KEYS = List.of("POPUP_DUE", "POPUP_OVERDUE");

    public static final Map<String, String> DEFAULTS = new LinkedHashMap<>();

    static {
        DEFAULTS.put("BEFORE_SINGLE", """
                Hello {{name}},
                This is a gentle reminder regarding your class fee payment.
                Due Date: {{due_date}}
                Invoice Number: {{invoice_number}}
                Amount: {{total_due}}
                Payment Link: {{payment_link}}
                We kindly request you to complete the payment on or before the due date.
                Thank you for your continued support.""");
        DEFAULTS.put("BEFORE_MULTI", """
                Hello {{name}},
                This is a gentle reminder regarding your class fee payments.
                Invoices: {{invoice_list}}
                Total Due: {{total_due}}
                Payment Link: {{payment_link}}
                We kindly request you to complete the payment on or before the due dates.
                Thank you for your continued support.""");
        DEFAULTS.put("DUE_SINGLE", """
                Hello {{name}},
                This is a gentle reminder that today is your payment due date.
                Due Date: {{due_date}}
                Invoice Number: {{invoice_number}}
                Amount: {{total_due}}
                Payment Link: {{payment_link}}
                We kindly request you to complete the payment today.
                If you have already made the payment, please ignore this reminder.""");
        DEFAULTS.put("DUE_MULTI", """
                Hello {{name}},
                This is a gentle reminder that today is your payment due date.
                Invoices: {{invoice_list}}
                Total Due: {{total_due}}
                Payment Link: {{payment_link}}
                We kindly request you to complete the payment today.
                If you have already made the payments, please ignore this reminder.""");
        DEFAULTS.put("OVERDUE_SINGLE", """
                Hello {{name}},
                This is a gentle follow-up regarding your pending payment. Your payment is now *{{days_overdue}} day(s) overdue*.
                *Due Date:* {{due_date}}
                *Invoice Number:* {{invoice_number}}
                *Amount:* {{total_due}}
                *Payment Link:* {{payment_link}}
                We kindly request you to complete the payment at the earliest.
                If you have already made the payment, please share the payment confirmation with us.""");
        DEFAULTS.put("OVERDUE_MULTI", """
                Hello {{name}},
                This is a gentle follow-up regarding your pending payments. Your oldest payment is now *{{max_days_overdue}} day(s) overdue*.
                *Invoices:* {{invoice_list}}
                *Total Due:* {{total_due}}
                *Payment Link:* {{payment_link}}
                The link pays all of them at once.
                We kindly request you to complete the payment at the earliest.
                If you have already made the payments, please share the payment confirmation with us.""");
        DEFAULTS.put("POPUP_DUE", """
                Today is your fee due date.
                Amount due: {{total_due}}
                Please complete the payment today.""");
        DEFAULTS.put("POPUP_OVERDUE", """
                Your fee payment is {{max_days_overdue}} day(s) overdue.
                Amount due: {{total_due}}
                Please complete the payment at the earliest.""");
    }

    private static final Map<String, String> SUBJECTS = Map.of(
            "BEFORE", "Fee reminder: payment due on {{due_date}}",
            "DUE", "Your fee is due today",
            "OVERDUE", "Your fee payment is overdue");

    private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{\\s*([a-z_]+)\\s*}}");
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);

    /** One unpaid invoice (or membership due) in a message. */
    public record Due(String invoiceNumber, BigDecimal amount, String currency, LocalDate dueDate, long daysOverdue) {}

    /** The filled message for one student. */
    public record Filled(String key, String subject, String text, String html,
                         String whatsappTemplate, List<String> whatsappParams, Map<String, String> values) {}

    /** BEFORE, DUE or OVERDUE plus SINGLE or MULTI. */
    public static String keyFor(String stage, int count) {
        return stage + (count > 1 ? "_MULTI" : "_SINGLE");
    }

    public static String template(Map<String, String> custom, String key) {
        String own = custom == null ? null : custom.get(key);
        return own != null && !own.isBlank() ? own : DEFAULTS.get(key);
    }

    /**
     * Fills the message for these dues, oldest first. {@code stage} is BEFORE, DUE or OVERDUE.
     */
    public static Filled fill(Map<String, String> custom, String stage, List<Due> dues, String learnerName,
                              String paymentLink) {
        String key = keyFor(stage, dues.size());
        Map<String, String> values = values(dues, learnerName, paymentLink, false);
        Map<String, String> waValues = values(dues, learnerName, paymentLink, true);
        String text = render(template(custom, key), values);
        String subject = render(SUBJECTS.get(stage), values);
        List<String> params = new ArrayList<>();
        for (String name : placeholders(template(custom, key))) {
            params.add(oneLine(waValues.getOrDefault(name, "")));
        }
        return new Filled(key, subject, text, html(text), "fee_" + key.toLowerCase(Locale.ROOT), params, values);
    }

    /** The values a message can use. */
    public static Map<String, String> values(List<Due> dues, String learnerName, String paymentLink, boolean oneLine) {
        Map<String, String> v = new LinkedHashMap<>();
        Due oldest = dues.get(0);
        String currency = oldest.currency();
        BigDecimal total = BigDecimal.ZERO;
        long maxOverdue = 0;
        for (Due d : dues) {
            if (d.amount() != null) total = total.add(d.amount());
            maxOverdue = Math.max(maxOverdue, d.daysOverdue());
        }
        v.put("name", learnerName == null || learnerName.isBlank() ? "Student" : learnerName.trim());
        v.put("due_date", formatDate(oldest.dueDate()));
        v.put("invoice_number", oldest.invoiceNumber() == null ? "-" : oldest.invoiceNumber());
        v.put("payment_link", paymentLink == null ? "" : paymentLink);
        v.put("total_due", money(total, currency));
        v.put("amount", money(oldest.amount(), currency));
        v.put("days_overdue", String.valueOf(Math.max(0, oldest.daysOverdue())));
        v.put("max_days_overdue", String.valueOf(maxOverdue));
        v.put("invoice_count", String.valueOf(dues.size()));
        List<String> lines = new ArrayList<>();
        for (Due d : dues) {
            String label = (d.invoiceNumber() == null ? "Fee" : d.invoiceNumber()) + " - "
                    + money(d.amount(), d.currency()) + ", due " + formatDate(d.dueDate());
            lines.add(oneLine ? label : "\n• " + label);
        }
        v.put("invoice_list", oneLine ? String.join("; ", lines) : String.join("", lines));
        return v;
    }

    /** Words in {{double brackets}}, in the order they first appear. */
    public static List<String> placeholders(String template) {
        List<String> out = new ArrayList<>();
        if (template == null) return out;
        Matcher m = PLACEHOLDER.matcher(template);
        while (m.find()) if (!out.contains(m.group(1))) out.add(m.group(1));
        return out;
    }

    /** The body to register with Meta: each placeholder becomes {{1}}, {{2}}… in order. */
    public static String whatsappBody(String template) {
        List<String> names = placeholders(template);
        Matcher m = PLACEHOLDER.matcher(template);
        StringBuilder sb = new StringBuilder();
        while (m.find()) m.appendReplacement(sb, Matcher.quoteReplacement("{{" + (names.indexOf(m.group(1)) + 1) + "}}"));
        m.appendTail(sb);
        return sb.toString();
    }

    public static String render(String template, Map<String, String> values) {
        if (template == null) return "";
        Matcher m = PLACEHOLDER.matcher(template);
        StringBuilder sb = new StringBuilder();
        while (m.find()) m.appendReplacement(sb, Matcher.quoteReplacement(values.getOrDefault(m.group(1), m.group(0))));
        m.appendTail(sb);
        return sb.toString();
    }

    /** Email body: escaped, *bold* kept as bold, links clickable, line breaks kept. */
    public static String html(String text) {
        String esc = text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
        esc = esc.replaceAll("\\*([^*\\n]+)\\*", "<b>$1</b>");
        esc = esc.replaceAll("(https?://[^\\s<]+)", "<a href=\"$1\">$1</a>");
        return "<div style=\"font-family:Arial,sans-serif;font-size:14px;line-height:1.6\">"
                + esc.replace("\n", "<br>") + "</div>";
    }

    /** WhatsApp refuses a parameter with a line break, a tab or more than four spaces in a row. */
    public static String oneLine(String value) {
        return value == null ? "" : value.replaceAll("[\\r\\n\\t]+", " ").replaceAll(" {4,}", "   ").trim();
    }

    public static String formatDate(LocalDate d) {
        return d == null ? "-" : d.format(DATE);
    }

    public static String money(BigDecimal amount, String currency) {
        BigDecimal a = amount == null ? BigDecimal.ZERO : amount.setScale(2, RoundingMode.HALF_UP);
        DecimalFormat f = new DecimalFormat(a.stripTrailingZeros().scale() <= 0 ? "#,##0" : "#,##0.00",
                DecimalFormatSymbols.getInstance(Locale.ENGLISH));
        String c = currency == null ? "" : currency.trim().toUpperCase(Locale.ROOT);
        String symbol = switch (c) {
            case "INR" -> "₹";
            case "USD" -> "$";
            case "GBP" -> "£";
            case "EUR" -> "€";
            default -> c.isEmpty() ? "" : c + " ";
        };
        return symbol + f.format(a);
    }
}
