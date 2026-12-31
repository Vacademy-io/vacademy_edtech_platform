import { Suspense } from 'react';
import { useTranslation } from 'react-i18next';
import { DashboardLoader } from '@/components/core/dashboard-loader';
import ThemeEditor from './ThemeEditor';
import { PageHeader } from '@/components/design-system/page-header';

/**
 * Settings > Appearance — the canonical home for institute theming (brand
 * color, font, page background, accent colors, sidebar). Wraps the shared
 * ThemeEditor; the profile "Change Theme" button deep-links here so there's a
 * single implementation. `isTab` is the shared settings-tab prop (unused —
 * this card is only ever rendered inside the settings tab shell).
 */
const AppearanceSettings = ({ isTab: _isTab = true }: { isTab?: boolean }) => {
    const { t } = useTranslation('settingsAppearance');
    return (
        <div className="flex flex-col gap-6">
            <PageHeader title={t('title')} description={t('description')} />
            <Suspense fallback={<DashboardLoader />}>
                <ThemeEditor />
            </Suspense>
        </div>
    );
};

export default AppearanceSettings;
