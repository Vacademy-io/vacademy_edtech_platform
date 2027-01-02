import { useMemo } from 'react';
import { createPortal } from 'react-dom';
import { useTranslation } from 'react-i18next';
import { QRCodeSVG } from 'qrcode.react';
import { formatMoney } from '@/components/design-system/money-cell';
import { code128Bars, isCode128B } from '../-shared/code128';
import { usePrintSettings } from '@/routes/commerce/settings/-components/print-settings-api';
import type { LabelLanguage, LabelTemplate, PrintLabel } from '../-shared/inventory-types';
import {
    a4Sheets,
    codeLine,
    DEFAULT_LABEL_SHOW,
    expandCopies,
    type LabelShow,
    labelQrValue,
    labelShowsPrice,
    labelText,
    labelWordsLanguage,
    perUnit,
} from '../-shared/label-print';
import './label-print.css';

/** The code as a Code 128 (set B) barcode, drawn in module units and stretched to the CSS size. */
export function Code128Svg({ code }: { code: string }) {
    const drawn = useMemo(() => (isCode128B(code) ? code128Bars(code) : null), [code]);
    if (!drawn) return null;
    return (
        <svg
            viewBox={`0 0 ${drawn.totalModules} 10`}
            preserveAspectRatio="none"
            shapeRendering="crispEdges"
            role="img"
            aria-label={code}
            data-testid="label-barcode"
        >
            <rect x={0} y={0} width={drawn.totalModules} height={10} fill="white" />
            {drawn.bars.map((bar) => (
                <rect key={bar.x} x={bar.x} y={0} width={bar.width} height={10} fill="black" />
            ))}
        </svg>
    );
}

/**
 * One label. The product name, the code line and the MRP of an item that has
 * one always print; `show` switches the QR, the SKU, the variant line and the
 * price of an item without an MRP (all on = the label as it printed before).
 */
export function LabelFace({
    label,
    language,
    cell,
    show = DEFAULT_LABEL_SHOW,
}: {
    label: PrintLabel;
    language: LabelLanguage;
    cell: boolean;
    show?: LabelShow;
}) {
    const { t, i18n } = useTranslation('commerce');
    // The label's own words (MRP, incl. of all taxes) follow the label's language, not the admin's screen.
    const labelT = i18n?.getFixedT?.(labelWordsLanguage(language), 'commerce') ?? t;
    const name = labelText(label.product_name, language);
    const variant = show.show_variant ? labelText(label.variant_name, language === 'both' ? 'hi' : language).main : '';
    const face = cell ? 'inv-cell' : 'inv-sticker';
    return (
        <div className={show.show_qr ? face : `${face} inv-label-noqr`} data-testid="print-label">
            {show.show_qr && (
                <QRCodeSVG value={labelQrValue(label, cell)} level="M" marginSize={1} size={64} className="inv-label-qr" />
            )}
            <div className="inv-label-text">
                <span className="inv-label-name">{name.main}</span>
                {name.small && <span className="inv-label-small">{name.small}</span>}
                {variant && <span className="inv-label-small">{variant}</span>}
                {labelShowsPrice(label, show) && (
                    <>
                        <span className="inv-label-price" data-testid="label-price">
                            {labelT('inventory.labels.mrp', { price: formatMoney(label.price, label.currency) })}
                            {perUnit(label.unit)}
                        </span>
                        <span className="inv-label-small">{labelT('inventory.labels.inclTaxes')}</span>
                    </>
                )}
            </div>
            <div className="inv-label-bar">
                <Code128Svg code={label.code} />
                <span className="inv-label-code" data-testid="label-code-line">
                    {codeLine(label, show.show_sku)}
                </span>
            </div>
        </div>
    );
}

/**
 * The labels to print, portalled straight under `<body>` and hidden on
 * screen; `printLabels()` shows only this block for the one print.
 * Sticker: one label per 50 × 25 mm page. A4: sheets of 65. The lines drawn
 * follow the shop's print settings (`show`, else the saved ones; until they
 * are read, every line, as before).
 */
export function LabelPrintView({
    labels,
    template,
    language,
    startPosition,
    show,
}: {
    labels: PrintLabel[];
    template: LabelTemplate;
    language: LabelLanguage;
    startPosition: number;
    /** The lines to draw; the test print passes the screen's unsaved values. */
    show?: LabelShow;
}) {
    const saved = usePrintSettings();
    const lines: LabelShow = show ?? saved?.labels ?? DEFAULT_LABEL_SHOW;
    if (typeof document === 'undefined') return null;
    const content =
        template === 'A4_65' ? (
            a4Sheets(labels, startPosition).map((sheet, index) => (
                <div key={index} className="inv-sheet">
                    {sheet.map((label, cell) =>
                        label ? (
                            <LabelFace key={cell} label={label} language={language} cell show={lines} />
                        ) : (
                            <div key={cell} className="inv-cell" />
                        )
                    )}
                </div>
            ))
        ) : (
            expandCopies(labels).map((label, index) => (
                <LabelFace key={index} label={label} language={language} cell={false} show={lines} />
            ))
        );
    return createPortal(
        <div className="inv-label-print" aria-hidden="true" data-testid="label-print-view">
            {content}
        </div>,
        document.body
    );
}
