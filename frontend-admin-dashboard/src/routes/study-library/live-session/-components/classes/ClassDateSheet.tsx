import { Link } from '@tanstack/react-router';
import { useTranslation } from 'react-i18next';
import {
    Sheet,
    SheetContent,
    SheetDescription,
    SheetHeader,
    SheetTitle,
} from '@/components/ui/sheet';
import { Tabs, TabsContent, TabsList, TabsTrigger } from '@/components/ui/tabs';
import { useLiveClassActionVisibility } from '@/lib/display-settings/live-class-actions';
import type { TimetableClass } from '@/services/class-timetable';
import { ChangeDateForm } from './ChangeDateForm';
import { RollCallPanel } from './RollCallPanel';
import { hasHappened, longDate, placeLabel, timeRange } from './timetable-utils';

interface Props {
    item: TimetableClass | null;
    onClose: () => void;
    onChanged: (item: TimetableClass) => void;
}

export function ClassDateSheet({ item, onClose, onChanged }: Props) {
    const { t } = useTranslation('classTimetable');
    const { canEditSessions } = useLiveClassActionVisibility();
    return (
        <Sheet open={!!item} onOpenChange={(open) => !open && onClose()}>
            <SheetContent className="w-full overflow-y-auto sm:max-w-xl">
                {item && (
                    <div className="flex flex-col gap-5">
                        <SheetHeader>
                            <SheetTitle>{item.title}</SheetTitle>
                            <SheetDescription>
                                {longDate(item.date)}, {timeRange(item)}
                            </SheetDescription>
                        </SheetHeader>
                        <dl className="grid grid-cols-3 gap-2 text-body">
                            {[
                                [t('detail.teacher'), item.teachers.map((x) => x.name ?? '').join(', ')],
                                [
                                    t('detail.place'),
                                    [
                                        placeLabel(item) || t(`mode.${item.deliveryMode}`),
                                        item.deliveryMode === 'BOTH' &&
                                            placeLabel(item) &&
                                            t('mode.ONLINE'),
                                    ]
                                        .filter(Boolean)
                                        .join(', '),
                                ],
                                [t('detail.batches'), item.batches.map((x) => x.name ?? '').join(', ')],
                            ].map(([label, value]) => (
                                <div key={label} className="contents">
                                    <dt className="text-neutral-500">{label}</dt>
                                    <dd className="col-span-2 text-neutral-700">{value || '–'}</dd>
                                </div>
                            ))}
                        </dl>
                        <Link
                            to="/study-library/live-session/view/$sessionId"
                            params={{ sessionId: item.sessionId }}
                            className="text-body text-primary-500 hover:underline"
                        >
                            {t('detail.openClass')}
                        </Link>
                        <Tabs
                            key={item.scheduleId}
                            defaultValue={hasHappened(item) || !canEditSessions ? 'roll' : 'change'}
                        >
                            <TabsList>
                                <TabsTrigger value="roll">{t('rollCall.title')}</TabsTrigger>
                                {canEditSessions && (
                                    <TabsTrigger value="change">{t('change.title')}</TabsTrigger>
                                )}
                            </TabsList>
                            <TabsContent value="roll" className="mt-4">
                                {hasHappened(item) ? (
                                    <RollCallPanel scheduleId={item.scheduleId} />
                                ) : (
                                    <p className="text-body text-neutral-500">
                                        {t('rollCall.notYet')}
                                    </p>
                                )}
                            </TabsContent>
                            {canEditSessions && (
                                <TabsContent value="change" className="mt-4">
                                    <ChangeDateForm
                                        key={JSON.stringify(item)}
                                        item={item}
                                        onChanged={onChanged}
                                    />
                                </TabsContent>
                            )}
                        </Tabs>
                    </div>
                )}
            </SheetContent>
        </Sheet>
    );
}
