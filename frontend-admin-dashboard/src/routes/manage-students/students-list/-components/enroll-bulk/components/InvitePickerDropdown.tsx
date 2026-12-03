import { useTranslation } from 'react-i18next';
import {
    SearchableSelect,
    type SearchableSelectOption,
} from '@/components/design-system/searchable-select';
import {
    findAutoInvite,
    isSelectableInvite,
    useInvitesForPackageSession,
} from '../../../-hooks/useInvitesForPackageSession';

const AUTO = '__auto__';

/** Every typed word must appear in the invite's name, code or tag, in any order. */
const matchAllWords = (label: string, search: string, keywords?: string[]) => {
    const haystack = [label, ...(keywords ?? [])].join(' ').toLowerCase();
    const words = search.toLowerCase().split(/\s+/).filter(Boolean);
    return words.every((word) => haystack.includes(word)) ? 1 : 0;
};

interface Props {
    instituteId: string;
    packageSessionId: string;
    /** Null = Auto mode; the invite Auto resolves to is shown as selected. */
    value: string | null;
    onValueChange: (inviteId: string | null, inviteName: string | undefined) => void;
}

export const InvitePickerDropdown = ({
    instituteId,
    packageSessionId,
    value,
    onValueChange,
}: Props) => {
    const { t } = useTranslation('manageStudentsInvitePickerDropdown');
    const { data, isLoading } = useInvitesForPackageSession({
        instituteId,
        packageSessionId,
        enabled: !!instituteId && !!packageSessionId,
    });

    if (isLoading) {
        return (
            <div className="flex h-9 items-center rounded-md border border-neutral-200 bg-neutral-50 px-3 text-xs text-neutral-400">
                {t('loading')}
            </div>
        );
    }

    const invites = (data ?? []).filter(isSelectableInvite);
    const autoInvite = findAutoInvite(invites).invite;
    // The invite Auto mode uses goes first.
    const ordered = autoInvite
        ? [autoInvite, ...invites.filter((i) => i.id !== autoInvite.id)]
        : invites;

    const nameKey = (name: string) => name.trim().toLowerCase();
    const nameCounts = new Map<string, number>();
    ordered.forEach((i) =>
        nameCounts.set(nameKey(i.name), (nameCounts.get(nameKey(i.name)) ?? 0) + 1)
    );

    const options: SearchableSelectOption[] = ordered.map((invite) => ({
        value: invite.id,
        // The list keys rows by label, so same-named invites need their code in it.
        label:
            (nameCounts.get(nameKey(invite.name)) ?? 0) > 1 && invite.invite_code
                ? `${invite.name} (${invite.invite_code})`
                : invite.name,
        description: [invite.tag, invite.invite_code].filter(Boolean).join(' · '),
        keywords: [invite.invite_code, invite.tag ?? ''].filter(Boolean),
    }));
    // With nothing to preselect, Auto stays its own entry.
    if (!autoInvite) {
        options.unshift({
            value: AUTO,
            label: t('autoResolveOption'),
            description: invites.length === 0 ? t('emptyState') : undefined,
        });
    }

    const selected = value ?? autoInvite?.id ?? AUTO;

    return (
        <SearchableSelect
            options={options}
            value={selected}
            onChange={(next) => {
                if (next === selected) return;
                // Picking the preselected invite again means going back to Auto.
                if (next === AUTO || next === autoInvite?.id) {
                    onValueChange(null, undefined);
                } else {
                    onValueChange(next, invites.find((i) => i.id === next)?.name);
                }
            }}
            placeholder={t('placeholder')}
            searchPlaceholder={t('searchPlaceholder')}
            emptyText={t('noSearchResults')}
            filter={matchAllWords}
            // Both callers sit inside a dialog: a portalled list could not be scrolled.
            portal={false}
            triggerClassName="w-full"
        />
    );
};
