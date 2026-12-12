/**
 * City / state / pincode of a sub-org. They live on the sub-org's own institute
 * row; the API field for the pincode is `pin_code`.
 */
export interface SubOrgLocationValues {
    city: string;
    state: string;
    pincode: string;
}

/** What the institute create / update routes accept for these fields. */
export interface SubOrgLocationPayload {
    city?: string;
    state?: string;
    pin_code?: string;
}

export const EMPTY_SUB_ORG_LOCATION: SubOrgLocationValues = { city: '', state: '', pincode: '' };

const clean = (value: string | null | undefined): string => (value ?? '').trim();

/** Form values from whatever the API returned (missing fields become blank). */
export function toSubOrgLocation(
    source:
        | { city?: string | null; state?: string | null; pincode?: string | null }
        | null
        | undefined
): SubOrgLocationValues {
    return {
        city: clean(source?.city),
        state: clean(source?.state),
        pincode: clean(source?.pincode),
    };
}

/** For create: only the fields the admin filled in. Blank fields are left out. */
export function locationCreatePayload(values: Partial<SubOrgLocationValues>): SubOrgLocationPayload {
    const payload: SubOrgLocationPayload = {};
    const city = clean(values.city);
    const state = clean(values.state);
    const pincode = clean(values.pincode);
    if (city) payload.city = city;
    if (state) payload.state = state;
    if (pincode) payload.pin_code = pincode;
    return payload;
}

/**
 * For edit: only the fields that differ from what was loaded. A field the admin
 * emptied is sent as '' so the stored value is cleared; an untouched field is
 * left out so it is never overwritten.
 */
export function locationUpdatePayload(
    values: SubOrgLocationValues,
    baseline: SubOrgLocationValues
): SubOrgLocationPayload {
    const payload: SubOrgLocationPayload = {};
    if (clean(values.city) !== clean(baseline.city)) payload.city = clean(values.city);
    if (clean(values.state) !== clean(baseline.state)) payload.state = clean(values.state);
    if (clean(values.pincode) !== clean(baseline.pincode)) {
        payload.pin_code = clean(values.pincode);
    }
    return payload;
}
