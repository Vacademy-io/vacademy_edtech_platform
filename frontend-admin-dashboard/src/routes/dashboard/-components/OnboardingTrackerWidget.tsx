import { useState } from 'react';
import { useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { MyButton } from '@/components/design-system/button';
import {
    confirmMilestone,
    milestoneProgress,
    postWidgetComment,
    type DashboardWidget,
    type Milestone,
    type MilestoneStatus,
} from '@/services/institute-widgets';
import { EmptyState } from '@/components/design-system/empty-state';
import { Meter } from '@/components/design-system/meter';
import { SectionCard } from '@/components/design-system/section-card';
import { StatusPill, type StatusTone } from '@/components/design-system/status-chips';
import { Textarea } from '@/components/ui/textarea';

const STATUS_LABEL: Record<MilestoneStatus, { key: string; tone: StatusTone }> = {
    DONE: { key: 'status.done', tone: 'success' },
    IN_PROGRESS: { key: 'status.inProgress', tone: 'brand' },
    BLOCKED: { key: 'status.blocked', tone: 'danger' },
    NOT_STARTED: { key: 'status.notStarted', tone: 'neutral' },
};

export default function OnboardingTrackerWidget({ widget }: { widget: DashboardWidget }) {
    const { t } = useTranslation('dashboardOnboardingTrackerWidget');
    const queryClient = useQueryClient();
    const milestones: Milestone[] = widget.payload?.milestones ?? [];
    const progress = milestoneProgress(milestones);
    const [comment, setComment] = useState('');

    const invalidate = () => queryClient.invalidateQueries({ queryKey: ['institute-widgets'] });

    return (
        <SectionCard
            title={widget.title}
            description={t('header.progress', { count: progress })}
            bodyClassName="flex flex-col gap-4"
        >
            <Meter value={progress} />
            {milestones.length === 0 ? (
                <EmptyState compact title={t('empty.message')} />
            ) : (
                <ul className="-my-1 flex flex-col divide-y divide-neutral-100">
                    {milestones.map((m) => {
                        const status = STATUS_LABEL[m.status] ?? STATUS_LABEL.NOT_STARTED;
                        const facts = [
                            m.estimatedDate && t('milestone.eta', { date: m.estimatedDate }),
                            m.note,
                        ].filter(Boolean);
                        return (
                            <li
                                key={m.id}
                                className="flex flex-wrap items-center gap-x-4 gap-y-1 py-2.5"
                            >
                                <div className="min-w-0 flex-1">
                                    <p className="text-body font-medium text-neutral-900">
                                        {m.label}
                                    </p>
                                    {facts.length > 0 && (
                                        <p className="text-caption text-neutral-500">
                                            {facts.join(' · ')}
                                        </p>
                                    )}
                                </div>
                                <StatusPill tone={status.tone}>{t(status.key)}</StatusPill>
                                {m.status !== 'DONE' && (
                                    <MyButton
                                        buttonType="text"
                                        scale="small"
                                        onAsyncClick={async () => {
                                            await confirmMilestone(widget.id, m.id);
                                            invalidate();
                                        }}
                                    >
                                        {t('milestone.confirmButton')}
                                    </MyButton>
                                )}
                            </li>
                        );
                    })}
                </ul>
            )}

            {widget.payload?.overallNote && (
                <p className="text-body text-neutral-700">{widget.payload.overallNote}</p>
            )}

            <div className="flex items-end gap-2">
                <Textarea
                    className="min-h-9 resize-none py-1.5"
                    rows={1}
                    placeholder={t('comment.placeholder')}
                    aria-label={t('comment.placeholder')}
                    value={comment}
                    onChange={(e) => setComment(e.target.value)}
                />
                <MyButton
                    buttonType="secondary"
                    scale="medium"
                    disable={!comment.trim()}
                    onAsyncClick={async () => {
                        if (!comment.trim()) return;
                        await postWidgetComment(widget.id, comment.trim());
                        setComment('');
                        invalidate();
                    }}
                >
                    {t('comment.sendButton')}
                </MyButton>
            </div>
        </SectionCard>
    );
}
