import axios from 'axios';
import { GET_PRODUCT_PAGE_BY_CODE } from '@/constants/urls';

/**
 * The open by-code endpoint can answer in a compact shape (`compact=true`): each distinct
 * payment plan once in `payment_plans` (mappings point at it by `payment_plan_ref`), and a
 * custom field that is on every invite sends `applies_to_all` with an empty invite list. On a
 * page selling 1,600 courses that is 2.16 MB down to about 1.2 MB.
 *
 * Everything downstream reads the original shape (`mapping.payment_plan`,
 * `field.enroll_invite_ids`), so the response is expanded straight after the fetch and no
 * component needs to know. A response that is not compact (an older backend, which ignores
 * the flag) has no `payment_plans` and passes through untouched.
 */
type Json = Record<string, unknown>;

export function expandCompactProductPage<T>(data: T): T {
    if (!data || typeof data !== 'object') return data;
    const page = data as unknown as Json;
    const plans = page.payment_plans;
    if (!Array.isArray(plans)) return data;

    const rawMappings = Array.isArray(page.mappings) ? (page.mappings as Json[]) : [];
    const mappings = rawMappings.map((m) => {
        if (!m || typeof m !== 'object' || !('payment_plan_ref' in m)) return m;
        const { payment_plan_ref: ref, ...rest } = m;
        const plan = typeof ref === 'number' ? plans[ref] : undefined;
        // A copy per mapping, as the full response gave each its own object.
        return { ...rest, payment_plan: plan && typeof plan === 'object' ? { ...plan } : null };
    });

    const pageInvites = [
        ...new Set(
            rawMappings
                .map((m) => m?.enroll_invite_id)
                .filter((id): id is string => typeof id === 'string')
        ),
    ];
    const rawFields = Array.isArray(page.aggregated_custom_fields)
        ? (page.aggregated_custom_fields as Json[])
        : page.aggregated_custom_fields;
    const fields = Array.isArray(rawFields)
        ? rawFields.map((f) => {
              if (!f || typeof f !== 'object' || !('applies_to_all' in f)) return f;
              const { applies_to_all: all, ...rest } = f;
              return all === true ? { ...rest, enroll_invite_ids: [...pageInvites] } : rest;
          })
        : rawFields;

    const { payment_plans: _plans, ...rest } = page;
    void _plans;
    return { ...rest, mappings, aggregated_custom_fields: fields } as unknown as T;
}

/** Fetches a product page by code in the compact shape and returns it in the full one. */
export const fetchProductPageByCode = async <T = unknown>(
    code: string,
    instituteId: string
): Promise<T> => {
    const response = await axios.get<T>(GET_PRODUCT_PAGE_BY_CODE(code, instituteId), {
        params: { compact: true },
    });
    return expandCompactProductPage(response.data);
};
