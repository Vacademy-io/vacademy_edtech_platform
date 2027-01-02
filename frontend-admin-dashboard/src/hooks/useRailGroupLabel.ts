import { useCallback } from 'react';
import { useTranslation } from 'react-i18next';
import { StorageKey } from '@/constants/storage/storage';
import { getActiveLocale } from '@/lib/formatters';
import { railGroupLabelKey, resolveGroup } from '@/lib/capabilities/rail-groups';
import { defaultNamingSettings, type NamingSettingsType } from '@/routes/settings/-constants/terms';
import { useNamingSettingsVersion } from '@/hooks/useNamingSettingsVersion';

/** Naming Settings key of a rail group: CRM → RailGroupCrm, ADMISSIONS → RailGroupAdmissions. */
export function railGroupNamingKey(group: string): string {
    const id = resolveGroup(group).toLowerCase();
    return `RailGroup${id.charAt(0).toUpperCase()}${id.slice(1)}`;
}

const readNaming = (): NamingSettingsType[] => {
    try {
        const parsed = JSON.parse(localStorage.getItem(StorageKey.NAMING_SETTINGS) || '[]');
        return Array.isArray(parsed) ? parsed : [];
    } catch {
        return [];
    }
};

/**
 * The institute's own name for a rail group, or null when it kept the default.
 * A saved value equal to the English default counts as "kept" (Naming Settings
 * saves every row), so untouched institutes still get the translated label.
 */
export function customRailGroupName(
    group: string,
    naming: NamingSettingsType[] = readNaming(),
    locale: string = getActiveLocale()
): string | null {
    const key = railGroupNamingKey(group);
    const row = naming.find((n) => n.key === key);
    if (!row) return null;
    const localized = row.locales?.[locale]?.customValue?.trim();
    if (localized) return localized;
    const value = row.customValue?.trim();
    const fallback = defaultNamingSettings.find((d) => d.key === key)?.systemValue;
    return value && value !== fallback ? value : null;
}

/** `(group) => label` for the rail, search, flyout and Display Settings. */
export function useRailGroupLabel(): (group: string) => string {
    const { t } = useTranslation('categoryRail');
    const version = useNamingSettingsVersion();
    return useCallback(
        (group: string) => customRailGroupName(group) ?? t(railGroupLabelKey(group)),
        // eslint-disable-next-line react-hooks/exhaustive-deps -- version re-reads the cache
        [t, version]
    );
}
