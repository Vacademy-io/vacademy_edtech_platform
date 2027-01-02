/**
 * Which intake and courses each row of a lead import is for.
 *
 * Staff pick one choice for the whole file, and the file may carry a session column, a course
 * column or both. A row is never refused over this: a cell that is empty or names nothing we know
 * leaves the lead without a session, which is what marks it "To ask".
 */
import { programmeName, type InterestChoice } from './intakes';

export interface ImportIntake {
    id: string;
    name: string;
    programmes: Array<{ id: string; package_name: string | null; level_name: string | null }>;
}

export interface ImportInterestColumns {
    intakeHeader: string | null;
    courseHeader: string | null;
}

const norm = (v: string | null | undefined) =>
    (v ?? '').toLowerCase().replace(/[^\p{L}\p{N}]+/gu, '');

const INTAKE_HEADERS = new Set([
    'intake',
    'session',
    'academicyear',
    'admissionsession',
    'admissionyear',
]);
const COURSE_HEADERS = new Set([
    'course',
    'courses',
    'programme',
    'programmes',
    'program',
    'programs',
    'class',
    'interestedin',
    'courseinterestedin',
    'interestedcourse',
]);

/** Columns already used for one of the list's own questions are left to that question. */
export function detectInterestColumns(
    headers: string[],
    taken: Iterable<string> = []
): ImportInterestColumns {
    const used = new Set(taken);
    const free = headers.filter((h) => !used.has(h));
    return {
        intakeHeader: free.find((h) => INTAKE_HEADERS.has(norm(h))) ?? null,
        courseHeader: free.find((h) => COURSE_HEADERS.has(norm(h))) ?? null,
    };
}

/** Several courses in one cell are separated by ";" or "|", in order of preference. */
export function matchCourses(intake: ImportIntake, cell: string): string[] {
    const found: string[] = [];
    for (const part of cell.split(/[;|]/)) {
        const want = norm(part);
        if (!want) continue;
        const full = intake.programmes.filter(
            (p) =>
                norm(programmeName(p)) === want ||
                norm(`${p.package_name ?? ''}${p.level_name ?? ''}`) === want
        );
        // A bare course name is enough when the intake offers that course once.
        const byCourse = intake.programmes.filter((p) => norm(p.package_name) === want);
        const hit = full[0] ?? (byCourse.length === 1 ? byCourse[0] : undefined);
        if (hit && !found.includes(hit.id)) found.push(hit.id);
    }
    return found;
}

/** Empty intakeId means the row goes in with no session of its own. */
export function resolveRowInterest(
    row: Record<string, string | undefined>,
    columns: ImportInterestColumns,
    fileChoice: InterestChoice,
    intakes: ImportIntake[]
): InterestChoice {
    const none: InterestChoice = { intakeId: '', programmeIds: [] };
    let intake = intakes.find((i) => i.id === fileChoice.intakeId);
    const intakeCell = columns.intakeHeader ? (row[columns.intakeHeader] ?? '').trim() : '';
    if (intakeCell) {
        intake = intakes.find((i) => norm(i.name) === norm(intakeCell));
    }
    if (!intake) return none;
    if (!columns.courseHeader) {
        return {
            intakeId: intake.id,
            programmeIds: intake.id === fileChoice.intakeId ? fileChoice.programmeIds : [],
        };
    }
    const programmeIds = matchCourses(intake, row[columns.courseHeader] ?? '');
    return programmeIds.length > 0 ? { intakeId: intake.id, programmeIds } : none;
}
