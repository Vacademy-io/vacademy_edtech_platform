import { ClockUser } from '@phosphor-icons/react';
import { useTranslation } from 'react-i18next';
import { MyInput } from '@/components/design-system/input';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';

interface Props {
    minutes: number;
    onChange: (minutes: number) => void;
}

/** How late a teacher may come and still count as on time in the teacher report. */
export function TeacherPunctualityCard({ minutes, onChange }: Props) {
    const { t } = useTranslation('teacherReport');
    return (
        <Card className="border-neutral-200 shadow-none">
            <CardHeader className="flex-row items-start gap-3 space-y-0 p-5 pb-4">
                <div className="flex size-9 items-center justify-center rounded-md bg-primary-50 text-primary-500">
                    <ClockUser size={18} />
                </div>
                <div className="flex-1">
                    <CardTitle className="text-base">{t('settings.title')}</CardTitle>
                    <CardDescription>{t('settings.description')}</CardDescription>
                </div>
            </CardHeader>
            <CardContent className="border-t border-neutral-100 p-5">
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
            </CardContent>
        </Card>
    );
}
