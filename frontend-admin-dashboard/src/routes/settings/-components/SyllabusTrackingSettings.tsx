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
import { MyInput } from '@/components/design-system/input';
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
    a.enabled === b.enabled &&
    a.default_coverage_mode === b.default_coverage_mode &&
    a.show_covered_to_students === b.show_covered_to_students &&
    a.show_covered_to_parents === b.show_covered_to_parents &&
    a.lesson_notes === b.lesson_notes &&
    a.lesson_note_approval === b.lesson_note_approval &&
    a.admin_alert_after_days === b.admin_alert_after_days;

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
                                <p className="text-caption text-neutral-500">Each syllabus can change this.</p>
                            </div>
                            <div className="space-y-3">
                                <Label className="text-subtitle font-semibold text-neutral-800">
                                    What students and parents see
                                </Label>
                                <ToggleRow
                                    id="syllabus-covered-students"
                                    checked={settings.show_covered_to_students}
                                    onChange={(v) => setSettings((prev) => ({ ...prev, show_covered_to_students: v }))}
                                    label="Show students what their batch covered"
                                    hint="A Covered in class tab on the course page: dates and portions only, never whether anyone is behind."
                                />
                                <ToggleRow
                                    id="syllabus-covered-parents"
                                    checked={settings.show_covered_to_parents}
                                    onChange={(v) => setSettings((prev) => ({ ...prev, show_covered_to_parents: v }))}
                                    label="Show parents what their child's batch covered"
                                    hint="Adds Covered in class to the parent portal, with the same dates and portions."
                                />
                            </div>
                            <div className="space-y-3">
                                <Label className="text-subtitle font-semibold text-neutral-800">Lesson notes</Label>
                                <ToggleRow
                                    id="syllabus-lesson-notes"
                                    checked={settings.lesson_notes}
                                    onChange={(v) => setSettings((prev) => ({ ...prev, lesson_notes: v }))}
                                    label="Let teachers write a lesson note for each planned unit"
                                    hint="Teachers add their plan for a unit on the batch's Syllabus tab."
                                />
                                <ToggleRow
                                    id="syllabus-lesson-approval"
                                    checked={settings.lesson_note_approval}
                                    disabled={!settings.lesson_notes}
                                    onChange={(v) => setSettings((prev) => ({ ...prev, lesson_note_approval: v }))}
                                    label="Lesson notes need approval"
                                    hint="An admin or the course's head of department approves each note or asks for changes. Heads of department come from Departments."
                                />
                            </div>
                            <div className="space-y-2">
                                <Label
                                    htmlFor="syllabus-admin-days"
                                    className="text-subtitle font-semibold text-neutral-800"
                                >
                                    Tell admins when a unit is this many days late
                                </Label>
                                <MyInput
                                    id="syllabus-admin-days"
                                    inputType="number"
                                    input={String(settings.admin_alert_after_days)}
                                    onChangeFunction={(e) => {
                                        const n = Math.round(Number(e.target.value));
                                        setSettings((prev) => ({
                                            ...prev,
                                            admin_alert_after_days: Number.isFinite(n) && n >= 1 ? Math.min(n, 365) : 1,
                                        }));
                                    }}
                                    className="w-32"
                                />
                                <p className="text-caption text-neutral-500">
                                    Teachers get a bell alert the morning after a unit passes its planned end; admins
                                    get one after this many days.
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

function ToggleRow({
    id,
    checked,
    onChange,
    label,
    hint,
    disabled = false,
}: {
    id: string;
    checked: boolean;
    onChange: (v: boolean) => void;
    label: string;
    hint: string;
    disabled?: boolean;
}) {
    return (
        <div className="flex items-start gap-3">
            <Switch id={id} checked={checked} disabled={disabled} onCheckedChange={onChange} className="mt-0.5" />
            <div className="space-y-0.5">
                <Label htmlFor={id} className={disabled ? 'text-neutral-400' : 'cursor-pointer'}>
                    {label}
                </Label>
                <p className="text-caption text-neutral-500">{hint}</p>
            </div>
        </div>
    );
}
