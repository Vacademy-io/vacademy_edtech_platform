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
import { isBareMeetingClass, picksFromSetup, refusalSentence } from '../../../-utils/ai-class';
import { AiClassSummary } from '../../../-components/ai-class/AiClassSummary';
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

    const agenda = setup ? picksFromSetup(setup).lessons : [];
    if (setup && isBareMeetingClass(setup)) {
        return (
            <>
                {setup.enabled === false ? (
                    <WarningNote>{t('meeting.featureOff')}</WarningNote>
                ) : null}
                <p className="text-body text-neutral-600">{t('meeting.bare')}</p>
            </>
        );
    }
    if (!setup || agenda.length === 0) {
        return <WarningNote>{t('view.notSetUp')}</WarningNote>;
    }
    const skipped = agenda.filter((entry) => entry.unprepared).length;
    const { teacher, estimate } = setup;
    return (
        <section className="flex flex-col gap-3">
            <h3 className="text-subtitle font-semibold text-neutral-700">{t('view.teaches')}</h3>
            {setup.enabled === false ? (
                <WarningNote>
                    {t(setup.host ? 'meeting.featureOff' : 'view.featureOff')}
                </WarningNote>
            ) : null}
            <AiClassSummary setup={setup} />
            {skipped === agenda.length ? (
                <WarningNote>{t('view.nothingReady')}</WarningNote>
            ) : skipped > 0 ? (
                <WarningNote>{t('view.skipped', { count: skipped })}</WarningNote>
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
