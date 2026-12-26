import { act, cleanup, fireEvent, render, screen } from '@testing-library/react';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

const axiosMock = vi.hoisted(() => ({
    get: vi.fn(),
    post: vi.fn(),
    put: vi.fn(),
    delete: vi.fn(),
}));
const role = vi.hoisted(() => ({ canEdit: true }));
vi.mock('@/lib/auth/axiosInstance', () => ({ default: axiosMock }));
vi.mock('@/constants/urls', () => ({ BASE_URL: 'https://api.test' }));
vi.mock('@/config/baseUrl', () => ({ BACKEND_BASE_URL: 'https://api.test' }));
vi.mock('@/lib/auth/instituteUtils', () => ({
    getCurrentInstituteId: () => 'inst-1',
    getActiveRoleDisplaySettingsKey: () => 'role',
    getRolesForCurrentInstitute: () => ['ADMIN'],
}));
vi.mock('@/services/display-settings', () => ({
    getDisplaySettingsFromCache: () => ({
        permissions: { canViewProfileDetails: true, canEditProfileDetails: role.canEdit },
    }),
}));
vi.mock('@/constants/display-settings/admin-defaults', () => ({
    getDefaultAdminDisplaySettings: () => ({}),
}));
vi.mock('@/constants/display-settings/teacher-defaults', () => ({
    getDefaultTeacherDisplaySettings: () => ({}),
}));
vi.mock('@/services/student-list-section/getAdminDetails', () => ({
    handleGetAdminDetails: () => ({
        queryKey: ['GET_ADMIN_DETAILS', 'user-1'],
        queryFn: async () => {
            throw new Error('the notice must not ask for the profile');
        },
    }),
}));
vi.mock('@/utils/userDetails', () => ({ getUserId: () => 'user-1' }));

import { SECOND_STEP_NOTICE_TEXT as TEXT, SecondStepNotice } from './SecondStepNotice';

const NOW = new Date('2026-12-24T10:00:00Z');
const HOUR = 60 * 60 * 1000;
const HINT = 'jo***@e***.com';
const STATUS_URL = 'https://api.test/auth-service/v1/second-step/status';
const SEND_URL = 'https://api.test/auth-service/v1/second-step/code';
const CONFIRM_URL = 'https://api.test/auth-service/v1/second-step/confirm';

let answer: Record<string, unknown>;
let client: QueryClient;

const refusal = (status: number, code: string) =>
    Object.assign(new Error('refused'), { response: { status, data: { code, message: 'x' } } });

/** Lets requests answer and moves the faked clock. */
const pass = (ms = 0) => act(() => vi.advanceTimersByTimeAsync(ms));

const show = async () => {
    const view = render(
        <QueryClientProvider client={client}>
            <SecondStepNotice />
        </QueryClientProvider>
    );
    await pass(1);
    return view;
};
const button = (name: string | RegExp) => screen.getByRole('button', { name });
const click = async (name: string | RegExp) => {
    fireEvent.click(button(name));
    await pass(1);
};
const typeCode = (value: string) =>
    fireEvent.change(screen.getByLabelText(TEXT.codeLabel), { target: { value } });

beforeEach(() => {
    vi.useFakeTimers();
    vi.setSystemTime(NOW);
    localStorage.clear();
    role.canEdit = true;
    client = new QueryClient();
    answer = {
        mode: 'LOG',
        applies: true,
        totp_enabled: false,
        methods: ['EMAIL'],
        email_hint: HINT,
        enforce_from: '2026-12-31T12:00:00Z',
        email_confirmed: false,
        phone_confirmed: false,
    };
    Object.values(axiosMock).forEach((fn) => fn.mockReset());
    axiosMock.get.mockImplementation(async (url: string) => ({
        data: url === STATUS_URL ? answer : [],
    }));
    axiosMock.post.mockImplementation(async (url: string) => {
        if (url === SEND_URL) return { data: { sent: true, channel: 'EMAIL' } };
        answer = { ...answer, email_confirmed: true };
        return { data: { confirmed: true, method: 'EMAIL' } };
    });
});

afterEach(() => {
    cleanup();
    client.clear();
    vi.useRealTimers();
});

describe('sign-in notice', () => {
    it('sends a code, confirms it and goes away once closed', async () => {
        const { container } = await show();
        const day = new Date('2026-12-31T12:00:00Z').toLocaleDateString(undefined, {
            day: 'numeric',
            month: 'long',
            year: 'numeric',
        });
        expect(screen.getByRole('region', { name: TEXT.title })).toBeInTheDocument();
        expect(screen.getByText(TEXT.before(day, 'EMAIL', HINT))).toBeInTheDocument();

        await click(TEXT.sendTest);
        expect(axiosMock.post).toHaveBeenCalledWith(SEND_URL, {
            channel: 'EMAIL',
            institute_id: 'inst-1',
        });
        expect(screen.getByLabelText(TEXT.codeLabel)).toHaveFocus();
        expect(button(TEXT.confirm)).toBeDisabled();

        typeCode('12 34-56');
        await click(TEXT.confirm);
        expect(axiosMock.post).toHaveBeenLastCalledWith(CONFIRM_URL, {
            method: 'EMAIL',
            code: '123456',
        });
        expect(screen.getByRole('status')).toHaveTextContent(TEXT.confirmed('EMAIL', HINT));
        expect(axiosMock.get).toHaveBeenCalledTimes(2);

        await click(TEXT.close);
        expect(container).toBeEmptyDOMElement();
    });

    it('allows another code after 30 seconds', async () => {
        await show();
        await click(TEXT.sendTest);
        expect(button(/^Send again in \d+ s$/)).toBeDisabled();
        for (let second = 0; second < 30; second += 1) await pass(1000);
        await click(TEXT.sendAgain);
        expect(axiosMock.post).toHaveBeenCalledTimes(2);
        expect(button(/^Send again in/)).toBeDisabled();
    });

    it('announces a wrong code and lets the person try again', async () => {
        await show();
        await click(TEXT.sendTest);
        axiosMock.post.mockRejectedValueOnce(refusal(401, 'SIGN_IN_STEP_WRONG_CODE'));
        typeCode('000000');
        await click(TEXT.confirm);
        expect(screen.getByRole('alert')).toHaveTextContent("That code didn't work");
        expect(screen.getByLabelText(TEXT.codeLabel)).toHaveValue('');
        expect(screen.getByLabelText(TEXT.codeLabel)).toHaveFocus();
    });

    it('announces the same refusal again on the next try', async () => {
        await show();
        await click(TEXT.sendTest);
        axiosMock.post.mockRejectedValueOnce(refusal(401, 'SIGN_IN_STEP_FRESH_CODE_REQUIRED'));
        typeCode('000000');
        await click(TEXT.confirm);
        expect(screen.getByRole('alert')).toHaveTextContent("That code didn't work");

        // The second try: the sentence goes away while the server is asked, then comes back.
        let refuse: (failure: unknown) => void = () => {};
        axiosMock.post.mockImplementationOnce(
            () => new Promise((_resolve, reject) => (refuse = reject))
        );
        typeCode('111111');
        await click(TEXT.confirm);
        expect(screen.queryByRole('alert')).not.toBeInTheDocument();
        await act(async () => refuse(refusal(401, 'SIGN_IN_STEP_FRESH_CODE_REQUIRED')));
        await pass(1);
        expect(screen.getByRole('alert')).toHaveTextContent("That code didn't work");
    });

    it('counts the wait from the clock, so a paused page does not make it longer', async () => {
        await show();
        await click(TEXT.sendTest);
        expect(button(/^Send again in \d+ s$/)).toBeDisabled();
        // The page was paused for 40 seconds: the clock moved, no tick ran in between.
        vi.setSystemTime(NOW.getTime() + 40_000);
        await pass(1000);
        expect(button(TEXT.sendAgain)).toBeEnabled();
    });

    it('says to wait after too many sends, and still takes the code already sent', async () => {
        axiosMock.post.mockRejectedValueOnce(refusal(429, 'SIGN_IN_STEP_TOO_MANY_SENDS'));
        await show();
        await click(TEXT.sendTest);
        expect(screen.getByRole('alert')).toHaveTextContent('Please wait a little');
        expect(screen.getByLabelText(TEXT.codeLabel)).toHaveFocus();
        expect(button(/^Send again in/)).toBeDisabled();
        typeCode('123456');
        await click(TEXT.confirm);
        expect(screen.getByRole('status')).toHaveTextContent('Confirmed');
    });

    it('hides for a day on "Remind me later" and then comes back', async () => {
        const first = await show();
        await click(TEXT.later);
        expect(first.container).toBeEmptyDOMElement();
        first.unmount();

        vi.setSystemTime(NOW.getTime() + 23 * HOUR);
        const second = await show();
        expect(second.container).toBeEmptyDOMElement();
        second.unmount();

        vi.setSystemTime(NOW.getTime() + 25 * HOUR);
        await show();
        expect(button(TEXT.sendTest)).toBeInTheDocument();
    });

    it('uses WhatsApp when there is no email', async () => {
        answer = { ...answer, mode: 'ENFORCE', email_hint: undefined, phone_hint: '******42' };
        await show();
        expect(screen.getByText(TEXT.started('WHATSAPP', '******42'))).toBeInTheDocument();
        await click(TEXT.sendTest);
        expect(axiosMock.post).toHaveBeenCalledWith(SEND_URL, {
            channel: 'WHATSAPP',
            institute_id: 'inst-1',
        });
    });

    it('offers only a reminder when there is no address', async () => {
        answer = { ...answer, email_hint: undefined };
        await show();
        expect(screen.getByText(TEXT.noAddress)).toBeInTheDocument();
        expect(screen.getAllByRole('button')).toEqual([button(TEXT.later)]);
    });

    it('warns when mail to the address does not go out', async () => {
        answer = { ...answer, email_takes_mail: false };
        const view = await show();
        const day = new Date('2026-12-31T12:00:00Z').toLocaleDateString(undefined, {
            day: 'numeric',
            month: 'long',
            year: 'numeric',
        });
        expect(screen.getByRole('region', { name: TEXT.title })).toBeInTheDocument();
        expect(screen.getByText(TEXT.refused(day, HINT))).toBeInTheDocument();
        expect(screen.getByText(/^Please correct it: open the profile menu/)).toBeInTheDocument();
        // No test code is offered: it could not arrive.
        expect(screen.getAllByRole('button')).toEqual([button(TEXT.later)]);
        view.unmount();

        role.canEdit = false;
        answer = { ...answer, mode: 'ENFORCE' };
        client.clear();
        await show();
        expect(screen.getByText(TEXT.refused(null, HINT))).toBeInTheDocument();
        expect(
            screen.getByText(/^Please ask your institute's administrator to correct it/)
        ).toBeInTheDocument();
    });

    it('turns into the warning when the test code cannot be sent', async () => {
        axiosMock.post.mockRejectedValueOnce(refusal(400, 'SIGN_IN_STEP_CANNOT_DELIVER'));
        await show();
        answer = { ...answer, email_takes_mail: false };
        await click(TEXT.sendTest);
        await pass(1);
        expect(screen.getByText(/We cannot send email to/)).toBeInTheDocument();
        expect(screen.queryByLabelText(TEXT.codeLabel)).toBeNull();
    });

    it('goes back to the test code once the address is corrected', async () => {
        answer = { ...answer, email_takes_mail: false };
        client.setQueryData(['GET_ADMIN_DETAILS', 'user-1'], { email: 'old@example.com' });
        await show();
        expect(screen.queryByRole('button', { name: TEXT.sendTest })).toBeNull();
        answer = { ...answer, email_takes_mail: undefined, email_hint: 'ne***@e***.com' };
        act(() => {
            client.setQueryData(['GET_ADMIN_DETAILS', 'user-1'], { email: 'new@example.com' });
        });
        await pass(1);
        await pass(1);
        expect(button(TEXT.sendTest)).toBeInTheDocument();
    });

    it('points to the place where this person can correct the address', async () => {
        const view = await show();
        await click(TEXT.sendTest);
        expect(screen.getByText(/choose View Profile Details/)).toBeInTheDocument();
        view.unmount();

        role.canEdit = false;
        await show();
        await click(TEXT.sendTest);
        expect(screen.getByText(/correct it under Teams/)).toBeInTheDocument();
    });

    it('asks for the status again when the person corrects their email', async () => {
        client.setQueryData(['GET_ADMIN_DETAILS', 'user-1'], { email: 'old@example.com' });
        await show();
        answer = { ...answer, email_hint: 'ne***@e***.com' };
        act(() => {
            client.setQueryData(['GET_ADMIN_DETAILS', 'user-1'], { email: 'new@example.com' });
        });
        // First the changed profile reaches the notice, which asks again; then the answer arrives.
        await pass(1);
        await pass(1);
        expect(axiosMock.get.mock.calls.filter(([url]) => url === STATUS_URL)).toHaveLength(2);
        expect(screen.getByText(/ne\*\*\*@e\*\*\*\.com/)).toBeInTheDocument();
    });

    it('starts over when the corrected address reads the same once masked', async () => {
        client.setQueryData(['GET_ADMIN_DETAILS', 'user-1'], { email: 'jonh@example.com' });
        await show();
        await click(TEXT.sendTest);
        expect(screen.getByLabelText(TEXT.codeLabel)).toBeInTheDocument();
        act(() => {
            client.setQueryData(['GET_ADMIN_DETAILS', 'user-1'], { email: 'john@example.com' });
        });
        await pass(1);
        // Same mask, other address: the code that went to the old one is not asked for.
        expect(screen.getByText(new RegExp(HINT.replace(/[*.]/g, '\\$&')))).toBeInTheDocument();
        expect(screen.queryByLabelText(TEXT.codeLabel)).not.toBeInTheDocument();
        expect(button(TEXT.sendTest)).toBeEnabled();
    });

    it('asks for the status rarely', async () => {
        const asked = () => axiosMock.get.mock.calls.filter(([url]) => url === STATUS_URL).length;
        await show();
        expect(asked()).toBe(1);

        // The next page within ten minutes, and coming back to the tab: no new request.
        await pass(4 * 60_000);
        await show();
        act(() => {
            window.dispatchEvent(new Event('focus'));
            document.dispatchEvent(new Event('visibilitychange'));
        });
        await pass(1);
        expect(asked()).toBe(1);

        // A page opened after ten minutes asks once.
        await pass(7 * 60_000);
        await show();
        expect(asked()).toBe(2);
    });

    it('does not repeat a failed status request on each page', async () => {
        const asked = () => axiosMock.get.mock.calls.filter(([url]) => url === STATUS_URL).length;
        axiosMock.get.mockRejectedValueOnce(refusal(500, ''));
        const first = await show();
        expect(first.container).toBeEmptyDOMElement();
        const next = await show();
        expect(next.container).toBeEmptyDOMElement();
        expect(asked()).toBe(1);
    });

    it('keeps the sign-in security panel open when the notice ends', async () => {
        await show();
        await click(TEXT.useApp);
        expect(screen.getByText('Authenticator app')).toBeInTheDocument();
        answer = { ...answer, totp_enabled: true };
        await act(() => client.invalidateQueries({ queryKey: ['second-step', 'status'] }));
        await pass(1);
        expect(screen.getByText('Authenticator app: on')).toBeInTheDocument();
        expect(screen.queryByText(TEXT.title)).not.toBeInTheDocument();
    });

    it('shows nothing while loading, when the status fails, or to a learner', async () => {
        axiosMock.get.mockReturnValueOnce(new Promise(() => {}));
        const loading = await show();
        expect(loading.container).toBeEmptyDOMElement();
        loading.unmount();
        client.clear();

        axiosMock.get.mockRejectedValueOnce(refusal(500, ''));
        const failing = await show();
        expect(failing.container).toBeEmptyDOMElement();
        failing.unmount();
        client.clear();

        answer = { ...answer, applies: false };
        const learner = await show();
        expect(learner.container).toBeEmptyDOMElement();
    });
});
