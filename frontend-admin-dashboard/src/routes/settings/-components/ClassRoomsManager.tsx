import { useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { PencilSimple, Plus, Trash } from '@phosphor-icons/react';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import { MyButton } from '@/components/design-system/button';
import { MyDialog } from '@/components/design-system/dialog';
import { MyInput } from '@/components/design-system/input';
import { SearchableSelect } from '@/components/design-system/searchable-select';
import {
    AlertDialog,
    AlertDialogAction,
    AlertDialogCancel,
    AlertDialogContent,
    AlertDialogDescription,
    AlertDialogFooter,
    AlertDialogHeader,
    AlertDialogTitle,
} from '@/components/ui/alert-dialog';
import { Skeleton } from '@/components/ui/skeleton';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import { useBranches } from '@/routes/study-library/live-session/-components/classes/useBranches';
import {
    apiMessage,
    deleteVenue,
    getVenues,
    saveVenue,
    venuesKey,
    type ClassVenue,
} from '@/services/class-timetable';

type Field = 'name' | 'building' | 'floor' | 'capacity' | 'latitude' | 'longitude' | 'radiusM';
const FIELDS: Field[] = [
    'name',
    'building',
    'floor',
    'capacity',
    'latitude',
    'longitude',
    'radiusM',
];
const NUMBERS = new Set<Field>(['capacity', 'latitude', 'longitude', 'radiusM']);

interface Draft {
    venue: ClassVenue;
    text: Record<Field, string>;
}

const toDraft = (venue: ClassVenue): Draft => ({
    venue,
    text: Object.fromEntries(FIELDS.map((f) => [f, String(venue[f] ?? '')])) as Draft['text'],
});

/** Rooms, halls and labs. Saved at once, apart from the settings page's own Save button. */
export function ClassRoomsManager() {
    const { t } = useTranslation('classTimetable');
    const queryClient = useQueryClient();
    const instituteId = getCurrentInstituteId() ?? '';
    const [draft, setDraft] = useState<Draft | null>(null);
    const [deleting, setDeleting] = useState<ClassVenue | null>(null);
    const branches = useBranches();

    const rooms = useQuery({
        queryKey: venuesKey(instituteId),
        queryFn: () => getVenues(instituteId),
        enabled: !!instituteId,
    });

    const done = (message: string) => {
        toast.success(message);
        setDraft(null);
        setDeleting(null);
        queryClient.invalidateQueries({ queryKey: venuesKey(instituteId) });
    };
    const failed = (error: unknown) => toast.error(apiMessage(error) ?? t('common.failed'));

    const save = useMutation({
        mutationFn: ({ venue, text }: Draft) => {
            const values = Object.fromEntries(
                FIELDS.map((f) => {
                    const value = text[f].trim();
                    return [f, value === '' ? null : NUMBERS.has(f) ? Number(value) : value];
                })
            );
            return saveVenue(instituteId, { ...venue, ...values } as ClassVenue);
        },
        onSuccess: () => done(t('rooms.saved')),
        onError: failed,
    });
    const remove = useMutation({
        mutationFn: (venue: ClassVenue) => deleteVenue(instituteId, venue.id ?? ''),
        onSuccess: () => done(t('rooms.deleted')),
        onError: failed,
    });

    const invalid =
        !draft?.text.name.trim() ||
        FIELDS.some((f) => NUMBERS.has(f) && Number.isNaN(Number(draft?.text[f] ?? '')));

    return (
        <div className="flex flex-col gap-3">
            <div className="flex flex-wrap items-center justify-between gap-2">
                <div>
                    <div className="text-subtitle text-neutral-700">{t('rooms.title')}</div>
                    <p className="text-caption text-neutral-500">{t('rooms.description')}</p>
                </div>
                <MyButton
                    type="button"
                    buttonType="secondary"
                    onClick={() => setDraft(toDraft({ name: '' }))}
                >
                    <Plus className="me-1" /> {t('rooms.add')}
                </MyButton>
            </div>

            {rooms.isLoading ? (
                <Skeleton className="h-24 rounded-md" />
            ) : rooms.isError ? (
                <p className="text-body text-danger-600">{t('rooms.loadFailed')}</p>
            ) : !rooms.data?.length ? (
                <p className="rounded-md border border-dashed border-neutral-300 p-4 text-center text-body text-neutral-500">
                    {t('rooms.empty')}
                </p>
            ) : (
                <ul className="divide-y divide-neutral-100 rounded-md border border-neutral-200">
                    {rooms.data.map((room) => (
                        <li key={room.id} className="flex items-center gap-3 px-4 py-2">
                            <div className="min-w-0 flex-1">
                                <div className="truncate text-body text-neutral-700">
                                    {room.name}
                                </div>
                                <div className="truncate text-caption text-neutral-500">
                                    {[
                                        branches.hasBranches && branches.nameOf(room.subOrgId),
                                        room.building,
                                        // "2" needs the word, "Ground" does not.
                                        room.floor && /^-?\d+$/.test(room.floor)
                                            ? t('rooms.floorLabel', { floor: room.floor })
                                            : room.floor,
                                        room.capacity && t('rooms.seats', { count: room.capacity }),
                                    ]
                                        .filter(Boolean)
                                        .join(' · ')}
                                </div>
                            </div>
                            <MyButton
                                type="button"
                                buttonType="text"
                                layoutVariant="icon"
                                aria-label={t('rooms.edit', { name: room.name })}
                                onClick={() => setDraft(toDraft(room))}
                            >
                                <PencilSimple />
                            </MyButton>
                            <MyButton
                                type="button"
                                buttonType="text"
                                layoutVariant="icon"
                                aria-label={t('rooms.delete', { name: room.name })}
                                onClick={() => setDeleting(room)}
                            >
                                <Trash />
                            </MyButton>
                        </li>
                    ))}
                </ul>
            )}

            <MyDialog
                open={!!draft}
                onOpenChange={(open) => !open && setDraft(null)}
                heading={draft?.venue.id ? t('rooms.editTitle') : t('rooms.add')}
                footer={
                    <MyButton
                        type="button"
                        disable={invalid || save.isPending}
                        onClick={() => draft && save.mutate(draft)}
                    >
                        {t('common.save')}
                    </MyButton>
                }
            >
                {draft && (
                    <div className="flex flex-col gap-4">
                        <div className="grid gap-4 sm:grid-cols-2">
                            {FIELDS.map((field) => (
                                <MyInput
                                    key={field}
                                    inputType={NUMBERS.has(field) ? 'number' : 'text'}
                                    label={t(`rooms.field.${field}`)}
                                    required={field === 'name'}
                                    input={draft.text[field]}
                                    onChangeFunction={(e) =>
                                        setDraft({
                                            ...draft,
                                            text: { ...draft.text, [field]: e.target.value },
                                        })
                                    }
                                />
                            ))}
                        </div>
                        <p className="text-caption text-neutral-500">{t('rooms.locationHint')}</p>
                        {branches.hasBranches && (
                            <label className="flex flex-col gap-1">
                                <span className="text-subtitle font-regular">
                                    {t('rooms.branch')}
                                </span>
                                <SearchableSelect
                                    options={[
                                        { value: '', label: t('rooms.anyBranch') },
                                        ...branches.options,
                                    ]}
                                    value={draft.venue.subOrgId ?? ''}
                                    onChange={(value) =>
                                        setDraft({
                                            ...draft,
                                            venue: { ...draft.venue, subOrgId: value || null },
                                        })
                                    }
                                    placeholder={t('rooms.anyBranch')}
                                    modal
                                    className="w-full sm:w-80"
                                />
                                <span className="text-caption text-neutral-500">
                                    {t('rooms.branchHint')}
                                </span>
                            </label>
                        )}
                    </div>
                )}
            </MyDialog>

            <AlertDialog open={!!deleting} onOpenChange={(open) => !open && setDeleting(null)}>
                <AlertDialogContent>
                    <AlertDialogHeader>
                        <AlertDialogTitle>
                            {t('rooms.deleteTitle', { name: deleting?.name })}
                        </AlertDialogTitle>
                        <AlertDialogDescription>{t('rooms.deleteBody')}</AlertDialogDescription>
                    </AlertDialogHeader>
                    <AlertDialogFooter>
                        <AlertDialogCancel>{t('common.cancel')}</AlertDialogCancel>
                        <AlertDialogAction onClick={() => deleting && remove.mutate(deleting)}>
                            {t('rooms.deleteConfirm')}
                        </AlertDialogAction>
                    </AlertDialogFooter>
                </AlertDialogContent>
            </AlertDialog>
        </div>
    );
}
