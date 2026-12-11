import { useTranslation } from 'react-i18next';
import { MyButton } from '@/components/design-system/button';
import {
    Table,
    TableBody,
    TableCell,
    TableHead,
    TableHeader,
    TableRow,
} from '@/components/ui/table';
import { cn } from '@/lib/utils';
import type { TeachingRecord } from '@/services/teacher-report';
import { clockTime } from './teacher-report-utils';
import { shortDate, timeRange } from './timetable-utils';

const STATUS_COLOUR: Partial<Record<TeachingRecord['status'], string>> = {
    TAUGHT: 'text-success-600',
    NOT_TAUGHT: 'text-danger-600',
    NO_RECORD: 'text-warning-600',
};

interface Props {
    records: TeachingRecord[];
    graceMinutes: number;
    /** Missing when the viewer may not enter teaching time. */
    onCorrect?: (record: TeachingRecord) => void;
}

/** The classes of one teacher. What nobody measured says so, rather than showing zero. */
export function TeacherClassesTable({ records, graceMinutes, onCorrect }: Props) {
    const { t } = useTranslation('teacherReport');
    const notMeasured = <span className="text-neutral-400">{t('notMeasured')}</span>;
    return (
        <div className="overflow-x-auto rounded-md border border-neutral-200 bg-white">
            <Table>
                <TableHeader>
                    <TableRow>
                        {(
                            ['date', 'class', 'joined', 'left', 'taughtHours', 'status'] as const
                        ).map((column) => (
                            <TableHead key={column} className="whitespace-nowrap">
                                {t(`column.${column}`)}
                            </TableHead>
                        ))}
                        {onCorrect && <TableHead />}
                    </TableRow>
                </TableHeader>
                <TableBody>
                    {records.map((r) => {
                        const happened = r.status !== 'UPCOMING' && r.status !== 'COVERED';
                        return (
                            <TableRow key={r.scheduleId} className="align-top">
                                <TableCell className="whitespace-nowrap">
                                    {shortDate(r.date)}
                                    <Note>{timeRange(r)}</Note>
                                </TableCell>
                                <TableCell className="min-w-40">
                                    {r.title}
                                    {r.substitute && (
                                        <Note>
                                            {r.covering?.name
                                                ? t('coveringFor', { name: r.covering.name })
                                                : t('substitute')}
                                        </Note>
                                    )}
                                </TableCell>
                                <TableCell className="whitespace-nowrap">
                                    {r.joinedAt
                                        ? clockTime(r.joinedAt, r.timezone)
                                        : happened
                                          ? notMeasured
                                          : '–'}
                                    {!!r.lateMinutes && (
                                        <Note alert={r.lateMinutes > graceMinutes}>
                                            {t('late', { minutes: r.lateMinutes })}
                                        </Note>
                                    )}
                                    {happened && r.deliveryMode !== 'ONLINE' && r.rollCallAt && (
                                        <Note>
                                            {t('rollAt', {
                                                time: clockTime(r.rollCallAt, r.timezone),
                                            })}
                                        </Note>
                                    )}
                                </TableCell>
                                <TableCell className="whitespace-nowrap">
                                    {r.leftAt
                                        ? clockTime(r.leftAt, r.timezone)
                                        : happened
                                          ? notMeasured
                                          : '–'}
                                    {!!r.earlyMinutes && (
                                        <Note alert={r.earlyMinutes > graceMinutes}>
                                            {t('early', { minutes: r.earlyMinutes })}
                                        </Note>
                                    )}
                                    {!!r.overMinutes && (
                                        <Note>{t('over', { minutes: r.overMinutes })}</Note>
                                    )}
                                </TableCell>
                                <TableCell className="whitespace-nowrap">
                                    {r.taughtMinutes === null
                                        ? '–'
                                        : t('minutes', { minutes: r.taughtMinutes })}
                                    {r.basis && <Note>{t(`basis.${r.basis}`)}</Note>}
                                    {r.correctionReason && <Note wrap>{r.correctionReason}</Note>}
                                </TableCell>
                                <TableCell
                                    title={r.status === 'NO_RECORD' ? t('noRecordHint') : undefined}
                                    className={cn('whitespace-nowrap', STATUS_COLOUR[r.status])}
                                >
                                    {t(`status.${r.status}`)}
                                </TableCell>
                                {onCorrect && (
                                    <TableCell>
                                        {happened && (
                                            <MyButton
                                                type="button"
                                                buttonType="text"
                                                scale="small"
                                                onClick={() => onCorrect(r)}
                                            >
                                                {t('correct.action')}
                                            </MyButton>
                                        )}
                                    </TableCell>
                                )}
                            </TableRow>
                        );
                    })}
                </TableBody>
            </Table>
        </div>
    );
}

function Note({
    children,
    alert,
    wrap,
}: {
    children: React.ReactNode;
    alert?: boolean;
    wrap?: boolean;
}) {
    return (
        <span
            className={cn(
                'block text-caption',
                alert ? 'text-danger-600' : 'text-neutral-500',
                wrap && 'max-w-60 whitespace-normal break-words'
            )}
        >
            {children}
        </span>
    );
}
