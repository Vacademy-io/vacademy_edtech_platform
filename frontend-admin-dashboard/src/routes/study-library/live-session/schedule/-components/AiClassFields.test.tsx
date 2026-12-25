import { useEffect, useState, type ReactNode } from 'react';
import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { zodResolver } from '@hookform/resolvers/zod';
import i18next from 'i18next';
import { FormProvider, useForm, type UseFormReturn } from 'react-hook-form';
import { I18nextProvider, initReactI18next } from 'react-i18next';
import { beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';
import type { z } from 'zod';

const { get, put } = vi.hoisted(() => ({ get: vi.fn(), put: vi.fn() }));
vi.mock('@/lib/auth/axiosInstance', () => ({ default: { get, put } }));
vi.mock('@/lib/auth/instituteUtils', () => ({ getCurrentInstituteId: () => 'inst-1' }));
vi.mock('@/services/upload_file', () => ({ getPublicUrl: vi.fn(async () => '') }));
vi.mock('sonner', () => ({ toast: { error: vi.fn() } }));

import english from '../../../../../../public/locales/en/studyLibraryAiClass.json';
import SelectField from '@/components/design-system/select-field';
import samples from '../../-utils/__fixtures__/ai-class-http.json';
import type { CalendarBatch } from '../../-components/calendar/calendar-utils';
import { buildStreamingOptions } from '../-constants/options';
import { useAiClassStep } from '../-hooks/useAiClassStep';
import { sessionFormSchema } from '../-schema/schema';
import { AiClassFields } from './AiClassFields';

type FormValues = z.infer<typeof sessionFormSchema>;

const i18n = i18next.createInstance();
beforeAll(async () => {
    await i18n.use(initReactI18next).init({
        lng: 'en',
        resources: { en: { studyLibraryAiClass: english } },
        interpolation: { escapeValue: false },
    });
    // Radix asks for these, and jsdom has none of them.
    Element.prototype.scrollIntoView = vi.fn();
    Element.prototype.hasPointerCapture = vi.fn(() => false);
    globalThis.ResizeObserver = class {
        observe() {}
        unobserve() {}
        disconnect() {}
    } as unknown as typeof ResizeObserver;
});

const batch = (id: string, name: string) =>
    ({
        id,
        level: { level_name: name },
        package_dto: { id: `course-${id}`, package_name: 'Physics' },
        session: { session_name: '2026' },
    }) as unknown as CalendarBatch;
const BATCHES = [batch('batch-1', 'Morning'), batch('batch-2', 'Evening')];

const slide = (slide_id: string, title: string, minutes: number | null, teachable = true) => ({
    ...samples.lessons.body.chapters[0]!.slides[0]!,
    slide_id,
    title,
    minutes,
    teachable,
});
const course = {
    ...samples.lessons.body,
    chapters: [
        {
            ...samples.lessons.body.chapters[0]!,
            slides: [
                slide('slide-speed', 'Speed', 5),
                slide('slide-graphs', 'Graphs', null),
                slide('slide-raw', 'Raw notes', null, false),
            ],
        },
    ],
};

/** What the server answers, by the end of the address; a function may refuse. */
let answers: Record<string, () => unknown>;
let form: UseFormReturn<FormValues>;
let step: ReturnType<typeof useAiClassStep>;
let client: QueryClient;
const refuse = (status: number, body?: unknown) => () => {
    throw { response: { status, data: body } };
};

const BASE = {
    events: '1',
    title: 'Speed, distance and time',
    startTime: '2030-01-01T10:00',
    durationMinutes: '30',
    durationHours: '0',
    defaultLink: '',
    sessionPlatform: 'ai_class',
    meetingType: 'once',
    sessionType: 'live',
    streamingType: 'embed',
    allowRewind: false,
    allowPause: false,
    timeZone: 'Asia/Kolkata',
    enableWaitingRoom: false,
    recurringSchedule: [],
} as unknown as FormValues;

const optionText = ((key: string) => key) as unknown as Parameters<typeof buildStreamingOptions>[0];

function Step1({ values, opened }: { values: Partial<FormValues>; opened?: FormValues }) {
    const [ready, setReady] = useState(!opened);
    form = useForm<FormValues>({
        resolver: zodResolver(sessionFormSchema),
        defaultValues: { ...BASE, ...values },
    });
    step = useAiClassStep(form);
    // Step 1 shows nothing until the saved class is in the form.
    useEffect(() => {
        if (!opened) return;
        form.reset(opened);
        setReady(true);
    }, [opened]);
    if (!ready) return null;
    return (
        <FormProvider {...form}>
            <form onSubmit={form.handleSubmit(() => undefined)}>
                <SelectField
                    label="Platform"
                    name="sessionPlatform"
                    control={form.control}
                    options={step.offer(buildStreamingOptions(optionText))}
                />
                {step.isAiClass ? (
                    <AiClassFields batches={BATCHES} saveError={step.saveError} />
                ) : null}
                <button type="submit">Next</button>
            </form>
        </FormProvider>
    );
}

const show = (values: Partial<FormValues> = {}, opened?: FormValues) =>
    render(<Step1 values={values} opened={opened} />, {
        wrapper: ({ children }: { children: ReactNode }) => (
            <I18nextProvider i18n={i18n}>
                <QueryClientProvider client={client}>{children}</QueryClientProvider>
            </I18nextProvider>
        ),
    });
const text = () => document.body.textContent ?? '';
const chooseBatch = async (name: string) => {
    const picker = screen
        .getAllByRole('combobox')
        .find((el) => /Choose a|Physics/.test(el.textContent ?? ''))!;
    fireEvent.click(picker);
    fireEvent.click(await screen.findByRole('option', { name: new RegExp(name) }));
};
const lessonIds = () => form.getValues('aiClass')?.lessons.map((lesson) => lesson.slideId);

beforeEach(() => {
    vi.clearAllMocks();
    client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
    answers = {
        '/availability': () => samples.availability_staff.body,
        '/lessons': () => course,
        '/setup/live-1': () => samples.setup_get.body,
    };
    get.mockImplementation(async (url: string) => {
        const key = Object.keys(answers).find((end) => url.endsWith(end));
        if (!key) throw new Error(`no answer for ${url}`);
        return { data: answers[key]!() };
    });
});

describe('scheduling a new AI class', () => {
    it('picks a batch, then lessons in order, and shows what it will cost', async () => {
        show();
        expect(text()).toContain('to see its lessons');
        await chooseBatch('Morning');

        fireEvent.click(await screen.findByRole('checkbox', { name: /Graphs/ }));
        fireEvent.click(screen.getByRole('checkbox', { name: /Speed/ }));
        expect(lessonIds()).toEqual(['slide-graphs', 'slide-speed']);
        expect(text()).toContain('About 5 minutes, about 50 credits');
        expect(text()).toContain(english.estimate.partial);
        expect(
            (screen.getByRole('checkbox', { name: /Raw notes/ }) as HTMLButtonElement).disabled
        ).toBe(true);

        fireEvent.click(screen.getByRole('button', { name: 'Move Speed up' }));
        expect(lessonIds()).toEqual(['slide-speed', 'slide-graphs']);
        fireEvent.click(screen.getByRole('button', { name: 'Remove Graphs' }));
        expect(lessonIds()).toEqual(['slide-speed']);
        // The teacher's own first language, until staff choose another.
        expect(form.getValues('aiClass.language')).toBe('en');
        expect(text()).not.toMatch(/(form|estimate|saved)\.\w|\{\{/);
    });

    it('lets go of the picks when the batch changes, and says so', async () => {
        show();
        await chooseBatch('Morning');
        fireEvent.click(await screen.findByRole('checkbox', { name: /Speed/ }));
        await chooseBatch('Evening');
        expect(form.getValues('aiClass')).toMatchObject({
            packageSessionId: 'batch-2',
            lessons: [],
        });
        expect(text()).toContain('were removed');
        fireEvent.click(await screen.findByRole('checkbox', { name: /Speed/ }));
        expect(text()).not.toContain('were removed');
    });

    it('asks for what is missing next to the field, and stops asking once it is there', async () => {
        show();
        fireEvent.click(screen.getByText('Next'));
        await waitFor(() => expect(form.formState.errors.aiClass?.packageSessionId).toBeTruthy());
        await chooseBatch('Morning');
        await waitFor(() => expect(form.formState.errors.aiClass?.lessons).toBeTruthy());
        expect(form.formState.errors.aiClass?.packageSessionId).toBeFalsy();
        fireEvent.click(await screen.findByRole('checkbox', { name: /Speed/ }));
        await waitFor(() => expect(form.formState.errors.aiClass).toBeFalsy());
    });

    it('explains a course with nothing prepared, and a list that fails, with a way on', async () => {
        answers['/lessons'] = refuse(404, samples.lessons_wrong_batch.body);
        show();
        await chooseBatch('Morning');
        expect(await screen.findByText('Batch not found in this institute')).toBeTruthy();
        answers['/lessons'] = () => ({
            ...course,
            chapters: [{ ...course.chapters[0]!, slides: [slide('raw', 'Raw', null, false)] }],
        });
        fireEvent.click(screen.getByRole('button', { name: english.retry }));
        expect(await screen.findByText(/No lesson of Physics is prepared/)).toBeTruthy();
    });

    it('shows a lesson the server refused as no longer prepared', async () => {
        show();
        await chooseBatch('Morning');
        fireEvent.click(await screen.findByRole('checkbox', { name: /Speed/ }));
        put.mockRejectedValue({
            response: { status: 422, data: samples.setup_put_not_prepared.body },
        });
        answers['/lessons'] = () => ({
            ...course,
            chapters: [
                { ...course.chapters[0]!, slides: [slide('slide-speed', 'Speed', null, false)] },
            ],
        });
        await act(async () => {
            expect(await step.save('live-1', form.getValues())).toBe(false);
        });
        expect(text()).toContain(samples.setup_put_not_prepared.body.detail);
        expect(await screen.findByText(english.form.noLongerPrepared)).toBeTruthy();
    });
});

describe('opening a saved AI class', () => {
    it('stays an AI class when it is put into a form that began as another platform', async () => {
        show({ sessionPlatform: 'other' }, { ...BASE, id: 'live-1' });
        await waitFor(() => expect(lessonIds()).toEqual(['slide-speed']));
        expect(form.getValues('sessionPlatform')).toBe('ai_class');
    });

    it('fills in what was saved, and marks a lesson that is not prepared any more', async () => {
        answers['/setup/live-1'] = () => ({
            ...samples.setup_get.body,
            slide_ids: ['slide-raw', 'slide-speed'],
            not_ready: ['slide-raw'],
            language: 'hi',
        });
        show({ id: 'live-1' });
        await waitFor(() => expect(lessonIds()).toEqual(['slide-raw', 'slide-speed']));
        expect(await screen.findByText(english.form.noLongerPrepared)).toBeTruthy();
        await screen.findByText(english.form.teacher);
        expect(form.getValues('aiClass.language')).toBe('hi');
    });

    it('does not start from what this browser remembered an hour ago', async () => {
        client.setQueryData(
            ['ai-class', 'setup', 'live-1'],
            { ...samples.setup_get.body, slide_ids: ['slide-old'] },
            { updatedAt: Date.now() - 60 * 60 * 1000 }
        );
        show({ id: 'live-1' });
        await waitFor(() => expect(lessonIds()).toEqual(['slide-speed']));
    });

    it('shows an AI class as one after the feature is switched off, and can still be saved', async () => {
        answers['/availability'] = () => ({ enabled: false, link_type: 'ai_class' });
        show({ id: 'live-1' });
        expect(await screen.findByText(english.form.featureOff)).toBeTruthy();
        expect(within(document.body).getByText('Speed, distance and time')).toBeTruthy();
        await act(async () => {
            expect(await form.trigger()).toBe(true);
            expect(await step.save('live-1', form.getValues())).toBe(true);
        });
        expect(put).not.toHaveBeenCalled();
        expect(form.getValues('sessionPlatform')).toBe('ai_class');
    });

    it('shows the lessons of a class that is being given, and no way to change them', async () => {
        answers['/setup/live-1'] = () => ({ ...samples.setup_get.body, locked: true });
        show({ id: 'live-1' });
        expect(await screen.findByText(english.form.locked)).toBeTruthy();
        expect(within(document.body).getByText('Speed, distance and time')).toBeTruthy();
        expect(text()).not.toContain(english.form.lessons);
        expect(screen.queryByRole('checkbox')).toBeNull();
        expect(screen.queryByRole('button', { name: /^Remove / })).toBeNull();
        await act(async () => {
            expect(await form.trigger()).toBe(true);
            expect(await step.save('live-1', form.getValues())).toBe(true);
        });
        expect(put).not.toHaveBeenCalled();
    });

    it('learns that the class began while the form was open, and shows its real lessons', async () => {
        show({ id: 'live-1' });
        await waitFor(() => expect(lessonIds()).toEqual(['slide-speed']));
        const sentence = 'This class has already begun, so its lessons can no longer be changed.';
        put.mockRejectedValue({
            response: { status: 409, data: { detail: { reason: 'started', message: sentence } } },
        });
        answers['/setup/live-1'] = () => ({ ...samples.setup_get.body, locked: true });
        await act(async () => {
            expect(await step.save('live-1', form.getValues())).toBe(true);
        });
        expect(await screen.findByText(english.form.locked)).toBeTruthy();
        await waitFor(() => expect(form.getValues('aiClass')?.locked).toBe(true));
        expect(lessonIds()).toEqual(['slide-speed']);
    });

    it('learns from a refusal that the feature is off, so the next save goes through', async () => {
        answers['/availability'] = refuse(500);
        answers['/lessons'] = refuse(500);
        show({ id: 'live-1' });
        await waitFor(() => expect(lessonIds()).toEqual(['slide-speed']));
        put.mockRejectedValue({
            response: {
                status: 404,
                data: { detail: { reason: 'off', message: 'Switched off.' } },
            },
        });
        answers['/availability'] = () => ({ enabled: false, link_type: 'ai_class' });
        await act(async () => {
            expect(await step.save('live-1', form.getValues())).toBe(false);
        });
        expect(step.saveError).toBe('Switched off.');
        expect(await screen.findByText(english.form.featureOff)).toBeTruthy();
        await act(async () => {
            expect(await step.save('live-1', form.getValues())).toBe(true);
        });
    });
});
