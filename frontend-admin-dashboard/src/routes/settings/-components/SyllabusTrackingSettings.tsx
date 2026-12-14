/**
 * Settings → Syllabus tracking: the institute switch for course syllabi, batch plans and the
 * per-class "covered" log. Off by default; while off the course page has no Syllabus tab.
 */
import { useEffect, useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { toast } from 'sonner';
import { CalendarCheck, ChalkboardTeacher, ListChecks } from '@phosphor-icons/react';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { Switch } from '@/components/ui/switch';
import { Label } from '@/components/ui/label';
import { RadioGroup, RadioGroupItem } from '@/components/ui/radio-group';
import { Skeleton } from '@/components/ui/skeleton';
import { MyButton } from '@/components/design-system/button';
import {
    SYLLABUS_TRACKING_DEFAULTS,
    fetchSyllabusTrackingSettingsStrict,
    saveSyllabusTrackingSettings,
    syllabusError,
    syllabusKeys,
    type CoverageMode,
    type SyllabusTrackingSettings as Settings,
} from '@/services/syllabus-tracking';

const Explainer = ({ icon, title, points }: { icon: React.ReactNode; title: string; points: string[] }) => (
    <div className="rounded-lg border border-neutral-200 p-4">
        <div className="mb-2 flex items-center gap-2 text-subtitle font-semibold text-neutral-800">
            <span className="text-primary-500">{icon}</span>
            {title}
        </div>
        <ul className="list-disc space-y-1 ps-5 text-body text-neutral-600">
            {points.map((p) => (
                <li key={p}>{p}</li>
            ))}
        </ul>
    </div>
);

const same = (a: Settings, b: Settings) =>
    a.enabled === b.enabled && a.default_coverage_mode === b.default_coverage_mode;

export default function SyllabusTrackingSettings() {
    const queryClient = useQueryClient();
    const [settings, setSettings] = useState<Settings>(SYLLABUS_TRACKING_DEFAULTS);

    const { data, isLoading, isError, refetch } = useQuery({
        queryKey: syllabusKeys.settings('page'),
        queryFn: fetchSyllabusTrackingSettingsStrict,
    });

    useEffect(() => {
        if (data) setSettings(data);
    }, [data]);

    const { mutateAsync: save } = useMutation({
        mutationFn: saveSyllabusTrackingSettings,
        onSuccess: () => {
            toast.success('Syllabus tracking settings saved');
            queryClient.invalidateQueries({ queryKey: syllabusKeys.all });
        },
        onError: (error) => toast.error(syllabusError(error, 'Could not save the settings')),
    });

    const hasChanges = !!data && !same(settings, data);

    return (
        <div className="space-y-6 p-4 sm:p-6">
            <Card>
                <CardHeader>
                    <CardTitle>Syllabus tracking</CardTitle>
                    <CardDescription>
                        Give each course level a syllabus, plan it on every batch&apos;s calendar, and record what
                        each class covered. Adds a Syllabus tab to the course page.
                    </CardDescription>
                </CardHeader>
                <CardContent className="space-y-6">
                    {isLoading && <Skeleton className="h-6 w-48" />}
                    {isError && (
                        <div className="flex flex-wrap items-center gap-3 text-body text-danger-600">
                            The settings could not be loaded.
                            <MyButton type="button" buttonType="text" scale="small" onClick={() => refetch()}>
                                Try again
                            </MyButton>
                        </div>
                    )}
                    {!isLoading && !isError && (
                        <>
                            <div className="flex items-center gap-3">
                                <Switch
                                    id="syllabus-tracking-enabled"
                                    checked={settings.enabled}
                                    onCheckedChange={(v) => setSettings((prev) => ({ ...prev, enabled: v }))}
                                />
                                <Label htmlFor="syllabus-tracking-enabled" className="cursor-pointer">
                                    Turn on syllabus tracking
                                </Label>
                            </div>
                            <div className="space-y-2">
                                <Label className="text-subtitle font-semibold text-neutral-800">
                                    For new syllabi, students are counted as covered
                                </Label>
                                <RadioGroup
                                    value={settings.default_coverage_mode}
                                    onValueChange={(v) =>
                                        setSettings((prev) => ({ ...prev, default_coverage_mode: v as CoverageMode }))
                                    }
                                    className="space-y-2"
                                >
                                    <label className="flex items-start gap-2 text-body text-neutral-700">
                                        <RadioGroupItem value="FROM_ATTENDANCE" className="mt-1" />
                                        <span>
                                            <span className="font-semibold">From attendance.</span> A student who
                                            attended a class has covered what the teacher marked for it. Least work
                                            for teachers; suits schools, coaching and training.
                                        </span>
                                    </label>
                                    <label className="flex items-start gap-2 text-body text-neutral-700">
                                        <RadioGroupItem value="TEACHER_MARKS" className="mt-1" />
                                        <span>
                                            <span className="font-semibold">When the teacher marks them.</span>{' '}
                                            The teacher ticks each student. Suits skills such as dance or music,
                                            where attending is not the same as learning.
                                        </span>
                                    </label>
                                </RadioGroup>
                                <p className="text-caption text-neutral-500">
                                    Each syllabus can change this. Per-student tracking arrives in the next release.
                                </p>
                            </div>
                        </>
                    )}

                    <div className="grid grid-cols-1 gap-4 md:grid-cols-3">
                        <Explainer
                            icon={<ListChecks className="size-5" />}
                            title="Admins"
                            points={[
                                'Write the syllabus, import it from a sheet, or build it from chapters',
                                'One syllabus serves every batch of a level',
                                'Set batch start dates one by one or from a sheet',
                            ]}
                        />
                        <Explainer
                            icon={<CalendarCheck className="size-5" />}
                            title="Each batch"
                            points={[
                                'A dated plan that skips holidays and the batch’s breaks',
                                'Shows whether the batch is on schedule, ahead or behind',
                            ]}
                        />
                        <Explainer
                            icon={<ChalkboardTeacher className="size-5" />}
                            title="Teachers"
                            points={[
                                'Tick what a class covered; the planned portions come ticked',
                                'See classes from the last two weeks still to mark',
                            ]}
                        />
                    </div>

                    <p className="text-caption text-neutral-500">
                        While off, nothing changes for staff or students and saved syllabi are kept.
                    </p>

                    <div className="flex justify-end">
                        <MyButton
                            type="button"
                            buttonType="primary"
                            scale="medium"
                            disable={!hasChanges || isLoading || isError}
                            onAsyncClick={() => save(settings)}
                            loadingText="Saving…"
                        >
                            Save
                        </MyButton>
                    </div>
                </CardContent>
            </Card>
        </div>
    );
}
