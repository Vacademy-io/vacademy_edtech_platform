import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { Separator } from '@/components/ui/separator';
import { Skeleton } from '@/components/ui/skeleton';
import {
    AiTeacherPicture,
    LoadProblem,
    WarningNote,
} from '../../../-components/ai-class/AiClassBits';
import { useAiClassText } from '../../../-components/ai-class/useAiClassText';
import {
    useAiClassAvailability,
    useAiClassSetup,
    type AiClassSetup,
} from '../../../-services/ai-class';
import { refusalSentence } from '../../../-utils/ai-class';
import { AiClassReport } from './AiClassReport';

interface AiClassSectionProps {
    sessionId: string;
    timezone?: string | null;
    scheduleIds: string[];
}

/** The "AI class" part of a session's page: what it teaches, and how each class went. */
export function AiClassSection({ sessionId, timezone, scheduleIds }: AiClassSectionProps) {
    const { t } = useAiClassText();
    const setup = useAiClassSetup(sessionId);
    const availability = useAiClassAvailability();
    const creditsPerMinute =
        setup.data?.estimate?.credits_per_minute ?? availability.data?.credits_per_minute;

    return (
        <Card className="overflow-hidden border-border/60 shadow-sm">
            <CardHeader className="bg-muted/40 px-6 py-4">
                <CardTitle className="text-lg font-semibold">{t('view.title')}</CardTitle>
                <CardDescription>{t('view.description')}</CardDescription>
            </CardHeader>
            <Separator />
            <CardContent className="flex flex-col gap-6 p-4 sm:p-6">
                {setup.isPending ? (
                    <Skeleton className="h-24 w-full" />
                ) : setup.error ? (
                    <LoadProblem
                        text={refusalSentence(setup.error) ?? t('view.setupFailed')}
                        onRetry={() => void setup.refetch()}
                    />
                ) : (
                    <WhatItTeaches setup={setup.data} />
                )}
                {scheduleIds.map((scheduleId) => (
                    <AiClassReport
                        key={scheduleId}
                        scheduleId={scheduleId}
                        timezone={timezone}
                        creditsPerMinute={creditsPerMinute}
                    />
                ))}
            </CardContent>
        </Card>
    );
}

function WhatItTeaches({ setup }: { setup: AiClassSetup | null }) {
    const { t, minutes, credits, language } = useAiClassText();

    if (!setup || setup.slide_ids.length === 0) {
        return <WarningNote>{t('view.notSetUp')}</WarningNote>;
    }
    const { teacher, estimate } = setup;
    return (
        <section className="flex flex-col gap-3">
            <h3 className="text-subtitle font-semibold text-neutral-700">{t('view.teaches')}</h3>
            {setup.enabled === false ? <WarningNote>{t('view.featureOff')}</WarningNote> : null}
            {setup.lessons.length === 0 ? (
                <WarningNote>{t('view.nothingReady')}</WarningNote>
            ) : (
                <ol className="flex list-decimal flex-col gap-1 pl-5 text-body text-neutral-700">
                    {setup.lessons.map((lesson) => (
                        <li key={lesson.slide_id}>{lesson.title}</li>
                    ))}
                </ol>
            )}
            {setup.lessons.length > 0 && setup.not_ready.length > 0 ? (
                <WarningNote>{t('view.skipped', { count: setup.not_ready.length })}</WarningNote>
            ) : null}
            {teacher ? (
                <div className="flex items-center gap-3">
                    <AiTeacherPicture name={teacher.name} fileId={teacher.avatar_file_id} />
                    <div className="min-w-0">
                        <p className="text-body text-neutral-700">
                            {t('view.taughtBy', {
                                name: teacher.name,
                                language: language(setup.language),
                            })}
                        </p>
                        {estimate ? (
                            <p className="text-caption text-neutral-500">
                                {t('estimate.about', {
                                    minutes: minutes(estimate.minutes),
                                    credits: credits(estimate.credits),
                                })}
                            </p>
                        ) : null}
                    </div>
                </div>
            ) : null}
        </section>
    );
}
