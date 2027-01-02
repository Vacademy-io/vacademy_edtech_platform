import { useTranslation } from 'react-i18next';
import { ArrowSquareOut } from '@phosphor-icons/react';
import { Separator } from '@/components/ui/separator';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import { CATALOG_API_DOCS_URL } from '../../-services/catalog-api';
import { WebsitesSection } from './WebsitesSection';
import { PublishableKeysSection } from './PublishableKeysSection';
import { CourseAddressSection } from './CourseAddressSection';
import { SectionCard } from '@/components/design-system/section-card';

/**
 * Settings → Integrations → "Catalogue API & websites" (catalog-api-spec.md §1, §3, §4).
 * An institute's own website lists its published courses and sends enquiries with a
 * publishable key that only works from the websites verified here. Admin-only on the
 * server (the usual institute-access checks); a refused call shows its error inline.
 */
export function CatalogApiCard() {
    const { t } = useTranslation('settingsIntegration');
    const instituteId = getCurrentInstituteId() ?? '';

    return (
        <SectionCard
            title={t('catalogApi.title')}
            description={t('catalogApi.description')}
            actions={
                <a
                    href={CATALOG_API_DOCS_URL}
                    target="_blank"
                    rel="noreferrer"
                    className="flex w-fit items-center gap-1 pt-1 text-caption text-primary-500 underline"
                >
                    {t('catalogApi.docs')}
                    <ArrowSquareOut className="size-3" />
                </a>
            }
            bodyClassName="flex flex-col gap-6"
        >
            <WebsitesSection instituteId={instituteId} />
            <Separator />
            <PublishableKeysSection instituteId={instituteId} />
            <Separator />
            <CourseAddressSection instituteId={instituteId} />
        </SectionCard>
    );
}
