/**
 * Reading the syllabus and start-date sheets. The file is turned into rows of text cells
 * (xlsx/csv via the `xlsx` package, loaded only when a file is picked), then each row is mapped
 * to the server's shape by its header names, so column order does not matter.
 */

export type Cells = string[][];

/** Lower-cased header without spaces, dashes, underscores or a trailing "(…)". */
export const headerKey = (h: string): string =>
    h
        .toLowerCase()
        .replace(/\(.*\)$/, '')
        .replace(/[\s_\-.]+/g, '');

/** Which column holds each field, from the header row. Missing fields map to -1. */
export function columnsOf<T extends string>(header: string[], aliases: Record<T, string[]>): Record<T, number> {
    const keys = header.map(headerKey);
    const out = {} as Record<T, number>;
    (Object.keys(aliases) as T[]).forEach((field) => {
        out[field] = keys.findIndex((k) => aliases[field].includes(k));
    });
    return out;
}

/** Body rows mapped to objects by header; fully blank rows are dropped. */
export function rowsOf<T extends string>(cells: Cells, aliases: Record<T, string[]>): Record<T, string>[] {
    const [header = [], ...body] = cells;
    const cols = columnsOf(header, aliases);
    return body
        .filter((row) => row.some((c) => String(c ?? '').trim() !== ''))
        .map((row) => {
            const out = {} as Record<T, string>;
            (Object.keys(aliases) as T[]).forEach((field) => {
                const i = cols[field];
                out[field] = i >= 0 ? String(row[i] ?? '').trim() : '';
            });
            return out;
        });
}

/** Fields whose column is missing from the header. */
export function missingColumns<T extends string>(
    cells: Cells,
    aliases: Record<T, string[]>,
    required: T[]
): T[] {
    const cols = columnsOf(cells[0] ?? [], aliases);
    return required.filter((f) => cols[f] < 0);
}

export const SYLLABUS_COLUMNS = {
    level: ['level', 'stage'],
    path: ['unitpath', 'unit', 'path', 'units'],
    length: ['length', 'weeks', 'classes', 'duration'],
    portion: ['portion', 'portions', 'topic', 'point', 'content'],
} as const satisfies Record<string, string[]>;

export const START_DATE_COLUMNS = {
    batch: ['batch', 'batchname', 'batchid', 'session'],
    start_date: ['startdate', 'start'],
    end_date: ['enddate', 'end'],
    week_offset: ['weekoffset', 'offset', 'weeksbefore'],
} as const satisfies Record<string, string[]>;

type Aliases<T extends string> = Record<T, readonly string[]>;
export const asAliases = <T extends string>(a: Aliases<T>): Record<T, string[]> =>
    a as unknown as Record<T, string[]>;

/** A spreadsheet date cell becomes yyyy-mm-dd; other cells keep their text. */
const cellText = (v: unknown): string => {
    if (v instanceof Date && !Number.isNaN(v.getTime())) {
        const y = v.getFullYear();
        const m = String(v.getMonth() + 1).padStart(2, '0');
        const d = String(v.getDate()).padStart(2, '0');
        return `${y}-${m}-${d}`;
    }
    return v == null ? '' : String(v);
};

/** The first sheet of an .xlsx/.xls/.csv file as text cells. */
export async function readSheetFile(file: File): Promise<Cells> {
    const XLSX = await import('xlsx');
    const data = await file.arrayBuffer();
    const wb = XLSX.read(data, { type: 'array', cellDates: true });
    const first = wb.SheetNames[0];
    if (!first) return [];
    const sheet = wb.Sheets[first];
    if (!sheet) return [];
    const raw = XLSX.utils.sheet_to_json<unknown[]>(sheet, { header: 1, raw: true, defval: '' });
    return raw.map((row) => (Array.isArray(row) ? row.map(cellText) : []));
}

/** A CSV the admin can fill in, with one example row. */
export function templateCsv(header: string[], example: string[][]): string {
    const quote = (c: string) => (/[",\n]/.test(c) ? `"${c.replace(/"/g, '""')}"` : c);
    return [header, ...example].map((r) => r.map(quote).join(',')).join('\n');
}
