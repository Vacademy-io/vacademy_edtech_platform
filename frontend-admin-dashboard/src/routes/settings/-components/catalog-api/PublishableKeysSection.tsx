import { useTranslation } from 'react-i18next';
import { useQuery } from '@tanstack/react-query';
import { Info } from '@phosphor-icons/react';
import {
    CATALOG_KEYS_QUERY_KEY,
    CATALOG_WEBSITES_QUERY_KEY,
    buildIssueCatalogKeyPayload,
    fetchCatalogKeys,
    fetchWebsites,
    issueCatalogKey,
} from '../../-services/catalog-api';
import { ApiKeysSection } from './ApiKeysSection';

/** "Publishable API keys" (vak_pub_…, product `catalog`). */
export function PublishableKeysSection({ instituteId }: { instituteId: string }) {
    const { t } = useTranslation('settingsIntegration');

    // Same query as the websites section (deduplicated): only used for the hint below.
    const websitesQuery = useQuery({
        queryKey: [CATALOG_WEBSITES_QUERY_KEY, instituteId],
        queryFn: () => fetchWebsites(instituteId),
        enabled: Boolean(instituteId),
        staleTime: 60_000,
        retry: false,
    });
    const noVerifiedWebsite =
        websitesQuery.isSuccess && !websitesQuery.data.some((w) => w.status === 'VERIFIED');

    return (
        <ApiKeysSection
            instituteId={instituteId}
            queryKey={CATALOG_KEYS_QUERY_KEY}
            fetchKeys={fetchCatalogKeys}
            issueKey={issueCatalogKey}
            validateName={(name) => buildIssueCatalogKeyPayload(instituteId, name)}
            text={{
                title: t('catalogApi.keys.title'),
                description: t('catalogApi.keys.description'),
                empty: t('catalogApi.keys.empty'),
                formHeading: t('catalogApi.keys.form.heading'),
                namePlaceholder: t('catalogApi.keys.form.namePlaceholder'),
                issuedNote: t('catalogApi.keys.issued.note'),
                revokeDescription: (name) =>
                    t('catalogApi.keys.revokeConfirm.description', { name }),
            }}
            notice={
                noVerifiedWebsite && (
                    <div className="flex items-start gap-2 rounded-md border border-neutral-200 bg-neutral-50 p-3 text-caption text-neutral-700">
                        <Info className="mt-0.5 size-4 shrink-0" />
                        <span>{t('catalogApi.keys.needsWebsite')}</span>
                    </div>
                )
            }
        />
    );
}
