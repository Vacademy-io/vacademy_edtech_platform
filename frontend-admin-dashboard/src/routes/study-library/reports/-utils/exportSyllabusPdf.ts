import autoTable from 'jspdf-autotable';
import dayjs from 'dayjs';
import {
    createReportDoc,
    drawCards,
    drawTitleAndInfo,
    loadLogo,
    resolveTheme,
    sectionTitle,
    stampAllPages,
    tableBase,
} from './reportPdfKit';

/**
 * Branded PDF for the syllabus reports (completion, students behind, plan vs delivered):
 * same institute chrome as the other report exports, one table per report.
 */
export interface SyllabusPdfInput {
    instituteName: string;
    logoUrl: string | null;
    title: string;
    subtitle: string;
    info: { label: string; value: string }[];
    cards?: { label: string; value: string; sub?: string }[];
    tableTitle: string;
    head: string[];
    body: string[][];
    fileName: string;
}

export async function exportSyllabusPdf(input: SyllabusPdfInput): Promise<void> {
    const doc = createReportDoc();
    const logo = await loadLogo(input.logoUrl);
    const theme = resolveTheme();
    let y = drawTitleAndInfo(doc, input.title, input.info);
    if (input.cards && input.cards.length > 0) y = drawCards(doc, theme, input.cards, y);
    y = sectionTitle(doc, input.tableTitle, y + 2, theme);
    autoTable(doc, {
        ...tableBase(theme),
        startY: y,
        head: [input.head],
        body: input.body.length > 0 ? input.body : [[`Nothing to show`, ...input.head.slice(1).map(() => '')]],
    });
    stampAllPages(doc, input.instituteName, logo, theme, input.subtitle, 'Syllabus');
    doc.save(`${input.fileName}_${dayjs().format('YYYY-MM-DD')}.pdf`);
}
