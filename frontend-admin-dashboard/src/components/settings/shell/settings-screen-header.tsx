import { createContext, useContext, type ReactNode } from 'react';
import { PageHeader } from '@/components/design-system/page-header';

/** What the settings menu calls the open screen. Null when the screen is shown somewhere else. */
export const SettingsScreenName = createContext<string | null>(null);

/** The title of a settings screen made of several blocks, none of which names the whole. */
export function SettingsScreenHeader({ actions }: { actions?: ReactNode }) {
    const name = useContext(SettingsScreenName);
    return name ? <PageHeader title={name} actions={actions} /> : null;
}
