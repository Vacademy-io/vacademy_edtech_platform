import { useTranslation } from 'react-i18next';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import {
    RECORDINGS_CURL_EXAMPLE,
    RECORDINGS_KEYS_QUERY_KEY,
    buildIssueRecordingsKeyPayload,
    fetchRecordingsKeys,
    issueRecordingsKey,
} from '../../-services/recordings-api';
import { ApiKeysSection } from './ApiKeysSection';
import { CopyField } from './CopyField';
import { SectionCard } from '@/components/design-system/section-card';

/**
 * Settings → Integrations → "Recordings API": secret keys an institute's own server uses to
 * list and play its live class recordings. Admin-only on the server.
 */
export function RecordingsApiCard() {
    const { t } = useTranslation('settingsIntegration');
    const instituteId = getCurrentInstituteId() ?? '';

    return (
        <SectionCard
            title={t('recordingsApi.title')}
            description={t('recordingsApi.description')}
            bodyClassName="flex flex-col gap-6"
        >
            <ApiKeysSection
                instituteId={instituteId}
                queryKey={RECORDINGS_KEYS_QUERY_KEY}
                fetchKeys={fetchRecordingsKeys}
                issueKey={issueRecordingsKey}
                validateName={(name) => buildIssueRecordingsKeyPayload(instituteId, name)}
                text={{
                    title: t('recordingsApi.keys.title'),
                    description: t('recordingsApi.keys.description'),
                    empty: t('recordingsApi.keys.empty'),
                    formHeading: t('recordingsApi.keys.formHeading'),
                    namePlaceholder: t('recordingsApi.keys.namePlaceholder'),
                    issuedNote: t('recordingsApi.keys.issuedNote'),
                    revokeDescription: (name) =>
                        t('recordingsApi.keys.revokeDescription', { name }),
                }}
            />
            <CopyField label={t('recordingsApi.example')} value={RECORDINGS_CURL_EXAMPLE} />
        </SectionCard>
    );
}
