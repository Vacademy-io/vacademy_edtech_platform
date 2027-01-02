/**
 * Billing identities: the seller details (name, address, tax number, number series) printed on
 * invoices and receipts.
 *
 * Which one applies to a document, first answer wins: the centre's own identity, else the
 * institute's default identity, else the institute's Invoice Settings.
 *
 * Backend: admin_core_service `features/billing_profile` (BillingProfileController). Every route
 * needs the institute ADMIN role. JSON is snake_case.
 */
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { BILLING_PROFILES_BASE } from '@/constants/urls';

export const BILLING_PROFILES_QUERY_KEY = 'billing-profiles';

export type BillingProfileStatus = 'ACTIVE' | 'INACTIVE';

export interface BillingProfileTaxId {
    label?: string | null;
    value?: string | null;
}

/** A billing identity as the server returns it. */
export interface BillingProfile {
    id: string;
    institute_id?: string | null;
    name: string;
    status?: string | null;
    is_default?: boolean | null;
    display_name?: string | null;
    legal_name?: string | null;
    tax_id_label?: string | null;
    tax_id?: string | null;
    tax_ids?: BillingProfileTaxId[] | null;
    address_line?: string | null;
    city?: string | null;
    state?: string | null;
    state_code?: string | null;
    pin_code?: string | null;
    country?: string | null;
    contact_phone?: string | null;
    contact_email?: string | null;
    website?: string | null;
    number_prefix?: string | null;
    number_start_from?: number | null;
    series_key?: string | null;
    logo_file_id?: string | null;
    footer_text?: string | null;
    terms_text?: string | null;
    bank_details?: string | null;
    offline_payment_modes?: string[] | null;
    centre_ids?: string[] | null;
    documents_issued?: number | null;
    created_at?: string | null;
    updated_at?: string | null;
}

/**
 * What a create or update sends. The server replaces every one of these fields on an update, so
 * a field left out is cleared: always build this from the saved identity (see
 * {@link buildBillingProfilePayload}).
 */
export interface BillingProfileWrite {
    name: string;
    status: BillingProfileStatus;
    is_default: boolean;
    display_name: string | null;
    legal_name: string | null;
    tax_id_label: string | null;
    tax_id: string | null;
    tax_ids: BillingProfileTaxId[] | null;
    address_line: string | null;
    city: string | null;
    state: string | null;
    state_code: string | null;
    pin_code: string | null;
    country: string | null;
    contact_phone: string | null;
    contact_email: string | null;
    website: string | null;
    number_prefix: string | null;
    number_start_from: number;
    logo_file_id: string | null;
    footer_text: string | null;
    terms_text: string | null;
    bank_details: string | null;
    offline_payment_modes: string[];
}

/** The create / edit form. Every text input is a string; blank means "not set". */
export interface BillingProfileFormValues {
    name: string;
    display_name: string;
    legal_name: string;
    contact_phone: string;
    contact_email: string;
    website: string;
    address_line: string;
    city: string;
    state: string;
    state_code: string;
    pin_code: string;
    country: string;
    tax_id_label: string;
    tax_id: string;
    number_prefix: string;
    number_start_from: string;
    footer_text: string;
    terms_text: string;
    bank_details: string;
    offline_payment_modes: string[];
    centre_ids: string[];
    is_default: boolean;
    active: boolean;
}

/** Same rule as the server: up to 24 letters, digits and - / _ . starting with a letter or digit. */
export const NUMBER_PREFIX_PATTERN = /^[A-Za-z0-9][A-Za-z0-9\-/_.]{0,23}$/;

const text = (value: string | null | undefined): string => (typeof value === 'string' ? value : '');

const blankToNull = (value: string | null | undefined): string | null => {
    const trimmed = text(value).trim();
    return trimmed === '' ? null : trimmed;
};

export const isActiveProfile = (profile: Pick<BillingProfile, 'status'>): boolean =>
    (profile.status ?? 'ACTIVE').toUpperCase() !== 'INACTIVE';

/** Upper-cased, trimmed, no blanks, no repeats: how the server stores mode codes. */
export function normaliseModeCodes(
    modes: readonly (string | null | undefined)[] | null | undefined
): string[] {
    const kept: string[] = [];
    for (const mode of modes ?? []) {
        const code = text(mode).trim().toUpperCase();
        if (code && !kept.includes(code)) kept.push(code);
    }
    return kept;
}

/** Whole number ≥ 0; anything else (blank, text, negative) is 0, the server's "no start number". */
export function parseStartNumber(value: string | number | null | undefined): number {
    const n = typeof value === 'number' ? value : Number(text(value).trim());
    return Number.isFinite(n) && n > 0 ? Math.floor(n) : 0;
}

export function toBillingProfileFormValues(
    profile?: BillingProfile | null,
    defaults?: Partial<BillingProfileFormValues>
): BillingProfileFormValues {
    return {
        name: text(profile?.name),
        display_name: text(profile?.display_name),
        legal_name: text(profile?.legal_name),
        contact_phone: text(profile?.contact_phone),
        contact_email: text(profile?.contact_email),
        website: text(profile?.website),
        address_line: text(profile?.address_line),
        city: text(profile?.city),
        state: text(profile?.state),
        state_code: text(profile?.state_code),
        pin_code: text(profile?.pin_code),
        country: text(profile?.country),
        tax_id_label: text(profile?.tax_id_label),
        tax_id: text(profile?.tax_id),
        number_prefix: text(profile?.number_prefix),
        number_start_from: profile?.number_start_from ? String(profile.number_start_from) : '',
        footer_text: text(profile?.footer_text),
        terms_text: text(profile?.terms_text),
        bank_details: text(profile?.bank_details),
        offline_payment_modes: normaliseModeCodes(profile?.offline_payment_modes),
        centre_ids: [...(profile?.centre_ids ?? [])],
        is_default: profile ? profile.is_default === true : false,
        active: profile ? isActiveProfile(profile) : true,
        ...defaults,
    };
}

/**
 * The body of a create / update. Fields the form does not edit (extra tax numbers, the logo) are
 * carried over from the saved identity, because an update replaces everything.
 */
export function buildBillingProfilePayload(
    values: BillingProfileFormValues,
    existing?: BillingProfile | null
): BillingProfileWrite {
    return {
        name: values.name.trim(),
        status: values.active ? 'ACTIVE' : 'INACTIVE',
        is_default: values.is_default,
        display_name: blankToNull(values.display_name),
        legal_name: blankToNull(values.legal_name),
        tax_id_label: blankToNull(values.tax_id_label),
        tax_id: blankToNull(values.tax_id),
        tax_ids: existing?.tax_ids ?? null,
        address_line: blankToNull(values.address_line),
        city: blankToNull(values.city),
        state: blankToNull(values.state),
        state_code: blankToNull(values.state_code),
        pin_code: blankToNull(values.pin_code),
        country: blankToNull(values.country),
        contact_phone: blankToNull(values.contact_phone),
        contact_email: blankToNull(values.contact_email),
        website: blankToNull(values.website),
        number_prefix: blankToNull(values.number_prefix),
        number_start_from: parseStartNumber(values.number_start_from),
        logo_file_id: existing?.logo_file_id ?? null,
        footer_text: blankToNull(values.footer_text),
        terms_text: blankToNull(values.terms_text),
        bank_details: blankToNull(values.bank_details),
        offline_payment_modes: normaliseModeCodes(values.offline_payment_modes),
    };
}

/** The saved identity sent back unchanged except for `overrides` (e.g. "make this the default"). */
export function toBillingProfileWrite(
    profile: BillingProfile,
    overrides: Partial<BillingProfileWrite> = {}
): BillingProfileWrite {
    return {
        ...buildBillingProfilePayload(toBillingProfileFormValues(profile), profile),
        ...overrides,
    };
}

export interface CentreAssignmentPlan {
    /** Centres to point at this identity (a centre that used another one moves here). */
    assign: string[];
    /** Centres that stop using an identity of their own and fall back to the default. */
    unassign: string[];
}

/** What changed between the centres saved on an identity and the centres picked in the form. */
export function planCentreAssignments(
    before: readonly string[] | null | undefined,
    after: readonly string[] | null | undefined
): CentreAssignmentPlan {
    const was = new Set((before ?? []).filter(Boolean));
    const now = new Set((after ?? []).filter(Boolean));
    return {
        assign: [...now].filter((id) => !was.has(id)),
        unassign: [...was].filter((id) => !now.has(id)),
    };
}

/** centre id → the identity it is assigned to. */
export function centreOwners(profiles: readonly BillingProfile[]): Record<string, BillingProfile> {
    const owners: Record<string, BillingProfile> = {};
    for (const profile of profiles) {
        for (const centreId of profile.centre_ids ?? []) {
            if (centreId) owners[centreId] = profile;
        }
    }
    return owners;
}

/** The message the server sent with a refusal (e.g. "prefix already used"), if any. */
export function billingProfileErrorMessage(error: unknown): string | null {
    const data = (error as { response?: { data?: unknown } } | null)?.response?.data;
    if (typeof data === 'string' && data.trim()) return data.trim();
    const message = (data as { message?: unknown; ex?: unknown } | null | undefined)?.message;
    if (typeof message === 'string' && message.trim()) return message.trim();
    const ex = (data as { ex?: unknown } | null | undefined)?.ex;
    return typeof ex === 'string' && ex.trim() ? ex.trim() : null;
}

// ── API ──────────────────────────────────────────────────────────────────────

export const listBillingProfiles = async (instituteId: string): Promise<BillingProfile[]> => {
    const res = await authenticatedAxiosInstance.get(BILLING_PROFILES_BASE, {
        params: { instituteId },
    });
    return Array.isArray(res.data) ? res.data : [];
};

export const createBillingProfile = async (
    instituteId: string,
    body: BillingProfileWrite
): Promise<BillingProfile> => {
    const res = await authenticatedAxiosInstance.post(BILLING_PROFILES_BASE, body, {
        params: { instituteId },
    });
    return res.data;
};

export const updateBillingProfile = async (
    instituteId: string,
    profileId: string,
    body: BillingProfileWrite
): Promise<BillingProfile> => {
    const res = await authenticatedAxiosInstance.put(
        `${BILLING_PROFILES_BASE}/${encodeURIComponent(profileId)}`,
        body,
        { params: { instituteId } }
    );
    return res.data;
};

export const deleteBillingProfile = async (
    instituteId: string,
    profileId: string
): Promise<void> => {
    await authenticatedAxiosInstance.delete(
        `${BILLING_PROFILES_BASE}/${encodeURIComponent(profileId)}`,
        { params: { instituteId } }
    );
};

export const assignBillingProfileToCentre = async (
    instituteId: string,
    profileId: string,
    centreId: string
): Promise<void> => {
    await authenticatedAxiosInstance.put(
        `${BILLING_PROFILES_BASE}/${encodeURIComponent(profileId)}/centres/${encodeURIComponent(centreId)}`,
        null,
        { params: { instituteId } }
    );
};

export const unassignBillingProfileFromCentre = async (
    instituteId: string,
    centreId: string
): Promise<void> => {
    await authenticatedAxiosInstance.delete(
        `${BILLING_PROFILES_BASE}/centres/${encodeURIComponent(centreId)}`,
        { params: { instituteId } }
    );
};

/**
 * Applies a centre plan one call at a time and reports the centres that could not be changed, so
 * a single failure does not hide the ones that worked.
 */
export async function applyCentreAssignments(
    instituteId: string,
    profileId: string,
    plan: CentreAssignmentPlan
): Promise<{ failed: string[] }> {
    const failed: string[] = [];
    for (const centreId of plan.assign) {
        try {
            await assignBillingProfileToCentre(instituteId, profileId, centreId);
        } catch {
            failed.push(centreId);
        }
    }
    for (const centreId of plan.unassign) {
        try {
            await unassignBillingProfileFromCentre(instituteId, centreId);
        } catch {
            failed.push(centreId);
        }
    }
    return { failed };
}
