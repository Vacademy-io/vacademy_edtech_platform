/** Finds weekly timetables in a spreadsheet: one table per teacher or per batch, days across or down. */

export const WEEK = [
    'MONDAY',
    'TUESDAY',
    'WEDNESDAY',
    'THURSDAY',
    'FRIDAY',
    'SATURDAY',
    'SUNDAY',
] as const;
export type Day = (typeof WEEK)[number];

export interface Period {
    /** What the sheet calls it, e.g. "09:00 - 10:00 am" or "Period 1". Also its key. */
    label: string;
    /** HH:mm, empty when the sheet does not say. */
    start: string;
    end: string;
}

export interface Cell {
    day: Day;
    period: string;
    label: string;
}

export interface TimetableTable {
    title: string;
    cells: Cell[];
}

export interface SheetTimetable {
    sheet: string;
    tables: TimetableTable[];
    periods: Period[];
}

type Grid = string[][];

const clean = (text: unknown) =>
    String(text ?? '')
        .replace(/\s+/g, ' ')
        .trim();

const dayOf = (text: string): Day | undefined => {
    const word = text.toUpperCase().replace(/[^A-Z]/g, '');
    if (word.length < 3) return undefined;
    return WEEK.find(
        (day) =>
            day === word ||
            (['MON', 'TUE', 'TUES', 'WED', 'THU', 'THUR', 'THURS', 'FRI', 'SAT', 'SUN'].includes(
                word
            ) &&
                day.startsWith(word))
    );
};

const HALF_DAY = 12 * 60;
const TIME = String.raw`(\d{1,2})(?:[:.](\d{2}))?\s*([ap])?\.?(?:m\b\.?)?`;
const RANGE = new RegExp(String.raw`${TIME}\s*(?:-|–|—|to)\s*${TIME}`, 'i');

/** Every time of day the text could mean, in minutes. */
const readings = (hour: string, minute?: string, half?: string): number[] => {
    const h = Number(hour);
    const m = Number(minute ?? 0);
    if (h > 23 || m > 59) return [];
    if (h > 12 || h === 0) return [h * 60 + m];
    const am = (h % 12) * 60 + m;
    if (half) return [half.toLowerCase() === 'p' ? am + HALF_DAY : am];
    return [am, am + HALF_DAY];
};

const clock = (minutes: number) =>
    `${String(Math.floor(minutes / 60)).padStart(2, '0')}:${String(minutes % 60).padStart(2, '0')}`;

/**
 * "11:30 - 12:30 pm" is 11:30 to 12:30: the missing half of the day is the one that makes the shorter
 * class. With neither given, a class is taken to start between 7 in the morning and 7 in the evening.
 */
export const readTimes = (text: string): { start: string; end: string } | undefined => {
    const m = RANGE.exec(text);
    if (!m || !(m[2] || m[3] || m[5] || m[6])) return undefined;
    const options = readings(m[1] ?? '', m[2], m[3])
        .flatMap((start) => readings(m[4] ?? '', m[5], m[6]).map((end) => ({ start, end })))
        .filter(({ start, end }) => end > start && end - start < HALF_DAY);
    const daytime = ({ start }: { start: number }) =>
        !m[3] && !m[6] && (start < 7 * 60 || start >= 19 * 60) ? 1 : 0;
    const best = options.sort(
        (a, b) =>
            daytime(a) - daytime(b) || a.end - a.start - (b.end - b.start) || a.start - b.start
    )[0];
    return best && { start: clock(best.start), end: clock(best.end) };
};

const filled = (row: string[] | undefined) => (row ?? []).filter(Boolean);
const distinct = (row: string[] | undefined) => [...new Set(filled(row))];

/** The line above a table, when there is one before the previous table ends. */
const titleAbove = (grid: Grid, header: number, after: number): string => {
    for (let r = header - 1; r > after; r--) {
        const words = distinct(grid[r]);
        if (words.length) return words.join(' ');
    }
    return '';
};

const isBlank = (row: string[] | undefined) => !filled(row).length;

const periodOf = (texts: string[], position: number): Period => {
    const label = clean(texts.filter(Boolean).join(' - ')) || `#${position + 1}`;
    const times = texts.map(readTimes).find(Boolean) ?? readTimes(label);
    return { label, start: times?.start ?? '', end: times?.end ?? '' };
};

const daysAcross = (grid: Grid): { tables: TimetableTable[]; periods: Period[] } => {
    const dayColumns = grid.map((row) =>
        row.flatMap((text, column) => {
            const day = dayOf(text);
            return day ? [{ column, day }] : [];
        })
    );
    const isHeader = (r: number) => new Set(dayColumns[r]?.map((d) => d.day)).size >= 2;
    const tables: TimetableTable[] = [];
    const periods: Period[] = [];
    let previousEnd = -1;
    for (let r = 0; r < grid.length; r++) {
        if (!isHeader(r)) continue;
        const days = dayColumns[r] ?? [];
        const first = days[0]?.column ?? 0;
        const title = titleAbove(grid, r, previousEnd);
        const cells: Cell[] = [];
        let end = r + 1;
        for (; end < grid.length && !isBlank(grid[end]) && !isHeader(end); end++) {
            const row = grid[end] ?? [];
            if (isHeader(end + 1) && distinct(row).length === 1) break; // the next table's title
            const period = periodOf(row.slice(0, first), end - r - 1);
            const here = days.flatMap(({ column, day }) =>
                row[column] ? [{ day, period: period.label, label: row[column] ?? '' }] : []
            );
            if (here.length) periods.push(period);
            cells.push(...here);
        }
        previousEnd = end - 1;
        if (cells.length) tables.push({ title, cells });
    }
    return { tables, periods };
};

const daysDown = (grid: Grid): { tables: TimetableTable[]; periods: Period[] } => {
    const tables: TimetableTable[] = [];
    const periods: Period[] = [];
    let previousEnd = -1;
    for (let r = 1; r < grid.length; r++) {
        const column = (grid[r] ?? []).findIndex((text) => dayOf(text));
        const header = grid[r - 1] ?? [];
        if (column < 0 || filled(header.slice(column + 1)).length < 2) continue;
        let end = r;
        while (end < grid.length && dayOf(grid[end]?.[column] ?? '')) end++;
        if (end - r < 2) continue;
        const columns = header.flatMap((text, c) =>
            c > column && text ? [{ c, period: periodOf([text], c - column - 1) }] : []
        );
        const cells = grid.slice(r, end).flatMap((row) =>
            columns.flatMap(({ c, period }) =>
                row[c]
                    ? [
                          {
                              day: dayOf(row[column] ?? '') as Day,
                              period: period.label,
                              label: row[c] ?? '',
                          },
                      ]
                    : []
            )
        );
        if (cells.length) {
            tables.push({ title: titleAbove(grid, r - 1, previousEnd), cells });
            periods.push(
                ...columns
                    .map((x) => x.period)
                    .filter((p) => cells.some((x) => x.period === p.label))
            );
        }
        previousEnd = end - 1;
        r = end;
    }
    return { tables, periods };
};

export const readGrid = (sheet: string, raw: unknown[][]): SheetTimetable => {
    const grid = raw.map((row) => Array.from(row, clean));
    const across = daysAcross(grid);
    const found = across.tables.length ? across : daysDown(grid);
    const periods = [...new Map(found.periods.map((p) => [p.label, p])).values()].sort((a, b) =>
        a.start && b.start ? a.start.localeCompare(b.start) : 0
    );
    return { sheet, tables: found.tables.map((t) => ({ ...t, title: t.title || sheet })), periods };
};

/** The timetables in a workbook, leaving out hidden sheets and sheets without one. */
export const readWorkbook = async (data: ArrayBuffer): Promise<SheetTimetable[]> => {
    const XLSX = await import('xlsx');
    const book = XLSX.read(data, { type: 'array' });
    return book.SheetNames.flatMap((name, i) => {
        const sheet = book.Sheets[name];
        if (!sheet?.['!ref'] || book.Workbook?.Sheets?.[i]?.Hidden) return [];
        const start = XLSX.utils.decode_range(sheet['!ref']).s;
        const grid = XLSX.utils.sheet_to_json<unknown[]>(sheet, {
            header: 1,
            raw: false,
            defval: '',
            blankrows: true,
        });
        // A merged cell counts for every cell it covers.
        (sheet['!merges'] ?? []).forEach(({ s, e }) => {
            const value = grid[s.r - start.r]?.[s.c - start.c];
            for (let r = s.r; r <= e.r; r++) {
                const row = grid[r - start.r];
                for (let c = s.c; row && c <= e.c; c++) row[c - start.c] = value;
            }
        });
        const found = readGrid(name, grid);
        return found.tables.length ? [found] : [];
    });
};
