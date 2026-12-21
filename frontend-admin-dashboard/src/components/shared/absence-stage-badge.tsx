import { useTranslation } from 'react-i18next';
import { cn } from '@/lib/utils';
import { STAGE_TONE_CLASSES, parseStage, stageTone } from '@/lib/absence-stage';

/**
 * An absence follow-up stage (UL2, F1 …) as a small pill. The tooltip says what it means in
 * plain words ("Missed 2 classes in a row").
 */
export const AbsenceStageBadge = ({
    stage,
    missedCount,
    className,
}: {
    stage: string;
    missedCount?: number;
    className?: string;
}) => {
    const { t } = useTranslation('absenceFollowups');
    const p = parseStage(stage);
    const count = missedCount ?? p?.n ?? 0;
    const title = p?.first ? t('stage.firstTitle', { count }) : t('stage.ulTitle', { count });
    return (
        <span
            title={title}
            className={cn(
                'inline-flex shrink-0 items-center rounded-full px-2 py-0.5 text-caption font-semibold ring-1',
                STAGE_TONE_CLASSES[stageTone(stage)],
                className
            )}
        >
            {stage}
        </span>
    );
};
