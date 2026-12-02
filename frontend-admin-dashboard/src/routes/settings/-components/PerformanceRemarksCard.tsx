import { useEffect, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { Plus, Trash } from '@phosphor-icons/react';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { MyButton } from '@/components/design-system/button';
import { MyInput } from '@/components/design-system/input';
import {
    MAX_PERFORMANCE_REMARK_BANDS,
    MAX_PERFORMANCE_REMARK_LENGTH,
    performanceRemarkBandProblem,
    uncoveredPerformanceRanges,
    type PerformanceRemarkBand,
    type PerformanceRemarksSettings,
} from '@/types/assessment-settings';

interface Props {
    value: PerformanceRemarksSettings;
    onChange: (value: PerformanceRemarksSettings) => void;
}

/** A typed percentage, or null while the box is empty or not a number. */
const parsePercent = (raw: string): number | null => {
    if (raw.trim() === '') return null;
    const n = Number(raw);
    return Number.isFinite(n) ? n : null;
};

/** 80, 49.99 — no trailing zeros. */
const formatPercent = (n: number): string => String(Number(n.toFixed(2)));

/**
 * A percentage box that keeps what the admin typed ("80.", "80.0") while the saved value is the
 * number it means. Handing the box the number's own text would rewrite "80.0" to "80" on every
 * keystroke and make decimals impossible to type.
 */
function PercentInput({
    label,
    value,
    onChange,
}: {
    label: string;
    value: number | null;
    onChange: (value: number | null) => void;
}) {
    const [text, setText] = useState(value === null ? '' : String(value));

    // Follow the value when it changes from outside (a row above removed, settings reloaded).
    useEffect(() => {
        if (parsePercent(text) !== value) setText(value === null ? '' : String(value));
    }, [value, text]);

    return (
        <MyInput
            inputType="number"
            label={label}
            input={text}
            onChangeFunction={(e) => {
                setText(e.target.value);
                onChange(parsePercent(e.target.value));
            }}
            min={0}
            max={100}
            step="any"
            className="sm:w-24"
        />
    );
}

/**
 * Performance remarks by percentage of the marks (e.g. 80–100% Excellent). assessment_service
 * prints the remark in the PERFORMANCE box of each student's report and adds a Remark column to
 * the results CSV. No ranges keeps the reports' percentile label and the CSV without the column.
 * Editing updates the parent's state; the parent's Save persists it.
 */
export default function PerformanceRemarksCard({ value, onChange }: Props) {
    const { t } = useTranslation('settingsPerformanceRemarksCard');
    const bands = value.bands ?? [];
    const gaps = uncoveredPerformanceRanges(bands);

    const update = (index: number, patch: Partial<PerformanceRemarkBand>) =>
        onChange({ bands: bands.map((band, i) => (i === index ? { ...band, ...patch } : band)) });

    const remove = (index: number) => onChange({ bands: bands.filter((_, i) => i !== index) });

    const add = () =>
        onChange({ bands: [...bands, { fromPercent: null, toPercent: null, remark: '' }] });

    return (
        <Card>
            <CardHeader>
                <CardTitle className="text-base">{t('title')}</CardTitle>
                <CardDescription>{t('description')}</CardDescription>
            </CardHeader>
            <CardContent className="space-y-4">
                {bands.length === 0 ? (
                    <p className="rounded-lg border border-dashed p-4 text-sm text-neutral-500">
                        {t('empty')}
                    </p>
                ) : (
                    <div className="space-y-3">
                        {bands.map((band, index) => {
                            const problem = performanceRemarkBandProblem(band);
                            return (
                                <div key={index} className="space-y-2 rounded-lg border p-4">
                                    <div className="flex flex-col gap-3 sm:flex-row sm:items-end">
                                        <PercentInput
                                            label={t('fromLabel')}
                                            value={band.fromPercent}
                                            onChange={(fromPercent) =>
                                                update(index, { fromPercent })
                                            }
                                        />
                                        <PercentInput
                                            label={t('toLabel')}
                                            value={band.toPercent}
                                            onChange={(toPercent) => update(index, { toPercent })}
                                        />
                                        <MyInput
                                            inputType="text"
                                            label={t('remarkLabel')}
                                            inputPlaceholder={t('remarkPlaceholder')}
                                            input={band.remark}
                                            onChangeFunction={(e) =>
                                                update(index, { remark: e.target.value })
                                            }
                                            maxLength={MAX_PERFORMANCE_REMARK_LENGTH}
                                            className="sm:w-72"
                                        />
                                        <MyButton
                                            type="button"
                                            buttonType="secondary"
                                            layoutVariant="icon"
                                            scale="medium"
                                            onClick={() => remove(index)}
                                            aria-label={t('removeRange')}
                                        >
                                            <Trash className="text-danger-600" />
                                        </MyButton>
                                    </div>
                                    {problem && (
                                        <p className="text-xs text-warning-700">
                                            {t(`problems.${problem}`)}
                                        </p>
                                    )}
                                </div>
                            );
                        })}
                    </div>
                )}

                {gaps.length > 0 && (
                    <p className="rounded-md bg-warning-50 p-3 text-sm text-warning-700">
                        {t('gapsNote', {
                            ranges: gaps
                                .map(([from, to]) => `${formatPercent(from)}–${formatPercent(to)}%`)
                                .join(', '),
                        })}
                    </p>
                )}

                <MyButton
                    type="button"
                    buttonType="secondary"
                    scale="medium"
                    onClick={add}
                    disable={bands.length >= MAX_PERFORMANCE_REMARK_BANDS}
                    className="flex items-center gap-2"
                >
                    <Plus size={16} />
                    {t('addRange')}
                </MyButton>

                <p className="text-xs text-neutral-500">{t('matchingHint')}</p>
            </CardContent>
        </Card>
    );
}
