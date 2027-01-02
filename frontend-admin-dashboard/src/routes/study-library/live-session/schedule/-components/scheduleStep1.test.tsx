import { useEffect, type ReactNode } from 'react';
import { act, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

/** The whole of step 1, with only the network, the router and the text editor stood in for. */
const { get, put, createStep1, navigate, institute, settings } = vi.hoisted(() => ({
    get: vi.fn(),
    put: vi.fn(),
    createStep1: vi.fn(),
    navigate: vi.fn(),
    institute: {
        id: 'inst-1',
        batches_for_sessions: [
            {
                id: 'batch-1',
                level: { level_name: 'Morning' },
                package_dto: { id: 'course-1', package_name: 'Physics' },
                session: { session_name: '2026' },
            },
        ],
    },
    settings: { current: null as unknown },
}));
vi.mock('@/lib/auth/axiosInstance', () => ({ default: { get, put } }));
vi.mock('@/lib/auth/instituteUtils', async (original) => ({
    ...(await original<object>()),
    getCurrentInstituteId: () => 'inst-1',
}));
vi.mock('@/routes/settings/-components/absence-followup/staff-options', () => ({
    useAbsenceStaffOptions: () => ({ staff: [] }),
}));
vi.mock('@/services/upload_file', () => ({
    getPublicUrl: vi.fn(async () => ''),
    UploadFileInS3: vi.fn(),
}));
vi.mock('@/services/student-list-section/getInstituteDetails', () => ({
    useInstituteQuery: () => ({ queryKey: ['institute'], queryFn: async () => institute }),
}));
vi.mock('@/routes/assessment/assessment-list/-utils.ts/useFiltersData', () => ({
    useFilterDataForAssesment: () => ({ SubjectFilterData: [] }),
}));
vi.mock('@/hooks/useLiveSessionSettings', () => ({
    useLiveSessionSettings: () => ({ settings: settings.current, isLoading: false }),
}));
vi.mock('@/components/editor/RichTextEditor', () => ({ RichTextEditor: () => null }));
vi.mock('@tanstack/react-router', async (original) => ({
    ...(await original<object>()),
    useNavigate: () => navigate,
}));
vi.mock('../-services/utils', async (original) => ({
    ...(await original<object>()),
    createLiveSessionStep1: createStep1,
}));

import { DEFAULT_LIVE_SESSION_SETTINGS } from '@/services/live-session-settings';
import samples from '../../-utils/__fixtures__/ai-class-http.json';
import { useSessionDetailsStore } from '../../-store/useSessionDetailsStore';
import { useLiveSessionStore } from '../-store/sessionIdstore';
import ScheduleStep1 from './scheduleStep1';

beforeAll(() => {
    // Radix asks for these, and jsdom has none of them.
    Element.prototype.scrollIntoView = vi.fn();
    Element.prototype.hasPointerCapture = vi.fn(() => false);
    globalThis.ResizeObserver = class {
        observe() {}
        unobserve() {}
        disconnect() {}
    } as unknown as typeof ResizeObserver;
});

let enabled: boolean;
beforeEach(() => {
    vi.clearAllMocks();
    enabled = true;
    settings.current = DEFAULT_LIVE_SESSION_SETTINGS;
    useLiveSessionStore.setState({ sessionId: '', isEdit: false, step1Data: null });
    useSessionDetailsStore.setState({ sessionDetails: null });
    createStep1.mockResolvedValue({ id: 'live-1' });
    put.mockResolvedValue({ data: samples.setup_put.body });
    get.mockImplementation(async (url: string) => {
        if (url.endsWith('/availability')) {
            return { data: enabled ? samples.availability_staff.body : { enabled: false } };
        }
        if (url.endsWith('/lessons')) return { data: samples.lessons.body };
        if (url.endsWith('/setup/live-1')) return { data: samples.setup_get.body };
        return { data: null };
    });
});

/** As the page around step 1 does for a class that is not being edited. */
function Step1Page() {
    const { clearSessionId, clearStep1Data } = useLiveSessionStore();
    useEffect(() => {
        clearSessionId();
        clearStep1Data();
    }, [clearSessionId, clearStep1Data]);
    return <ScheduleStep1 />;
}
const show = async () => {
    const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
    client.setQueryData(['institute'], institute);
    const view = render(<Step1Page />, {
        wrapper: ({ children }: { children: ReactNode }) => (
            <QueryClientProvider client={client}>{children}</QueryClientProvider>
        ),
    });
    await waitFor(() => expect(view.container.querySelector('form')).toBeTruthy());
    await act(async () => undefined);
    return view;
};
/** The hidden native select that Radix keeps in step with the one people see. */
const platformSelect = () =>
    [...document.querySelectorAll('select')].find((s) =>
        [...s.options].some((o) => ['bbb', 'ai_class'].includes(o.value))
    )!;
const platforms = () => [...platformSelect().options].map((o) => o.value).filter(Boolean);
const choosePlatform = (value: string) =>
    act(async () => {
        fireEvent.change(platformSelect(), { target: { value } });
    });
const typeInto = (name: string, value: string) =>
    act(async () => {
        const input = document.querySelector(`input[name="${name}"]`)!;
        fireEvent.change(input, { target: { value } });
    });
const next = () =>
    act(async () => {
        fireEvent.submit(document.querySelector('form')!);
    });
const sent = (call = 0) => createStep1.mock.calls[call]?.[0];

describe('step 1: every other class', () => {
    it('offers and shows nothing new while the institute does not have AI classes', async () => {
        enabled = false;
        await show();
        expect(platforms()).not.toContain('ai_class');
        expect(platforms()).toHaveLength(6);
        expect(document.querySelector('input[name="defaultLink"]')).toBeTruthy();
    });

    it('still needs a link, and is saved with it, without a word to the AI service', async () => {
        await show();
        await typeInto('title', 'Physics');
        await next();
        expect(createStep1).not.toHaveBeenCalled();
        await typeInto('defaultLink', 'https://meet.google.com/abc-defg-hij');
        await next();
        await waitFor(() => expect(createStep1).toHaveBeenCalledTimes(1));
        expect(sent()).toMatchObject({
            title: 'Physics',
            link_type: 'google meet',
            default_meet_link: 'https://meet.google.com/abc-defg-hij',
            recurrence_type: 'once',
        });
        expect(sent().session_id).toBeUndefined();
        expect(put).not.toHaveBeenCalled();
        await waitFor(() => expect(navigate).toHaveBeenCalled());
    });

    it('updates the same class when staff come back from step 2', async () => {
        const first = await show();
        await typeInto('title', 'Physics');
        await typeInto('defaultLink', 'https://meet.google.com/abc-defg-hij');
        await next();
        await waitFor(() => expect(navigate).toHaveBeenCalled());
        first.unmount();
        await show();
        await next();
        await waitFor(() => expect(createStep1).toHaveBeenCalledTimes(2));
        expect(sent(1).session_id).toBe('live-1');
    });
});

describe('step 1: an AI class', () => {
    const fillIn = async () => {
        await waitFor(() => expect(platforms()).toContain('ai_class'));
        await typeInto('title', 'Speed');
        await typeInto('defaultLink', 'https://zoom.us/j/123');
        await choosePlatform('ai_class');
        expect(document.querySelector('input[name="defaultLink"]')).toBeNull();
        fireEvent.click(await screen.findByRole('button', { name: 'form.addLessons' }));
        const picker = screen
            .getAllByRole('combobox')
            .find((el) => el.textContent?.includes('form.coursePlaceholder'))!;
        fireEvent.click(picker);
        fireEvent.click(await screen.findByRole('option', { name: /Physics/ }));
        fireEvent.click(await screen.findByRole('checkbox', { name: /Speed, distance/ }));
        await act(async () => undefined);
    };

    it('is saved live, once, with no link, and then given its lessons', async () => {
        await show();
        await fillIn();
        await next();
        await waitFor(() => expect(navigate).toHaveBeenCalledTimes(1));
        expect(sent()).toMatchObject({
            link_type: 'ai_class',
            default_meet_link: '',
            recurrence_type: 'once',
            added_schedules: [],
            bbb_config: null,
        });
        expect(put.mock.calls[0]?.[0]).toMatch(/\/setup\/live-1$/);
        expect(put.mock.calls[0]?.[1]).toMatchObject({
            agenda: [{ kind: 'lesson', slide_id: 'slide-speed' }],
            package_session_id: 'batch-1',
            language: 'en',
        });
        expect(useLiveSessionStore.getState().step1Data?.aiClass?.packageSessionId).toBe('batch-1');
    });

    it('waits on step 1 when its lessons are refused, and tries again on the same class', async () => {
        await show();
        await fillIn();
        put.mockRejectedValueOnce({
            response: { status: 422, data: samples.setup_put_not_prepared.body },
        });
        await next();
        await waitFor(() => expect(put).toHaveBeenCalledTimes(1));
        expect(await screen.findByText(/Raw notes/)).toBeTruthy();
        expect(navigate).not.toHaveBeenCalled();
        expect(platforms()).toEqual(['ai_class']);

        await next();
        await waitFor(() => expect(navigate).toHaveBeenCalledTimes(1));
        expect(sent(0).session_id).toBeUndefined();
        expect(sent(1).session_id).toBe('live-1');
        expect(put).toHaveBeenCalledTimes(2);
    });

    it('keeps its picks and its id when staff come back from step 2', async () => {
        const first = await show();
        await fillIn();
        await next();
        await waitFor(() => expect(navigate).toHaveBeenCalledTimes(1));
        first.unmount();

        await show();
        await screen.findByRole('button', { name: 'form.remove' });
        expect(platforms()).toEqual(['ai_class']);
        await next();
        await waitFor(() => expect(createStep1).toHaveBeenCalledTimes(2));
        expect(sent(1).session_id).toBe('live-1');
        expect(sent(1).link_type).toBe('ai_class');
    });

    it('gives the link field back when another platform is chosen instead', async () => {
        await show();
        await fillIn();
        await choosePlatform('other');
        await typeInto('defaultLink', 'https://example.com/class');
        await next();
        await waitFor(() => expect(createStep1).toHaveBeenCalledTimes(1));
        expect(sent()).toMatchObject({
            link_type: 'other',
            default_meet_link: 'https://example.com/class',
        });
        expect(put).not.toHaveBeenCalled();
    });
});
