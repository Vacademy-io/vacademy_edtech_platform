import { useMemo } from 'react';
import { useTranslation } from 'react-i18next';
import { MultiSelectFilter } from '@/components/shared/leads/multi-select-filter';
import {
    Select,
    SelectContent,
    SelectItem,
    SelectTrigger,
    SelectValue,
} from '@/components/ui/select';

// Radix Select cannot hold an empty value, so "every session" uses a stand-in.
const EVERY_SESSION = '__all__';

interface CollectionDashboardFiltersProps {
    sessionId: string;
    setSessionId: (id: string) => void;
    availableSessions: { id: string; session_name: string }[];
    feeTypeOptions: { id: string; name: string }[];
    selectedFeeTypeIds: string[];
    onFeeTypesChange: (ids: string[]) => void;
}

export const CollectionDashboardFilters = ({
    sessionId,
    setSessionId,
    availableSessions,
    feeTypeOptions,
    selectedFeeTypeIds,
    onFeeTypesChange,
}: CollectionDashboardFiltersProps) => {
    const { t } = useTranslation('financialManagementCollectionDashboardFilters');

    // Every fee plan brings its own "Admission fee", so one name stands for many ids: people
    // pick the name once and get all of them.
    const idsByName = useMemo(() => {
        const byName = new Map<string, string[]>();
        feeTypeOptions.forEach(({ id, name }) => {
            const key = name.trim();
            byName.set(key, [...(byName.get(key) ?? []), id]);
        });
        return byName;
    }, [feeTypeOptions]);
    const names = [...idsByName.keys()].sort((a, b) => a.localeCompare(b));
    const pickedNames = names.filter((name) =>
        idsByName.get(name)?.some((id) => selectedFeeTypeIds.includes(id))
    );

    return (
        <div className="flex flex-wrap items-center gap-2">
            <Select
                value={sessionId || EVERY_SESSION}
                onValueChange={(value) => setSessionId(value === EVERY_SESSION ? '' : value)}
            >
                <SelectTrigger className="w-full sm:w-48" aria-label={t('everySession')}>
                    <SelectValue />
                </SelectTrigger>
                <SelectContent>
                    <SelectItem value={EVERY_SESSION}>{t('everySession')}</SelectItem>
                    {availableSessions.map((session) => (
                        <SelectItem key={session.id} value={session.id}>
                            {session.session_name}
                        </SelectItem>
                    ))}
                </SelectContent>
            </Select>
            {names.length > 0 && (
                <MultiSelectFilter
                    label={t('feeTypes')}
                    placeholder={t('searchFeeTypes')}
                    options={names.map((name) => ({ value: name, label: name }))}
                    selected={pickedNames}
                    onChange={(picked) =>
                        onFeeTypesChange(picked.flatMap((name) => idsByName.get(name) ?? []))
                    }
                />
            )}
        </div>
    );
};
