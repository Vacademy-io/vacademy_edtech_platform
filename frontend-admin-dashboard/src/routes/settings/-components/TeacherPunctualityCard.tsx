import { useTranslation } from 'react-i18next';
import { MyInput } from '@/components/design-system/input';
import { SectionCard } from '@/components/design-system/section-card';

interface Props {
    minutes: number;
    onChange: (minutes: number) => void;
}

/** How late a teacher may come and still count as on time in the teacher report. */
export function TeacherPunctualityCard({ minutes, onChange }: Props) {
    const { t } = useTranslation('teacherReport');
    return (
        <SectionCard title={t('settings.title')} description={t('settings.description')}>
            <MyInput
                inputType="number"
                label={t('settings.grace')}
                input={String(minutes)}
                min={0}
                max={60}
                onChangeFunction={(e) =>
                    onChange(Math.min(60, Math.max(0, Math.round(Number(e.target.value) || 0))))
                }
            />
        </SectionCard>
    );
}
