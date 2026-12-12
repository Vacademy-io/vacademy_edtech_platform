/**
 * Intakes: a session taking new people ("2027-28 admissions"), the courses on offer in it, and which
 * of them each lead asked about. An institute with no intake sees nothing of this on its lead screens.
 */
import { useMemo } from 'react';
import { useQuery } from '@tanstack/react-query';
import { BASE_URL } from '@/constants/urls';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import type { MultiSelectOption } from '@/components/shared/leads/multi-select-filter';

const BASE = `${BASE_URL}/admin-core-service/v1/intakes`;

export interface IntakeProgramme {
    id: string;
    package_id: string;
    package_name: string | null;
    level_id: string;
    level_name: string | null;
    seats: number | null;
    people: number | null;
}

/** flow_id null = people cannot apply to this intake. */
export interface IntakeApplications {
    flow_id: string | null;
    max_choices: number | null;
    fill_online: boolean;
}

export interface Intake {
    id: string;
    name: string;
    session_id: string | null;
    session_name: string | null;
    sub_org_id: string | null;
    opens_on: string | null;
    closes_on: string | null;
    status: 'ACTIVE' | 'ARCHIVED';
    /** Null when the caller may not see every lead of the institute. */
    people: number | null;
    undecided: number | null;
    programmes: IntakeProgramme[];
    lead_lists: Array<{ id: string; name: string }>;
    applications: IntakeApplications | null;
}

export interface SaveIntake {
    name: string;
    session_id: string | null;
    sub_org_id: string | null;
    opens_on: string | null;
    closes_on: string | null;
    status?: Intake['status'];
    programmes: Array<{ package_id: string; level_id: string; seats: number | null }>;
    /** Left out = unchanged. */
    applications?: IntakeApplications | null;
}

export interface LeadListIntake {
    intake_id: string | null;
    ask_visitor: boolean;
    max_choices: number;
    programme_ids: string[];
    apply_to_existing: boolean;
}

/** What one lead asked about, first choice first. No programmes = only the intake is known. */
export interface LeadInterest {
    response_id: string;
    intake_id: string;
    intake_name: string;
    programmes: Array<{ id: string; package_name: string | null; level_name: string | null }>;
}

export interface InterestChoice {
    intakeId: string;
    programmeIds: string[];
}

export const intakesKey = (instituteId: string) => ['intakes', instituteId];
export const leadListIntakeKey = (audienceId: string) => ['lead-list-intake', audienceId];

const params = (instituteId: string) => ({ params: { instituteId } });

export const createIntake = (instituteId: string, body: SaveIntake) =>
    authenticatedAxiosInstance.post(BASE, body, params(instituteId));
export const updateIntake = (intakeId: string, body: SaveIntake) =>
    authenticatedAxiosInstance.put(`${BASE}/${intakeId}`, body);
export const fetchLeadListIntake = async (audienceId: string): Promise<LeadListIntake> =>
    (await authenticatedAxiosInstance.get(`${BASE}/lead-lists/${audienceId}`)).data;
export const saveLeadListIntake = (audienceId: string, body: LeadListIntake) =>
    authenticatedAxiosInstance.put(`${BASE}/lead-lists/${audienceId}`, body);
export const fetchPersonInterests = async (
    instituteId: string,
    userId: string
): Promise<LeadInterest[]> =>
    (await authenticatedAxiosInstance.get(`${BASE}/people/${userId}`, params(instituteId))).data;
export const setLeadInterest = (
    instituteId: string,
    responseIds: string[],
    choice: InterestChoice
) =>
    authenticatedAxiosInstance.put(
        `${BASE}/leads`,
        {
            response_ids: responseIds,
            intake_id: choice.intakeId || null,
            programme_ids: choice.programmeIds,
        },
        params(instituteId)
    );

export function useIntakes(instituteId: string | undefined) {
    const query = useQuery({
        queryKey: intakesKey(instituteId ?? ''),
        queryFn: async (): Promise<Intake[]> =>
            (await authenticatedAxiosInstance.get(BASE, params(instituteId ?? ''))).data,
        enabled: !!instituteId,
        staleTime: 5 * 60 * 1000,
        retry: 1,
    });
    const active = useMemo(
        () => (query.data ?? []).filter((i) => i.status === 'ACTIVE'),
        [query.data]
    );
    return { ...query, intakes: query.data ?? [], active };
}

/** "CBSE · Class 6". A course without levels carries one called "DEFAULT", which is never shown. */
export function programmeName(p: {
    package_name?: string | null;
    level_name?: string | null;
}): string {
    const level = p.level_name?.trim();
    return [p.package_name?.trim(), level && !/^default$/i.test(level) ? level : '']
        .filter(Boolean)
        .join(' · ');
}

export type IntakeState = 'open' | 'upcoming' | 'closed' | 'archived';

/** Worked out from the dates, so nobody has to remember to open or close an intake. */
export function intakeState(
    intake: Pick<Intake, 'status' | 'opens_on' | 'closes_on'>,
    today: string
): IntakeState {
    if (intake.status === 'ARCHIVED') return 'archived';
    if (intake.opens_on && today < intake.opens_on) return 'upcoming';
    if (intake.closes_on && today > intake.closes_on) return 'closed';
    return 'open';
}

/**
 * Intakes whose closing date has passed with nothing after them: the ones to copy to next year.
 * An intake counts as followed when another live intake of the same centre closes later, or has no end.
 */
export function intakesToRollOver(intakes: Intake[], today: string): Intake[] {
    const live = intakes.filter((i) => i.status === 'ACTIVE');
    return live.filter((intake) => {
        if (!intake.closes_on || intake.closes_on >= today) return false;
        return !live.some(
            (other) =>
                other.id !== intake.id &&
                (other.sub_org_id ?? '') === (intake.sub_org_id ?? '') &&
                (!other.closes_on || other.closes_on > intake.closes_on!)
        );
    });
}

/** yyyy-mm-dd in the viewer's own time zone. */
export function localToday(now = new Date()): string {
    const two = (n: number) => String(n).padStart(2, '0');
    return `${now.getFullYear()}-${two(now.getMonth() + 1)}-${two(now.getDate())}`;
}

/** Every year in the name moves on by one: "2027-28 admissions" becomes "2028-29 admissions". */
export function nextYearName(name: string): string {
    return name.replace(
        /\b(20\d{2})(?:(\s*[-–/]\s*)(20\d{2}|\d{2})(?!\d))?/g,
        (_, year: string, dash?: string, end?: string) => {
            const next = String(Number(year) + 1);
            if (!dash || !end) return next;
            const to =
                end.length === 4
                    ? String(Number(end) + 1)
                    : String((Number(end) + 1) % 100).padStart(2, '0');
            return next + dash + to;
        }
    );
}

/** The same day a year later; 29 February becomes the 28th. */
export function nextYearDate(date: string | null): string | null {
    if (!date) return null;
    const [year, month, day] = date.split('-');
    return `${Number(year) + 1}-${month}-${month === '02' && day === '29' ? '28' : day}`;
}

// ── Lead filter: one list of values, "under" their intake in the dropdown ───────────────────

const UNDECIDED_SUFFIX = ':undecided';

/** Leads that carry no session or course at all. Chosen on its own. */
export const NO_INTAKE = '__none__';

export function intakeFilterOptions(
    intakes: Intake[],
    undecidedLabel: string,
    noneLabel?: string
): MultiSelectOption[] {
    return [
        ...(noneLabel ? [{ value: NO_INTAKE, label: noneLabel }] : []),
        ...intakeOptions(intakes, undecidedLabel),
    ];
}

function intakeOptions(intakes: Intake[], undecidedLabel: string): MultiSelectOption[] {
    return intakes.flatMap((i) => [
        { value: i.id, label: i.name },
        ...i.programmes.map((p) => ({ value: p.id, label: programmeName(p), parent: i.id })),
        { value: i.id + UNDECIDED_SUFFIX, label: undecidedLabel, parent: i.id },
    ]);
}

export const undecidedValue = (intakeId: string) => intakeId + UNDECIDED_SUFFIX;

export interface LeadIntakeFilter {
    intake_ids: string[];
    programme_ids: string[];
    undecided_intake_ids: string[];
    without_intake?: boolean;
}

/** Undefined when nothing is picked. Values of intakes not loaded yet count as programmes. */
export function toIntakeFilter(values: string[], intakes: Intake[]): LeadIntakeFilter | undefined {
    if (values.length === 0) return undefined;
    if (values.includes(NO_INTAKE)) {
        return {
            intake_ids: [],
            programme_ids: [],
            undecided_intake_ids: [],
            without_intake: true,
        };
    }
    const intakeIds = new Set(intakes.map((i) => i.id));
    const decided = values.filter((v) => !v.endsWith(UNDECIDED_SUFFIX));
    return {
        intake_ids: decided.filter((v) => intakeIds.has(v)),
        programme_ids: decided.filter((v) => !intakeIds.has(v)),
        undecided_intake_ids: values
            .filter((v) => v.endsWith(UNDECIDED_SUFFIX))
            .map((v) => v.slice(0, -UNDECIDED_SUFFIX.length)),
    };
}
