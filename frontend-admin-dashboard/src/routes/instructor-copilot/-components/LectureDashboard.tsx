import { ChartLineUp, ClipboardText, Microphone, type Icon } from '@phosphor-icons/react';
import { useTranslation } from 'react-i18next';
import { StartCard } from '@/components/design-system/start-card';

type LectureStep = 'before' | 'in' | 'after';

const STEPS: ReadonlyArray<{ id: LectureStep; icon: Icon }> = [
    { id: 'before', icon: ClipboardText },
    { id: 'in', icon: Microphone },
    { id: 'after', icon: ChartLineUp },
];

interface LectureDashboardProps {
    onSelectStep: (step: LectureStep) => void;
}

export function LectureDashboard({ onSelectStep }: LectureDashboardProps) {
    const { t } = useTranslation('instructorCopilotLectureDashboard');

    return (
        <div className="grid grid-cols-1 gap-3 md:grid-cols-3">
            {STEPS.map(({ id, icon }) => (
                <StartCard
                    key={id}
                    icon={icon}
                    title={t(`steps.${id}.title`)}
                    description={t(`steps.${id}.description`)}
                    onClick={() => onSelectStep(id)}
                />
            ))}
        </div>
    );
}
