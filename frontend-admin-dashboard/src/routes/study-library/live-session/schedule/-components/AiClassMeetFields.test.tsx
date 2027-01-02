import { useEffect, useState, type ReactNode } from 'react';
import { act, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { zodResolver } from '@hookform/resolvers/zod';
import i18next from 'i18next';
import { FormProvider, useForm, type UseFormReturn } from 'react-hook-form';
import { I18nextProvider, initReactI18next } from 'react-i18next';
import { beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';
import type { z } from 'zod';

const { get, put, post, del } = vi.hoisted(() => ({
    get: vi.fn(),
    put: vi.fn(),
    post: vi.fn(),
    del: vi.fn(),
}));
vi.mock('@/lib/auth/axiosInstance', () => ({ default: { get, put, post, delete: del } }));
vi.mock('@/routes/settings/-components/absence-followup/staff-options', () => ({
    useAbsenceStaffOptions: () => ({ staff: [] }),
}));
vi.mock('@/lib/auth/instituteUtils', () => ({ getCurrentInstituteId: () => 'inst-1' }));
vi.mock('@/services/upload_file', () => ({ getPublicUrl: vi.fn(async () => '') }));
vi.mock('sonner', () => ({ toast: { error: vi.fn() } }));

import english from '../../../../../../public/locales/en/studyLibraryAiClass.json';
import samples from '../../-utils/__fixtures__/ai-class-http.json';
import { transformFormToDTOStep1 } from '../../-constants/helper';
import { NOTHING_PICKED, type MeetingAi } from '../../-utils/ai-class';
import { useAiClassStep } from '../-hooks/useAiClassStep';
import { sessionFormSchema } from '../-schema/schema';
import { toast } from 'sonner';
import { AiClassMeetFields } from './AiClassMeetFields';

type FormValues = z.infer<typeof sessionFormSchema>;
const words = english.meeting;

const i18n = i18next.createInstance();
beforeAll(async () => {
    await i18n.use(initReactI18next).init({
        lng: 'en',
        resources: { en: { studyLibraryAiClass: english } },
        interpolation: { escapeValue: false },
    });
    globalThis.ResizeObserver = class {
        observe() {}
        unobserve() {}
        disconnect() {}
    } as unknown as typeof ResizeObserver;
});

const BASE = {
    events: '1',
    title: 'Speed, distance and time',
    startTime: '2030-01-01T10:00',
    endDate: '',
    durationMinutes: '30',
    durationHours: '0',
    defaultLink: '',
    sessionPlatform: 'bbb',
    meetingType: 'once',
    sessionType: 'live',
    streamingType: 'embed',
    allowRewind: false,
    allowPause: false,
    timeZone: 'Asia/Kolkata',
    enableWaitingRoom: false,
    recurringSchedule: [],
    bbbAiClass: 'OFF',
} as unknown as FormValues;
const lesson = { slideId: 'slide-1', title: 'Speed', minutes: 5 };

let form: UseFormReturn<FormValues>;
let step: ReturnType<typeof useAiClassStep>;
let availability: Record<string, unknown>;
let setup: () => unknown;
const submitted = vi.fn();

function Step1({ opened }: { opened?: Partial<FormValues> }) {
    const [ready, setReady] = useState(!opened);
    form = useForm<FormValues>({ resolver: zodResolver(sessionFormSchema), defaultValues: BASE });
    step = useAiClassStep(form);
    useEffect(() => {
        if (!opened) return;
        form.reset({ ...BASE, ...opened });
        setReady(true);
    }, [opened]);
    if (!ready) return null;
    return (
        <FormProvider {...form}>
            <form onSubmit={form.handleSubmit(submitted)}>
                {step.offersMeeting ? (
                    <AiClassMeetFields batches={[]} saveError={step.saveError} />
                ) : (
                    'no choice'
                )}
                <button type="submit">Next</button>
            </form>
        </FormProvider>
    );
}
const show = (opened?: Partial<FormValues>) => {
    const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
    return render(<Step1 opened={opened} />, {
        wrapper: ({ children }: { children: ReactNode }) => (
            <I18nextProvider i18n={i18n}>
                <QueryClientProvider client={client}>{children}</QueryClientProvider>
            </I18nextProvider>
        ),
    });
};
const text = () => document.body.textContent ?? '';
const choose = async (choice: MeetingAi) =>
    fireEvent.click(await screen.findByRole('radio', { name: words[choice] }));
const save = async () => {
    let went: boolean | undefined;
    await act(async () => {
        went = await step.save('live-1', form.getValues());
    });
    return went;
};
/** What the class itself is saved with. */
const saysOfAi = (values: Partial<FormValues> = {}) =>
    transformFormToDTOStep1(
        { ...form.getValues(), ...values } as Parameters<typeof transformFormToDTOStep1>[0],
        'inst-1',
        [],
        undefined,
        undefined,
        null
    ).bbb_config?.ai_class;

beforeEach(() => {
    vi.clearAllMocks();
    availability = {
        enabled: true,
        meeting: true,
        link_type: 'ai_class',
        credits_per_minute: 10,
        teacher: { name: 'Asha', avatar_file_id: null, languages: ['en'], face_available: false },
    };
    setup = () => {
        throw { response: { status: 404 } };
    };
    get.mockImplementation(async (url: string) => ({
        data: url.endsWith('/availability')
            ? availability
            : url.endsWith('/lessons')
              ? samples.lessons.body
              : setup(),
    }));
    put.mockResolvedValue({ data: { ...samples.setup_put.body, host: 'bbb' } });
    del.mockResolvedValue({ data: { removed: true } });
});

describe('the AI teacher in a Vacademy Meet class', () => {
    it('is offered only where it is switched on, and is off until somebody chooses', async () => {
        show();
        expect(await screen.findByRole('radio', { name: words.OFF })).toBeChecked();
        expect(text()).not.toContain(english.form.inThisClass);
        expect(saysOfAi()).toBe('OFF');
        expect(step.hasMoreToSave(form.getValues())).toBe(false);
        expect(await save()).toBe(true);
        expect(put).not.toHaveBeenCalled();
        expect(del).not.toHaveBeenCalled();
    });

    it('is not offered elsewhere, not even where AI classes themselves are on', async () => {
        for (const meeting of [undefined, false]) {
            availability.meeting = meeting;
            const { unmount } = show();
            await waitFor(() => expect(get).toHaveBeenCalled());
            await waitFor(() => expect(text()).toContain('no choice'));
            unmount();
        }
    });

    it('can help a teacher with nothing prepared', async () => {
        show();
        await choose('TEACHER');
        expect(await screen.findByText(words.optional)).toBeInTheDocument();
        for (const elsewhere of [
            english.assistants.title,
            english.learners.title,
            english.form.record,
        ]) {
            expect(screen.queryByText(elsewhere)).toBeNull();
        }
        fireEvent.click(screen.getByRole('button', { name: 'Next' }));
        await waitFor(() => expect(submitted).toHaveBeenCalled());
        expect(saysOfAi()).toBe('TEACHER');
        expect(await save()).toBe(true);
        expect(put.mock.calls[0]?.[0]).toMatch(/\/setup\/live-1$/);
        expect(put.mock.calls[0]?.[1]).toMatchObject({
            host: 'bbb',
            lead: 'person',
            agenda: [],
            assistants: [],
            wait_for_assistant: false,
            camera: 'off',
            show_names: false,
            answers: 'auto',
        });
    });

    it('needs something to teach when the AI teacher gives the class', async () => {
        show();
        await choose('AI');
        fireEvent.click(screen.getByRole('button', { name: 'Next' }));
        expect(await screen.findByRole('alert')).toBeInTheDocument();
        expect(submitted).not.toHaveBeenCalled();
        // The complaint goes when a teacher teaches after all.
        await choose('TEACHER');
        await waitFor(() => expect(screen.queryByRole('alert')).toBeNull());
        await choose('AI');
        act(() => form.setValue('aiClass', { ...NOTHING_PICKED, lessons: [lesson] }));
        fireEvent.click(screen.getByRole('button', { name: 'Next' }));
        await waitFor(() => expect(submitted).toHaveBeenCalled());
        expect(saysOfAi()).toBe('AI');
        await save();
        expect(put.mock.calls[0]?.[1]).toMatchObject({
            host: 'bbb',
            lead: 'ai',
            record: true,
            agenda: [{ kind: 'lesson', slide_id: 'slide-1' }],
        });
    });

    it('waits for a topic that is still being prepared, beside a teacher too', async () => {
        show();
        await choose('TEACHER');
        const topic = {
            slideId: 'item:t1',
            itemId: 't1',
            kind: 'topic' as const,
            title: 'Graphs',
            minutes: null,
            status: 'FAILED' as const,
            unprepared: true,
        };
        await screen.findByText(words.optional);
        act(() => form.setValue('aiClass', { ...NOTHING_PICKED, lessons: [topic] }));
        fireEvent.click(screen.getByRole('button', { name: 'Next' }));
        expect(await screen.findByRole('alert')).toBeInTheDocument();
        expect(submitted).not.toHaveBeenCalled();
    });

    it('shows what was saved, and says when the class repeats', async () => {
        setup = () => ({ ...samples.setup_get.body, host: 'bbb', lead: 'person' });
        show({
            id: 'live-1',
            bbbAiClass: 'TEACHER',
            meetingType: 'weekly' as FormValues['meetingType'],
        });
        await waitFor(() => expect(form.getValues('aiClass')?.lessons.length).toBeGreaterThan(0));
        expect(text()).toContain(words.repeats);
        expect(text()).toContain(words.charge);
    });

    it('is taken out again, also when the class moves to another platform', async () => {
        setup = () => ({ ...samples.setup_get.body, host: 'bbb', lead: 'person' });
        const { unmount } = show({ id: 'live-1', bbbAiClass: 'TEACHER' });
        await waitFor(() => expect(form.getValues('aiClass')).toBeTruthy());
        await choose('OFF');
        expect(saysOfAi()).toBe('OFF');
        expect(step.hasMoreToSave(form.getValues())).toBe(true);
        expect(await save()).toBe(true);
        expect(del.mock.calls[0]?.[0]).toMatch(/\/setup\/live-1$/);
        expect(put).not.toHaveBeenCalled();
        unmount();

        del.mockClear().mockRejectedValue({ response: { status: 409 } });
        show({ id: 'live-1', bbbAiClass: 'AI' });
        await waitFor(() => expect(form.getValues('aiClass')).toBeTruthy());
        act(() => form.setValue('sessionPlatform', 'zoom'));
        expect(await save()).toBe(true); // tidying away is not worth stopping anybody
        expect(del).toHaveBeenCalledTimes(1);
    });

    it('is not there for a class held in a room', async () => {
        show();
        await choose('TEACHER');
        const inRoom = { deliveryMode: 'IN_PERSON' as const };
        expect(saysOfAi(inRoom)).toBe('OFF');
        act(() => form.setValue('deliveryMode', 'IN_PERSON'));
        expect(await save()).toBe(true);
        expect(put).not.toHaveBeenCalled();
    });

    it('does not empty what could not be loaded', async () => {
        setup = () => {
            throw { response: { status: 500 } };
        };
        show({ id: 'live-1', bbbAiClass: 'TEACHER' });
        expect(await screen.findByText(english.form.setupFailed)).toBeInTheDocument();
        expect(await save()).toBe(false);
        expect(put).not.toHaveBeenCalled();
        expect(step.saveError).toBe(english.form.setupFailed);
    });

    it('who teaches cannot be changed while a date of the class is on, only undone', async () => {
        setup = () => ({ ...samples.setup_get.body, host: 'bbb', lead: 'person', locked: true });
        show({ id: 'live-1', bbbAiClass: 'TEACHER' });
        expect(await screen.findByText(words.locked)).toBeInTheDocument();
        expect(screen.getByRole('radio', { name: words.AI })).toBeDisabled();
        await choose('OFF');
        expect(screen.getByRole('radio', { name: words.AI })).toBeDisabled();
        await choose('TEACHER'); // back to how it was
        expect(screen.getByRole('radio', { name: words.TEACHER })).toBeChecked();
        expect(await save()).toBe(true);
        expect(put).not.toHaveBeenCalled();
    });

    it('a date that began while the form was open keeps who teaches, and the rest is saved', async () => {
        let locked = false;
        setup = () => ({ ...samples.setup_get.body, host: 'bbb', lead: 'person', locked });
        show({ id: 'live-1', bbbAiClass: 'TEACHER' });
        await waitFor(() => expect(form.getValues('aiClass')?.lessons.length).toBeGreaterThan(0));
        await choose('AI');
        const settle = async () => {
            let settled = form.getValues();
            await act(async () => {
                settled = await step.whoMayTeach(form.getValues());
            });
            return settled;
        };
        expect((await settle()).bbbAiClass).toBe('AI'); // nothing is on: as chosen
        locked = true;
        act(() => form.setValue('title', 'A new title'));
        const kept = await settle();
        expect(kept).toMatchObject({ bbbAiClass: 'TEACHER', title: 'A new title' });
        expect(toast.error).toHaveBeenCalledWith(words.locked);
        expect(screen.getByRole('radio', { name: words.TEACHER })).toBeChecked();
        let went: boolean | undefined;
        await act(async () => {
            went = await step.save('live-1', kept);
        });
        expect(went).toBe(true);
        expect(put).not.toHaveBeenCalled();
        // Taking her out is always possible, and a class nobody saved yet has nothing to ask about.
        get.mockClear();
        await choose('OFF');
        expect((await settle()).bbbAiClass).toBe('OFF');
        expect(get).not.toHaveBeenCalled();
    });

    it('tells whoever hides the number of learners from hosts that her panel shows it', async () => {
        show();
        await choose('TEACHER');
        expect(screen.queryByText(words.countShown)).toBeNull();
        act(() => form.setValue('bbbHostShowParticipantCount', false));
        expect(await screen.findByText(words.countShown)).toBeInTheDocument();
    });

    it('stays as it was after it is switched off for the institute, and can be taken out', async () => {
        availability.meeting = false;
        setup = () => ({ ...samples.setup_get.body, host: 'bbb', lead: 'person' });
        show({ id: 'live-1', bbbAiClass: 'TEACHER' });
        expect(await screen.findByText(words.featureOff)).toBeInTheDocument();
        expect(screen.getByRole('radio', { name: words.AI })).toBeDisabled();
        expect(saysOfAi()).toBe('TEACHER');
        expect(await save()).toBe(true);
        expect(put).not.toHaveBeenCalled();
        await choose('OFF');
        await save();
        expect(del).toHaveBeenCalledTimes(1);
    });
});
