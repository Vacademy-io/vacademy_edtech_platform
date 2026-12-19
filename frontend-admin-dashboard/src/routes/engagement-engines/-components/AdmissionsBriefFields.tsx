import { useTranslation } from 'react-i18next';
import { Input } from '@/components/ui/input';
import { Textarea } from '@/components/ui/textarea';
import {
    Select,
    SelectContent,
    SelectItem,
    SelectTrigger,
    SelectValue,
} from '@/components/ui/select';
import {
    ADMISSIONS_NEXT_STEPS,
    type AdmissionsDetails,
    type AdmissionsNextStep,
} from '../-services/brief';
import { SpokenField, appendSpoken } from './SpokenField';

type TextKey = Exclude<keyof AdmissionsDetails, 'nextStep'>;

/** The boxes in the order a counsellor would explain them; `rows` 0 is a one-line field. */
const FIELDS: { key: TextKey; rows: number; wide?: boolean }[] = [
    { key: 'programmes', rows: 3 },
    { key: 'fees', rows: 3 },
    { key: 'eligibility', rows: 2 },
    { key: 'scholarships', rows: 2 },
    { key: 'keyDates', rows: 0 },
    { key: 'counsellingContact', rows: 0 },
    { key: 'highlights', rows: 3, wide: true },
    { key: 'applicationLink', rows: 0 },
];

/**
 * What a college or university tells the brief writer: programmes, fees, eligibility, dates,
 * scholarships, who the counsellors are and the application link. Each box can be typed or
 * spoken. The details only feed "Generate with AI"; what is saved is the brief.
 */
export function AdmissionsBriefFields({
    value,
    onChange,
}: {
    value: AdmissionsDetails;
    onChange: (next: AdmissionsDetails) => void;
}) {
    const { t } = useTranslation('engagementEnginesCreateIndex');
    const set = (key: TextKey, text: string) => onChange({ ...value, [key]: text });

    return (
        <div className="grid items-start gap-3 md:grid-cols-2">
            {FIELDS.map(({ key, rows, wide }) => {
                const id = `admissions-${key}`;
                const text = value[key] ?? '';
                return (
                    <div key={key} className={wide ? 'md:col-span-2' : undefined}>
                        <SpokenField
                            label={t(`admissions.fields.${key}.label`)}
                            htmlFor={id}
                            onSpoken={(spoken) => set(key, appendSpoken(text, spoken))}
                        >
                            {rows > 0 ? (
                                <Textarea
                                    id={id}
                                    rows={rows}
                                    value={text}
                                    onChange={(e) => set(key, e.target.value)}
                                    placeholder={t(`admissions.fields.${key}.placeholder`)}
                                />
                            ) : (
                                <Input
                                    id={id}
                                    value={text}
                                    onChange={(e) => set(key, e.target.value)}
                                    placeholder={t(`admissions.fields.${key}.placeholder`)}
                                />
                            )}
                        </SpokenField>
                    </div>
                );
            })}
            <div className="flex flex-col gap-1">
                <div className="flex min-h-9 items-center">
                    <span id="admissions-next-step-label" className="text-subtitle font-regular">
                        {t('admissions.nextStep')}
                    </span>
                </div>
                <Select
                    value={value.nextStep ?? 'COUNSELLING_CALL'}
                    onValueChange={(v) => onChange({ ...value, nextStep: v as AdmissionsNextStep })}
                >
                    <SelectTrigger aria-labelledby="admissions-next-step-label">
                        <SelectValue />
                    </SelectTrigger>
                    <SelectContent>
                        {ADMISSIONS_NEXT_STEPS.map((step) => (
                            <SelectItem key={step} value={step}>
                                {t(`admissions.nextStepOptions.${step}`)}
                            </SelectItem>
                        ))}
                    </SelectContent>
                </Select>
            </div>
        </div>
    );
}
