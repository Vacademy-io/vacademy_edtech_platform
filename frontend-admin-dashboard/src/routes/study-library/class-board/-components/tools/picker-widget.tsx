import { useEffect, useMemo, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { Shuffle, Spinner } from '@phosphor-icons/react';
import { useTranslation } from 'react-i18next';
import { MyButton } from '@/components/design-system/button';
import { Checkbox } from '@/components/ui/checkbox';
import { Textarea } from '@/components/ui/textarea';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import { fetchStudents } from '@/routes/manage-students/students-list/-services/getStudentTable';
import { parseNames, pickName } from '@/components/common/class-board/board-classroom';
import { FloatingPanel } from './floating-panel';

/** One call is enough for a class; a bigger batch picks among its first learners. */
const ROSTER_LIMIT = 500;

function typedKey(packageSessionId: string): string {
    return `vboard.names.${packageSessionId || 'none'}`;
}

/**
 * Picks a learner of the board's batch at random, with a "no repeats" mode
 * (everyone once before anyone twice). The names come from the same list the
 * Students screen shows for this batch; when that cannot be read (or the batch
 * is empty) the teacher can type the names, which stay on this device.
 * Nothing here is saved to the board or shown to learners.
 */
export function PickerWidget({
    packageSessionId,
    onClose,
}: {
    packageSessionId: string;
    onClose: () => void;
}) {
    const { t } = useTranslation('classBoard');
    const instituteId = getCurrentInstituteId() || '';
    const roster = useQuery({
        queryKey: ['CLASS_BOARD_ROSTER', instituteId, packageSessionId],
        queryFn: async (): Promise<string[]> => {
            const page = await fetchStudents({
                pageNo: 0,
                pageSize: ROSTER_LIMIT,
                filters: {
                    institute_ids: [instituteId],
                    package_session_ids: [packageSessionId],
                    statuses: ['ACTIVE'],
                },
            });
            const rows = (page?.content ?? []) as Array<{ full_name?: string | null }>;
            return parseNames(rows.map((row) => row.full_name || '').join('\n'));
        },
        enabled: !!instituteId && !!packageSessionId,
        staleTime: 10 * 60 * 1000,
        retry: false,
        refetchOnWindowFocus: false,
    });

    const [typed, setTyped] = useState('');
    useEffect(() => {
        try {
            setTyped(window.localStorage.getItem(typedKey(packageSessionId)) || '');
        } catch (error) {
            setTyped('');
        }
    }, [packageSessionId]);
    const saveTyped = (value: string) => {
        setTyped(value);
        try {
            window.localStorage.setItem(typedKey(packageSessionId), value);
        } catch (error) {
            // Private mode / full storage: the list just does not persist.
        }
    };

    const fromBatch = roster.data ?? [];
    const useTyped = !roster.isLoading && fromBatch.length === 0;
    const typedNames = useMemo(() => parseNames(typed), [typed]);
    const names = useTyped ? typedNames : fromBatch;

    const [noRepeats, setNoRepeats] = useState(true);
    const [picked, setPicked] = useState<string[]>([]);
    const [current, setCurrent] = useState<string | null>(null);
    const [restarted, setRestarted] = useState(false);

    const pick = () => {
        const result = pickName(names, picked, noRepeats, Math.random);
        setCurrent(result.name);
        setPicked(result.picked);
        setRestarted(result.restarted);
    };
    const left = noRepeats ? Math.max(0, names.length - picked.length) : names.length;

    return (
        <FloatingPanel
            title={t('picker.title')}
            closeLabel={t('picker.close')}
            onClose={onClose}
            initial={{ x: 16, y: 96 }}
            className="w-80"
            testId="board-picker"
        >
            <div className="flex flex-col gap-3">
                <div
                    aria-live="polite"
                    className="flex min-h-24 items-center justify-center rounded-lg bg-primary-50 p-3 text-center text-h2 font-semibold text-primary-500"
                    data-testid="board-picker-name"
                >
                    {roster.isLoading ? (
                        <Spinner size={28} className="animate-spin" />
                    ) : (
                        <span className="break-words">{current ?? t('picker.ready')}</span>
                    )}
                </div>

                {useTyped && (
                    <div className="flex flex-col gap-1">
                        <span className="text-caption text-neutral-500">
                            {t(roster.isError ? 'picker.typeFailed' : 'picker.typeEmpty')}
                        </span>
                        <Textarea
                            value={typed}
                            onChange={(event) => saveTyped(event.target.value)}
                            placeholder={t('picker.typePlaceholder')}
                            aria-label={t('picker.typePlaceholder')}
                            rows={4}
                            className="select-text text-body"
                        />
                    </div>
                )}

                <label className="flex cursor-pointer items-center gap-2 text-body text-neutral-700">
                    <Checkbox
                        checked={noRepeats}
                        onCheckedChange={(value) => {
                            setNoRepeats(value === true);
                            setPicked([]);
                        }}
                    />
                    {t('picker.noRepeats')}
                </label>

                <p className="text-caption text-neutral-500">
                    {names.length === 0
                        ? t('picker.none')
                        : restarted
                          ? t('picker.newRound', { count: names.length })
                          : noRepeats
                            ? t('picker.left', { left, count: names.length })
                            : t('picker.total', { count: names.length })}
                </p>

                <MyButton
                    type="button"
                    buttonType="primary"
                    scale="large"
                    className="h-12 gap-2 sm:min-w-0"
                    disable={names.length === 0}
                    onClick={pick}
                    data-testid="board-picker-pick"
                >
                    <Shuffle size={20} />
                    {current ? t('picker.again') : t('picker.pick')}
                </MyButton>
            </div>
        </FloatingPanel>
    );
}
