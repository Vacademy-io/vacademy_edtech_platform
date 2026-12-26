import { useEffect, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import { PLOT_DIRECTIONS, type PlotChange, type SitePlanPlot } from '../../-services/site-plan-service';

interface RoadSide {
    dir: string;
    metres: string;
}

const NO_ROAD: RoadSide = { dir: '', metres: '' };

/** "W:9,S:12" → the front side and the second one; a plot has two only when it is on a corner. */
export const readRoads = (roads: string | undefined): [RoadSide, RoadSide] => {
    const [front, second] = (roads ?? '')
        .split(',')
        .filter(Boolean)
        .map((part) => {
            const [dir = '', metres = ''] = part.split(':');
            return { dir, metres };
        });
    return [front ?? NO_ROAD, second ?? NO_ROAD];
};

export const writeRoads = (sides: RoadSide[]) =>
    sides
        .filter((s) => s.dir)
        .map((s) => (Number(s.metres) > 0 ? `${s.dir}:${Number(s.metres)}` : s.dir))
        .join(',');

interface PlotDetailsFormProps {
    plots: SitePlanPlot[];
    saving: boolean;
    onSave: (changes: PlotChange[]) => void;
}

/** Price for every picked plot; facing and road when a single one is picked. */
export const PlotDetailsForm = ({ plots, saving, onSave }: PlotDetailsFormProps) => {
    const { t } = useTranslation('sitePlans');
    const single = plots.length === 1 ? plots[0] : undefined;
    const rates = new Set(plots.map((p) => p.rate_per_sqft ?? 0));
    const savedRate = rates.size === 1 ? [...rates][0] || '' : '';
    const [rate, setRate] = useState('');
    const [sides, setSides] = useState(readRoads(single?.roads));
    const key = plots.map((p) => p.code).join(',');
    // The boxes follow the picked plots, and what was saved for them.
    useEffect(() => setRate(String(savedRate)), [key, savedRate]);
    useEffect(() => setSides(readRoads(single?.roads)), [key, single?.roads]);

    const setSide = (index: 0 | 1, patch: Partial<RoadSide>) =>
        setSides((prev) => (index === 0 ? [{ ...prev[0], ...patch }, prev[1]] : [prev[0], { ...prev[1], ...patch }]));
    const roads = writeRoads(sides);
    // Different rates picked together: an untouched empty box must not wipe them.
    const rateChanged = rate !== String(savedRate);
    const validRate = Number.isFinite(Number(rate)) && Number(rate) >= 0;

    return (
        <div className="flex flex-col gap-4 border-t border-neutral-200 pt-3">
            {single && (
                <div className="flex flex-col gap-2">
                    {([0, 1] as const).map((i) => (
                        <div key={i} className="flex flex-col gap-1">
                            <Label htmlFor={`plot-road-${i}`}>{t(i === 0 ? 'facing' : 'secondRoad')}</Label>
                            <div className="flex items-center gap-2">
                                <select
                                    id={`plot-road-${i}`}
                                    value={sides[i].dir}
                                    onChange={(e) => setSide(i, { dir: e.target.value })}
                                    className="h-9 min-w-0 flex-1 rounded border border-neutral-300 bg-white px-2 text-body"
                                >
                                    <option value="">{t(i === 0 ? 'notSet' : 'notCorner')}</option>
                                    {PLOT_DIRECTIONS.map((d) => (
                                        <option key={d} value={d}>
                                            {t(`dir.${d}`)}
                                        </option>
                                    ))}
                                </select>
                                <Input
                                    type="number"
                                    min={0}
                                    max={99}
                                    step={0.5}
                                    value={sides[i].metres}
                                    disabled={!sides[i].dir}
                                    onChange={(e) => setSide(i, { metres: e.target.value })}
                                    aria-label={t('roadWidth')}
                                    placeholder={t('roadWidth')}
                                    className="w-28"
                                />
                            </div>
                        </div>
                    ))}
                    <Button
                        variant="outline"
                        disabled={saving || roads === writeRoads(readRoads(single.roads))}
                        onClick={() => onSave([{ code: single.code, roads }])}
                    >
                        {t('saveRoads')}
                    </Button>
                </div>
            )}
            <div className="flex flex-col gap-2">
                <Label htmlFor="plot-rate">{t('rate')}</Label>
                <div className="flex items-center gap-2">
                    <Input
                        id="plot-rate"
                        type="number"
                        min={0}
                        value={rate}
                        onChange={(e) => setRate(e.target.value)}
                        placeholder={rates.size > 1 ? t('ratesDiffer') : ''}
                        className="flex-1"
                    />
                    <Button
                        variant="outline"
                        disabled={saving || !rateChanged || !validRate}
                        onClick={() =>
                            onSave(plots.map((p) => ({ code: p.code, rate_per_sqft: Number(rate) || 0 })))
                        }
                    >
                        {t('saveRate')}
                    </Button>
                </div>
                <p className="text-caption text-neutral-500">{t('rateHint')}</p>
            </div>
        </div>
    );
};
