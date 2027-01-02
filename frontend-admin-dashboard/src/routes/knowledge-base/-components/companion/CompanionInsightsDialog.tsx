import { useTranslation } from 'react-i18next';
import { MyButton } from '@/components/design-system/button';
import { MyDialog } from '@/components/design-system/dialog';
import { Progress } from '@/components/ui/progress';
import { Skeleton } from '@/components/ui/skeleton';
import { formatNumber, formatRelative } from '@/lib/formatters';
import { useCompanionInsights } from '../../-hooks/companion';
import { Stat, StatStrip } from '@/components/design-system/stat-strip';
import { EmptyState } from '@/components/design-system/empty-state';
import {
    Table,
    TableBody,
    TableCell,
    TableHead,
    TableHeader,
    TableRow,
} from '@/components/ui/table';

function MasteryBar({ value }: { value: number | null }) {
    if (value == null) return <span className="text-caption text-neutral-400">—</span>;
    return (
        <div className="flex items-center gap-2">
            <Progress value={value} className="h-1.5 w-20" />
            <span className="text-caption tabular-nums text-neutral-600">{value}%</span>
        </div>
    );
}

export function CompanionInsightsDialog({
    companionId,
    companionName,
    open,
    onOpenChange,
}: {
    companionId: string;
    companionName: string;
    open: boolean;
    onOpenChange: (open: boolean) => void;
}) {
    const { t } = useTranslation('knowledgeBaseCompanions');
    const { data, isLoading, isError, refetch } = useCompanionInsights(companionId, open);

    const started = data?.learners.length ?? 0;
    const completed = data?.nodes.reduce((sum, n) => sum + n.completed, 0) ?? 0;
    const total = data?.leaves_total ?? 0;

    return (
        <MyDialog
            heading={t('insights.heading', { name: companionName })}
            open={open}
            onOpenChange={onOpenChange}
            dialogWidth="max-w-4xl"
        >
            <div className="flex flex-col gap-5">
                {isLoading && <Skeleton className="h-48 w-full rounded-md" />}
                {isError && (
                    <EmptyState
                        compact
                        tone="danger"
                        title={t('insights.loadError')}
                        action={
                            <MyButton
                                buttonType="secondary"
                                scale="medium"
                                onClick={() => refetch()}
                            >
                                {t('actions.tryAgain')}
                            </MyButton>
                        }
                    />
                )}

                {data && (
                    <StatStrip columns={3} compact>
                        <Stat label={t('insights.kpi.started')} value={formatNumber(started)} />
                        <Stat
                            label={t('insights.kpi.questions')}
                            value={formatNumber(data.questions_asked)}
                        />
                        <Stat label={t('insights.kpi.completed')} value={formatNumber(completed)} />
                    </StatStrip>
                )}

                {data && started === 0 && data.questions_asked === 0 && (
                    <EmptyState
                        compact
                        title={t('insights.emptyTitle')}
                        description={t('insights.emptyBody')}
                    />
                )}

                {data && data.nodes.length > 0 && (
                    <div className="flex flex-col gap-2">
                        <p className="text-subtitle font-semibold text-neutral-700">
                            {t('insights.topicsHeading')}
                        </p>
                        <div className="overflow-x-auto rounded-xl border border-neutral-200">
                            <Table>
                                <TableHeader className="bg-neutral-50">
                                    <TableRow>
                                        <TableHead>{t('insights.cols.topic')}</TableHead>
                                        <TableHead className="text-end">
                                            {t('insights.cols.started')}
                                        </TableHead>
                                        <TableHead className="text-end">
                                            {t('insights.cols.completed')}
                                        </TableHead>
                                        <TableHead>{t('insights.cols.mastery')}</TableHead>
                                    </TableRow>
                                </TableHeader>
                                <TableBody>
                                    {data.nodes.map((n) => (
                                        <TableRow key={n.node_id}>
                                            <TableCell>
                                                {n.title || t('insights.untitledTopic')}
                                            </TableCell>
                                            <TableCell className="text-end">
                                                {formatNumber(n.started)}
                                            </TableCell>
                                            <TableCell className="text-end">
                                                {formatNumber(n.completed)}
                                            </TableCell>
                                            <TableCell>
                                                <MasteryBar value={n.avg_mastery} />
                                            </TableCell>
                                        </TableRow>
                                    ))}
                                </TableBody>
                            </Table>
                        </div>
                    </div>
                )}

                {data && data.learners.length > 0 && (
                    <div className="flex flex-col gap-2">
                        <p className="text-subtitle font-semibold text-neutral-700">
                            {t('insights.learnersHeading')}
                        </p>
                        <div className="overflow-x-auto rounded-xl border border-neutral-200">
                            <Table>
                                <TableHeader className="bg-neutral-50">
                                    <TableRow>
                                        <TableHead>{t('insights.cols.student')}</TableHead>
                                        <TableHead className="text-end">
                                            {t('insights.cols.topicsDone')}
                                        </TableHead>
                                        <TableHead>{t('insights.cols.mastery')}</TableHead>
                                        <TableHead className="text-end">
                                            {t('insights.cols.lastActive')}
                                        </TableHead>
                                    </TableRow>
                                </TableHeader>
                                <TableBody>
                                    {data.learners.map((l) => (
                                        <TableRow key={l.user_id}>
                                            <TableCell>
                                                {l.name || t('insights.unnamedStudent')}
                                            </TableCell>
                                            <TableCell className="text-end">
                                                {t('insights.doneOf', {
                                                    done: formatNumber(l.completed),
                                                    total: formatNumber(total),
                                                })}
                                            </TableCell>
                                            <TableCell>
                                                <MasteryBar value={l.avg_mastery} />
                                            </TableCell>
                                            <TableCell className="text-end text-caption text-neutral-600">
                                                {l.last_active
                                                    ? formatRelative(l.last_active)
                                                    : '—'}
                                            </TableCell>
                                        </TableRow>
                                    ))}
                                </TableBody>
                            </Table>
                        </div>
                    </div>
                )}
            </div>
        </MyDialog>
    );
}
