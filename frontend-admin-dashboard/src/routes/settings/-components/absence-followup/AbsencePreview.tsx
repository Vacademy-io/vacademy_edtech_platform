/**
 * Settings → Absence follow-up → Preview: a dry run of the count from a chosen day, with the saved
 * settings. Writes and sends nothing, so admins can see the numbers before switching on.
 */
import { useState } from 'react';
import { useMutation } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { MagnifyingGlass } from '@phosphor-icons/react';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { Label } from '@/components/ui/label';
import { MyButton } from '@/components/design-system/button';
import { MyInput } from '@/components/design-system/input';
import { AbsenceStageBadge } from '@/components/shared/absence-stage-badge';
import { serverErrorMessage } from '@/services/payment-logs';
import { stageWeight } from '@/lib/absence-stage';
import { fetchAbsencePreview } from '@/services/absence-followup';

export function AbsencePreview({ defaultFrom, dirty }: { defaultFrom: string; dirty: boolean }) {
    const { t } = useTranslation('settingsAbsenceFollowup');
    const [from, setFrom] = useState(defaultFrom);
    const preview = useMutation({ mutationFn: () => fetchAbsencePreview(from) });
    const r = preview.data;
    const stages = r
        ? Object.entries(r.byStage)
              .filter(([, n]) => n > 0)
              .sort(([a], [b]) => stageWeight(b) - stageWeight(a))
        : [];

    return (
        <Card>
            <CardHeader>
                <CardTitle className="flex items-center gap-2">
                    <MagnifyingGlass className="size-5 text-primary-500" />
                    {t('preview.title')}
                </CardTitle>
                <CardDescription>{t('preview.description')}</CardDescription>
            </CardHeader>
            <CardContent className="space-y-4">
                <div className="flex flex-wrap items-end gap-3">
                    <div className="space-y-1">
                        <Label htmlFor="absence-preview-from">{t('preview.from')}</Label>
                        <MyInput
                            id="absence-preview-from"
                            inputType="date"
                            input={from}
                            onChangeFunction={(e) => setFrom(e.target.value)}
                            className="w-full sm:w-48"
                        />
                    </div>
                    <MyButton
                        type="button"
                        buttonType="secondary"
                        scale="medium"
                        disable={!from}
                        onAsyncClick={async () => {
                            await preview.mutateAsync().catch(() => undefined);
                        }}
                        loadingText={t('preview.running')}
                    >
                        {t('preview.run')}
                    </MyButton>
                </div>
                {dirty && <p className="text-caption text-neutral-500">{t('preview.savedOnly')}</p>}
                {preview.isError && (
                    <p className="text-body text-danger-600">
                        {serverErrorMessage(preview.error) || t('preview.failed')}
                    </p>
                )}
                {r && (
                    <div className="space-y-3 rounded-lg border border-neutral-200 bg-neutral-50 p-4">
                        <p className="text-body font-semibold text-neutral-700">
                            {t('preview.found', { count: r.opened + r.moved })}
                        </p>
                        {stages.length > 0 ? (
                            <div className="flex flex-wrap gap-2">
                                {stages.map(([stage, n]) => (
                                    <span
                                        key={stage}
                                        className="inline-flex items-center gap-1.5 rounded-md bg-card px-2 py-1 text-caption text-neutral-700 ring-1 ring-neutral-200"
                                    >
                                        <AbsenceStageBadge stage={stage} />
                                        {t('preview.learners', { count: n })}
                                    </span>
                                ))}
                            </div>
                        ) : (
                            <p className="text-caption text-neutral-500">{t('preview.none')}</p>
                        )}
                        <ul className="list-disc space-y-0.5 ps-5 text-caption text-neutral-600">
                            <li>{t('preview.messages', { count: r.studentMessages })}</li>
                            <li>{t('preview.risk', { count: r.riskFlags })}</li>
                            {r.closed > 0 && <li>{t('preview.closed', { count: r.closed })}</li>}
                        </ul>
                        <p className="text-caption text-neutral-500">{t('preview.nothingSent')}</p>
                    </div>
                )}
            </CardContent>
        </Card>
    );
}
