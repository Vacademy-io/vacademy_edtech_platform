import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { BASE_URL } from '@/constants/urls';
import {
    EVALUATION_API_KEYS_URL,
    MAX_API_KEY_NAME_LENGTH,
    normalizeApiKeyList,
    normalizeIssuedKey,
    type EvaluationApiKey,
    type IssuedEvaluationApiKey,
} from './evaluation-api-keys';

/**
 * Recordings API v1: an institute's own server lists and plays its live class recordings.
 *
 * Keys (vak_class_…, secret) live in the shared admin_core key table under product
 * `live_classes`, self-serve:
 *   POST   /admin-core-service/v1/api-keys {product: 'live_classes', name, expires_at}
 *   GET    /admin-core-service/v1/api-keys?instituteId=&product=live_classes
 *   DELETE /admin-core-service/v1/api-keys/{id}?instituteId=
 */
export const RECORDINGS_PRODUCT = 'live_classes';
export const RECORDINGS_KEYS_QUERY_KEY = 'RECORDINGS_API_KEYS';

/**
 * Clients call api.vacademy.ai (vacademy_devops/vacademy-live-classes-api-ingress.yaml).
 * Other installations have their own keys and no such host, so they show their own backend.
 */
export const recordingsApiBase = (backendUrl: string): string =>
    backendUrl === 'https://backend-stage.vacademy.io'
        ? 'https://api.vacademy.ai/live-classes/v1'
        : `${backendUrl}/admin-core-service/open/live-classes/v1`;

/** Form → POST body. Keys never expire on their own; revoke instead. */
export function buildIssueRecordingsKeyPayload(
    instituteId: string,
    rawName: string
): { institute_id: string; product: string; name: string; expires_at: null } {
    const name = rawName.trim();
    if (!name) throw new Error('name_required');
    if (name.length > MAX_API_KEY_NAME_LENGTH) throw new Error('name_too_long');
    return { institute_id: instituteId, product: RECORDINGS_PRODUCT, name, expires_at: null };
}

export const fetchRecordingsKeys = async (instituteId: string): Promise<EvaluationApiKey[]> => {
    const response = await authenticatedAxiosInstance.get(EVALUATION_API_KEYS_URL, {
        params: { instituteId, product: RECORDINGS_PRODUCT },
    });
    return normalizeApiKeyList(response.data).keys;
};

export const issueRecordingsKey = async (
    instituteId: string,
    name: string
): Promise<IssuedEvaluationApiKey> => {
    const response = await authenticatedAxiosInstance.post(
        EVALUATION_API_KEYS_URL,
        buildIssueRecordingsKeyPayload(instituteId, name),
        { params: { instituteId } }
    );
    const issued = normalizeIssuedKey(response.data);
    if (!issued) throw new Error('issue_response_invalid');
    return issued;
};

/** The first request an institute's server makes, shown in the card. */
export const RECORDINGS_CURL_EXAMPLE = `curl "${recordingsApiBase(BASE_URL)}/recordings?page_size=20" -H "X-API-Key: YOUR_KEY"`;
