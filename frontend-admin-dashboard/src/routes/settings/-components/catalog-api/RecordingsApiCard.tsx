import { useTranslation } from 'react-i18next';
import { VideoCamera } from '@phosphor-icons/react';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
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

/**
 * Settings → Integrations → "Recordings API": secret keys an institute's own server uses to
 * list and play its live class recordings. Admin-only on the server.
 */
export function RecordingsApiCard() {
    const { t } = useTranslation('settingsIntegration');
    const instituteId = getCurrentInstituteId() ?? '';

    return (
        <Card>
            <CardHeader className="pb-3">
                <CardTitle className="flex items-center gap-2 text-base">
                    <VideoCamera className="size-4 text-primary-500" />
                    {t('recordingsApi.title')}
                </CardTitle>
                <CardDescription>{t('recordingsApi.description')}</CardDescription>
            </CardHeader>
            <CardContent className="flex flex-col gap-6">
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
            </CardContent>
        </Card>
    );
}
