import { useState, type ReactNode } from 'react';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { MyButton } from '@/components/design-system/button';
import { Label } from '@/components/ui/label';
import {
    Select,
    SelectContent,
    SelectItem,
    SelectTrigger,
    SelectValue,
} from '@/components/ui/select';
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
    useAiClassHeld,
    useAiClassSetup,
    type AiClassHeld,
    type AiClassSetup,
} from '../../../-services/ai-class';
import { isBareMeetingClass, picksFromSetup, refusalSentence } from '../../../-utils/ai-class';
import { AiClassSummary } from '../../../-components/ai-class/AiClassSummary';
import { AiClassReport, useClassTime } from './AiClassReport';

interface AiClassSectionProps {
    sessionId: string;
    timezone?: string | null;
}

const useCreditsPerMinute = (sessionId: string) => {
    const setup = useAiClassSetup(sessionId).data;
    const availability = useAiClassAvailability().data;
    return setup?.estimate?.credits_per_minute ?? availability?.credits_per_minute;
};

/** The "AI class" part of a session's page: what it teaches, and how each class went. */
export function AiClassSection({
    sessionId,
    timezone,
    scheduleIds,
}: AiClassSectionProps & { scheduleIds: string[] }) {
    const creditsPerMinute = useCreditsPerMinute(sessionId);
    return (
        <SectionFrame>
            <Plan sessionId={sessionId} />
            {scheduleIds.map((scheduleId) => (
                <AiClassReport
                    key={scheduleId}
                    scheduleId={scheduleId}
                    timezone={timezone}
                    creditsPerMinute={creditsPerMinute}
                />
            ))}
        </SectionFrame>
    );
}

/**
 * The same part of a Vacademy Meet class. It may repeat, so only the dates that had their class are
 * offered; and they stay to be read after the AI teacher was taken out of the class.
 */
export function MeetingAiClassSection({
    sessionId,
    timezone,
    inMeeting,
}: AiClassSectionProps & { inMeeting: boolean }) {
    const offered = useAiClassAvailability().data?.meeting === true;
    const held = useAiClassHeld(sessionId, inMeeting || offered);
    if (!inMeeting && !held.data?.length) return null;
    return (
        <SectionFrame>
            {inMeeting ? <Plan sessionId={sessionId} /> : null}
            <HeldClasses sessionId={sessionId} timezone={timezone} held={held} />
        </SectionFrame>
    );
}

function HeldClasses({
    sessionId,
    timezone,
    held,
}: AiClassSectionProps & { held: ReturnType<typeof useAiClassHeld> }) {
    const { t } = useAiClassText();
    const classTime = useClassTime(timezone);
    const creditsPerMinute = useCreditsPerMinute(sessionId);
    const [picked, setPicked] = useState<string>();
    if (held.isPending) return <Skeleton className="h-24 w-full" />;
    if (held.error) {
        return (
            <LoadProblem
                text={refusalSentence(held.error) ?? t('report.loadFailed')}
                onRetry={() => void held.refetch()}
            />
        );
    }
    // The last one that was given: a date whose class was only opened has nothing to read yet.
    const shown =
        held.data.find((one) => one.schedule_id === picked) ??
        held.data.find((one) => one.state !== 'open') ??
        held.data[0];
    if (!shown) return <p className="text-body text-neutral-600">{t('report.notGiven')}</p>;
    const dateOf = (one: AiClassHeld) =>
        one.at_ms === null ? one.schedule_id : classTime(one.at_ms);
    // The alert staff got does not say which date it was: a message must not stay behind one nobody opens.
    const elsewhere = held.data.filter((one) => one.private && one !== shown);
    return (
        <>
            {held.data.length > 1 ? (
                <div className="flex w-full flex-col gap-2 border-t border-neutral-200 pt-6 sm:w-80">
                    <Label htmlFor="ai-class-date">{t('meeting.date')}</Label>
                    <Select value={shown.schedule_id} onValueChange={setPicked}>
                        <SelectTrigger id="ai-class-date">
                            <SelectValue />
                        </SelectTrigger>
                        <SelectContent>
                            {held.data.map((one) => (
                                <SelectItem key={one.schedule_id} value={one.schedule_id}>
                                    {dateOf(one)}
                                </SelectItem>
                            ))}
                        </SelectContent>
                    </Select>
                </div>
            ) : null}
            {elsewhere.length > 0 ? (
                <WarningNote>
                    {t('meeting.privateDates')}
                    <span className="mt-2 flex flex-wrap gap-2">
                        {elsewhere.map((one) => (
                            <MyButton
                                key={one.schedule_id}
                                type="button"
                                buttonType="secondary"
                                scale="small"
                                onClick={() => setPicked(one.schedule_id)}
                            >
                                {dateOf(one)}
                            </MyButton>
                        ))}
                    </span>
                </WarningNote>
            ) : null}
            <AiClassReport
                key={shown.schedule_id}
                scheduleId={shown.schedule_id}
                timezone={timezone}
                creditsPerMinute={creditsPerMinute}
            />
        </>
    );
}

function SectionFrame({ children }: { children: ReactNode }) {
    const { t } = useAiClassText();
    return (
        <Card className="overflow-hidden border-border/60 shadow-sm">
            <CardHeader className="bg-muted/40 px-6 py-4">
                <CardTitle className="text-lg font-semibold">{t('view.title')}</CardTitle>
                <CardDescription>{t('view.description')}</CardDescription>
            </CardHeader>
            <Separator />
            <CardContent className="flex flex-col gap-6 p-4 sm:p-6">{children}</CardContent>
        </Card>
    );
}

function Plan({ sessionId }: { sessionId: string }) {
    const { t } = useAiClassText();
    const setup = useAiClassSetup(sessionId);
    if (setup.isPending) return <Skeleton className="h-24 w-full" />;
    if (setup.error) {
        return (
            <LoadProblem
                text={refusalSentence(setup.error) ?? t('view.setupFailed')}
                onRetry={() => void setup.refetch()}
            />
        );
    }
    return <WhatItTeaches setup={setup.data} />;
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
