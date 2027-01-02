package vacademy.io.admin_core_service.features.invoice.util;

import vacademy.io.admin_core_service.features.invoice.dto.InvoiceLineItemData;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * Body rows for a GST item table, one per line item, each with its own tax cells:
 * # | Item | Description | HSN/SAC | Qty | Rate | tax 1 | tax 2 | Amount.
 *
 * <p>An invoice records tax for the document, not per line, so each component is divided over
 * the lines by their amount and the last line takes the rounding remainder, which keeps every
 * column adding up to the totals block. That is only true when all lines carry the same rate.
 * When the figures show they do not (a zero-rated line beside a taxed one), the per-line tax
 * cells are left blank and the totals alone state the tax.
 */
public final class GstItemRows {

    /** One tax column: its rate in percent and the amount charged on the whole invoice. */
    public record Tax(BigDecimal rate, BigDecimal amount) {
    }

    private static final int TAX_COLUMNS = 2;
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    private static final BigDecimal PAISA = new BigDecimal("0.01");

    private GstItemRows() {
    }

    /**
     * @param items   the invoice lines; TAX lines are skipped, tax has its own columns
     * @param taxes   the invoice's tax components, in column order
     * @param details HTML for the Description cell, already escaped
     * @param hsnCode HTML for the HSN/SAC cell, already escaped
     * @param money   formats an amount with its currency symbol
     * @param escape  HTML-escapes an item description
     */
    public static String build(List<InvoiceLineItemData> items, List<Tax> taxes, String details, String hsnCode,
            Function<BigDecimal, String> money, Function<String, String> escape) {
        return build(items, taxes, details, hsnCode, money, escape, null);
    }

    /**
     * As {@link #build(List, List, String, String, Function, Function)}, with a course format per
     * line. {@code formatOf} gives the plain-text format label of a line ("E-books"), or blank for
     * none; a line that has one shows it first in the Description cell, above {@code details}.
     * Null {@code formatOf}, or a blank label, leaves the cell exactly as it was.
     */
    public static String build(List<InvoiceLineItemData> items, List<Tax> taxes, String details, String hsnCode,
            Function<BigDecimal, String> money, Function<String, String> escape,
            Function<InvoiceLineItemData, String> formatOf) {
        List<InvoiceLineItemData> lines = new ArrayList<>();
        if (items != null) {
            for (InvoiceLineItemData item : items) {
                if (item != null && !"TAX".equalsIgnoreCase(item.getItemType())) {
                    lines.add(item);
                }
            }
        }
        boolean splittable = sameRateOnEveryLine(lines, taxes);
        BigDecimal[] allocated = { BigDecimal.ZERO, BigDecimal.ZERO };
        StringBuilder html = new StringBuilder();
        for (int i = 0; i < lines.size(); i++) {
            InvoiceLineItemData item = lines.get(i);
            html.append("<tr>");
            cell(html, "left", String.valueOf(i + 1));
            cell(html, "left", escape.apply(item.getDescription() != null ? item.getDescription() : ""));
            cell(html, "left", describe(item, details, escape, formatOf));
            cell(html, "right", hsnCode);
            cell(html, "right", String.valueOf(item.getQuantity() != null ? item.getQuantity() : 1));
            cell(html, "right", money.apply(item.getUnitPrice()));
            for (int column = 0; column < TAX_COLUMNS; column++) {
                String content = "";
                if (splittable && column < taxes.size()) {
                    Tax tax = taxes.get(column);
                    BigDecimal share = i == lines.size() - 1
                            ? tax.amount().subtract(allocated[column])
                            : amountOf(item).multiply(tax.rate()).divide(HUNDRED, 2, RoundingMode.HALF_UP);
                    allocated[column] = allocated[column].add(share);
                    content = money.apply(share) + "<br/><span class=\"tax-rate\">"
                            + tax.rate().stripTrailingZeros().toPlainString() + "%</span>";
                }
                cell(html, "right", content);
            }
            cell(html, "right", money.apply(item.getAmount()));
            html.append("</tr>");
        }
        return html.toString();
    }

    private static String describe(InvoiceLineItemData item, String details, Function<String, String> escape,
            Function<InvoiceLineItemData, String> formatOf) {
        String format = formatOf == null ? null : formatOf.apply(item);
        if (format == null || format.isBlank()) {
            return details;
        }
        String label = escape.apply(format.trim());
        return details == null || details.isBlank() ? label : label + "<br/>" + details;
    }

    private static boolean sameRateOnEveryLine(List<InvoiceLineItemData> lines, List<Tax> taxes) {
        if (lines.isEmpty() || taxes == null || taxes.isEmpty()) {
            return false;
        }
        if (lines.size() == 1) {
            return true; // the one line carries the whole tax, nothing to divide
        }
        BigDecimal base = lines.stream().map(GstItemRows::amountOf).reduce(BigDecimal.ZERO, BigDecimal::add);
        // Rounding can move a component by a paisa per line before it stops being the same rate.
        BigDecimal tolerance = PAISA.multiply(BigDecimal.valueOf(lines.size() + 1L));
        for (Tax tax : taxes) {
            BigDecimal expected = base.multiply(tax.rate()).divide(HUNDRED, 2, RoundingMode.HALF_UP);
            if (expected.subtract(tax.amount()).abs().compareTo(tolerance) > 0) {
                return false;
            }
        }
        return true;
    }

    private static BigDecimal amountOf(InvoiceLineItemData item) {
        return item.getAmount() != null ? item.getAmount() : BigDecimal.ZERO;
    }

    private static void cell(StringBuilder html, String align, String content) {
        html.append("<td style=\"text-align:").append(align).append("\">").append(content).append("</td>");
    }
}
