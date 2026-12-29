import type { ReactNode } from 'react';
import { act, renderHook, waitFor } from '@testing-library/react';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { useForm } from 'react-hook-form';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import type { z } from 'zod';

const { get, put, toastError } = vi.hoisted(() => ({
    get: vi.fn(),
    put: vi.fn(),
    toastError: vi.fn(),
}));
vi.mock('@/lib/auth/axiosInstance', () => ({ default: { get, put } }));
vi.mock('@/lib/auth/instituteUtils', () => ({ getCurrentInstituteId: () => 'inst-1' }));
vi.mock('sonner', () => ({ toast: { error: toastError } }));

import samples from '../../-utils/__fixtures__/ai-class-http.json';
import { useAiClassSetup } from '../../-services/ai-class';
import { buildStreamingOptions } from '../-constants/options';
import type { sessionFormSchema } from '../-schema/schema';
import { offerAiClass, useAiClassStep } from './useAiClassStep';

type FormValues = z.infer<typeof sessionFormSchema>;

const t = ((key: string) => key) as unknown as Parameters<typeof buildStreamingOptions>[0];
const ordinary = buildStreamingOptions(t);
const aiClass = buildStreamingOptions(t, { withAiClass: true }).find((o) => o.value === 'ai_class');
const values = (options: { value: string }[]) => options.map((o) => o.value);

const picks = {
    packageSessionId: 'batch-1',
    lessons: [{ slideId: 'slide-1', title: 'Speed', minutes: 5 }],
    language: 'en',
    face: false,
    assistants: [],
    waitForAssistant: false,
    record: true,
    camera: 'on',
    showNames: false,
    answers: 'draft',
    lead: 'ai',
};
const saved = samples.setup_put.body;

const start = (formValues: Partial<FormValues>, enabled: boolean) => {
    get.mockImplementation(async (url: string) =>
        url.endsWith('/availability') ? { data: { enabled } } : { data: saved }
    );
    const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
    const wrapper = ({ children }: { children: ReactNode }) => (
        <QueryClientProvider client={client}>{children}</QueryClientProvider>
    );
    return renderHook(
        () => {
            const form = useForm<FormValues>({ defaultValues: formValues as FormValues });
            return {
                form,
                step: useAiClassStep(form),
                setup: useAiClassSetup(formValues.id ?? undefined),
            };
        },
        { wrapper }
    );
};

beforeEach(() => vi.clearAllMocks());

describe('which platforms step 1 offers', () => {
    it('leaves AI class out of the ordinary list, which the bulk grid uses too', () => {
        expect(values(ordinary)).not.toContain('ai_class');
        expect(aiClass).toBeDefined();
    });

    it('offers it for a new class, and only when the institute has it', () => {
        const offered = (enabled: boolean) =>
            values(offerAiClass(ordinary, aiClass, { isSaved: false, isAiClass: false, enabled }));
        expect(offered(true)).toEqual([...values(ordinary), 'ai_class']);
        expect(offered(false)).toEqual(values(ordinary));
    });

    it('keeps it in the list of a new class that already chose it, whatever is said later', () => {
        expect(
            values(
                offerAiClass(ordinary, aiClass, { isSaved: false, isAiClass: true, enabled: false })
            )
        ).toContain('ai_class');
    });

    it('cannot be swapped in or out once the class is saved', () => {
        const offered = (isAiClass: boolean, enabled: boolean) =>
            values(offerAiClass(ordinary, aiClass, { isSaved: true, isAiClass, enabled }));
        expect(offered(false, true)).toEqual(values(ordinary));
        expect(offered(true, true)).toEqual(['ai_class']);
        expect(offered(true, false)).toEqual(['ai_class']);
    });
});

describe('an AI class on the form', () => {
    it('is live, once, online, with no link', () => {
        const { result } = start(
            {
                sessionPlatform: 'ai_class',
                defaultLink: 'https://example.com/x',
                meetingType: 'weekly',
                deliveryMode: 'BOTH',
                venueId: 'room-1',
                allowPause: true,
            } as Partial<FormValues>,
            true
        );
        const form = result.current.form.getValues();
        expect(form.defaultLink).toBe('');
        expect(form.meetingType).toBe('once');
        expect(form.sessionType).toBe('live');
        expect(form.deliveryMode).toBe('ONLINE');
        expect(form.venueId).toBe('');
        expect(form.allowPause).toBe(false);
    });

    it('leaves every other platform alone', () => {
        const { result } = start(
            {
                sessionPlatform: 'other',
                defaultLink: 'https://example.com/x',
            } as Partial<FormValues>,
            true
        );
        expect(result.current.form.getValues('defaultLink')).toBe('https://example.com/x');
    });
});

describe('saving what the class teaches', () => {
    const data = { sessionPlatform: 'ai_class', aiClass: picks } as unknown as FormValues;

    it('sends the picks for the class that was just saved', async () => {
        put.mockResolvedValue({ data: saved });
        const { result } = start(data, true);
        await act(async () => {
            expect(await result.current.step.save('live-1', data)).toBe(true);
        });
        expect(put.mock.calls[0]?.[0]).toMatch(/\/tutor-class\/v1\/setup\/live-1$/);
        expect(put.mock.calls[0]?.[1]).toEqual({
            agenda: [{ kind: 'lesson', slide_id: 'slide-1' }],
            assistants: [],
            wait_for_assistant: false,
            record: true,
            camera: 'on',
            show_names: false,
            answers: 'draft',
            lead: 'ai',
            package_session_id: 'batch-1',
            language: 'en',
            face: false,
        });
    });

    it('keeps the admin on step 1 with the server sentence when it is refused', async () => {
        put.mockRejectedValue({ response: { data: samples.setup_put_not_prepared.body } });
        const { result } = start(data, true);
        await act(async () => {
            expect(await result.current.step.save('live-1', data)).toBe(false);
        });
        expect(result.current.step.saveError).toBeTruthy();
        expect(JSON.stringify(samples.setup_put_not_prepared.body)).toContain(
            result.current.step.saveError
        );
        expect(toastError).toHaveBeenCalledWith(result.current.step.saveError);
    });

    it('lets the rest of an edit through when the class began while the form was open', async () => {
        const sentence = 'This class has already begun, so its lessons can no longer be changed.';
        put.mockRejectedValue({
            response: { status: 409, data: { detail: { reason: 'started', message: sentence } } },
        });
        const { result } = start({ ...data, id: 'live-1' }, true);
        await act(async () => {
            expect(await result.current.step.save('live-1', data)).toBe(true);
        });
        expect(put).toHaveBeenCalledTimes(1);
        expect(toastError).toHaveBeenCalledWith(sentence);
        expect(result.current.step.saveError).toBeNull();
        // the edited picks are let go: the block shows the lessons the class really has
        expect(result.current.form.getValues('aiClass')).toBeUndefined();
    });

    it('does not send lessons for a class that is being given', async () => {
        const { result } = start(data, true);
        const locked = { ...data, aiClass: { ...picks, locked: true } } as unknown as FormValues;
        await act(async () => {
            expect(await result.current.step.save('live-1', locked)).toBe(true);
        });
        expect(put).not.toHaveBeenCalled();
        expect(toastError).not.toHaveBeenCalled();
    });

    it('still lets a saved class be edited after the feature is switched off', async () => {
        const { result } = start({ ...data, id: 'live-1' }, false);
        await waitFor(() => expect(result.current.setup.data).toBeTruthy());
        await waitFor(() =>
            expect(get.mock.calls.some(([url]) => String(url).endsWith('/availability'))).toBe(true)
        );
        await act(async () => {
            expect(await result.current.step.save('live-1', data)).toBe(true);
        });
        expect(put).not.toHaveBeenCalled();
    });

    it('does nothing for any other platform', async () => {
        const { result } = start(data, true);
        await act(async () => {
            expect(
                await result.current.step.save('live-1', { ...data, sessionPlatform: 'bbb' })
            ).toBe(true);
        });
        expect(put).not.toHaveBeenCalled();
    });
});
