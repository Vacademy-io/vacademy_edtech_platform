import { Trans, useTranslation } from 'react-i18next';
import { LayoutContainer } from '@/components/common/layout-container/layout-container';
import { EmptyState } from '@/components/design-system/empty-state';
import { PageHeader } from '@/components/design-system/page-header';

interface Props {
    /** The page's own name, as in the menu. */
    pageTitle: string;
    title: string;
    settingsLabel: string;
}

/**
 * Render this when a route is being visited but its display-settings flag
 * is off. The route file imports this and short-circuits its own render so
 * a direct URL hit (deep link, browser refresh, bookmark) cannot expose a
 * feature the institute hasn't opted into.
 */
export function FeatureDisabledNotice({ pageTitle, title, settingsLabel }: Props) {
    const { t } = useTranslation('counsellorsFeatureDisabledNotice');
    return (
        <LayoutContainer>
            <PageHeader title={pageTitle} />
            <EmptyState
                title={title}
                description={
                    <Trans
                        t={t}
                        i18nKey="disabledMessage"
                        values={{ settingsLabel }}
                        components={{ bold: <span className="font-medium" /> }}
                    />
                }
            />
        </LayoutContainer>
    );
}
