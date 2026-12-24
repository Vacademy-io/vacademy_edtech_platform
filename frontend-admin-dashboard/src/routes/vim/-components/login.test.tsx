import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import type { ReactNode } from 'react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

const mocks = vi.hoisted(() => ({
    post: vi.fn(),
    navigate: vi.fn(),
    setCookie: vi.fn(),
    toastError: vi.fn(),
}));

vi.mock('axios', async (original) => {
    const actual = await original<typeof import('axios')>();
    return { ...actual, default: { ...actual.default, post: mocks.post } };
});
vi.mock('@/config/baseUrl', () => ({ BACKEND_BASE_URL: 'https://api.test' }));
vi.mock('@/constants/urls', () => ({ VIMOTION_LOGIN: 'https://api.test/vimotion/login' }));
vi.mock('@/lib/report-api-error', () => ({ getBackendErrorBody: () => null }));
vi.mock('@/lib/auth/sessionUtility', () => ({
    setAuthorizationCookie: mocks.setCookie,
    getTokenFromCookie: () => null,
    isTokenExpired: () => true,
}));
vi.mock('@tanstack/react-router', () => ({
    createFileRoute: () => (options: unknown) => ({ options }),
    redirect: vi.fn(),
    useNavigate: () => mocks.navigate,
    Link: ({ children }: { children: ReactNode }) => <a href="/">{children}</a>,
}));
vi.mock('@/features/vimotion/brand/useVimotionDocumentChrome', () => ({
    useVimotionDocumentChrome: () => undefined,
}));
vi.mock('@/features/vimotion/native/useVimotionNativeShell', () => ({
    useVimotionNativeShell: () => undefined,
}));
vi.mock('@/features/vimotion/auth/OutputShowcase', () => ({ OutputShowcase: () => null }));
vi.mock('sonner', () => ({ toast: { success: vi.fn(), error: mocks.toastError } }));

import { SECOND_STEP_TEXT } from '@/routes/login/-components/LoginPages/sections/SecondStepForm';
import { Route } from '../login';

const Page = (Route as unknown as { options: { component: () => JSX.Element } }).options.component;

const TOKENS = { accessToken: 'access', refreshToken: 'refresh' };
const CHALLENGE = {
    second_step_required: true,
    challenge: 'ch-1',
    methods: ['EMAIL'],
    email_hint: 'ma***@e***.com',
    expires_in: 600,
    accessToken: null,
    refreshToken: null,
};

const json = (status: number, body: unknown) => new Response(JSON.stringify(body), { status });

/** Answers the two sign-in-step routes; only 246810 is right. */
const stepRoutes = vi.fn(async (url: string, init: RequestInit) => {
    if (url.endsWith('/send')) return json(200, { sent: true, channel: 'EMAIL', resend_after: 30 });
    const { code } = JSON.parse(String(init.body));
    return code === '246810'
        ? json(200, TOKENS)
        : json(401, { code: 'SIGN_IN_STEP_WRONG_CODE', message: 'no' });
});

const signIn = () => {
    render(
        <QueryClientProvider client={new QueryClient()}>
            <Page />
        </QueryClientProvider>
    );
    fireEvent.change(screen.getByPlaceholderText('you@example.com'), {
        target: { value: 'maker@example.com' },
    });
    fireEvent.change(screen.getByPlaceholderText('••••••••'), { target: { value: 'pw' } });
    fireEvent.click(screen.getByRole('button', { name: 'Sign in' }));
};

const typeCode = (code: string) =>
    fireEvent.change(screen.getByRole('textbox'), { target: { value: code } });

const signedIn = () => {
    expect(mocks.setCookie).toHaveBeenCalledTimes(2);
    expect(mocks.setCookie.mock.calls.map((call) => call[1])).toEqual(['access', 'refresh']);
    expect(mocks.navigate).toHaveBeenCalledWith({ to: '/vim/dashboard' });
};

beforeEach(() => {
    vi.clearAllMocks();
    localStorage.clear();
    vi.stubGlobal('fetch', stepRoutes);
});
afterEach(() => vi.unstubAllGlobals());

describe('vim sign-in', () => {
    it('signs in with a normal answer, saying it can show the second step', async () => {
        mocks.post.mockResolvedValue({ data: TOKENS });
        signIn();
        await waitFor(signedIn);
        expect(mocks.post).toHaveBeenCalledWith(
            'https://api.test/vimotion/login',
            { email: 'maker@example.com', password: 'pw' },
            { headers: { 'X-Client-Sign-In-Step': '1' } }
        );
        expect(stepRoutes).not.toHaveBeenCalled();
    });

    it('shows the form for a challenge, and a right code signs in', async () => {
        mocks.post.mockResolvedValue({ data: CHALLENGE });
        signIn();
        expect(await screen.findByText(SECOND_STEP_TEXT.title)).toBeInTheDocument();
        await screen.findByText(/We sent a code to/);
        expect(mocks.setCookie).not.toHaveBeenCalled();

        typeCode('000000');
        expect(await screen.findByText(SECOND_STEP_TEXT.wrongCode)).toBeInTheDocument();
        expect(mocks.setCookie).not.toHaveBeenCalled();

        typeCode('246810');
        await waitFor(signedIn);
    });

    it('goes back to an empty password', async () => {
        mocks.post.mockResolvedValue({ data: CHALLENGE });
        signIn();
        fireEvent.click(await screen.findByRole('button', { name: SECOND_STEP_TEXT.back }));
        expect(screen.getByPlaceholderText('••••••••')).toHaveValue('');
        expect(screen.getByPlaceholderText('you@example.com')).toHaveValue('maker@example.com');
    });

    it('asks for an update when the server needs a newer version, and does not blame the password', async () => {
        mocks.post.mockRejectedValue({
            response: {
                status: 401,
                data: { code: 'SIGN_IN_STEP_UNSUPPORTED_CLIENT', message: 'Update needed.' },
            },
        });
        signIn();
        await waitFor(() => expect(mocks.toastError).toHaveBeenCalledTimes(1));
        expect(mocks.toastError).toHaveBeenCalledWith(
            'This version cannot finish sign-in. Please refresh the page, or update the app.'
        );
        expect(mocks.setCookie).not.toHaveBeenCalled();
    });

    it('still says the password is wrong for an ordinary refusal', async () => {
        mocks.post.mockRejectedValue({ response: { status: 401, data: { message: 'no' } } });
        signIn();
        await waitFor(() =>
            expect(mocks.toastError).toHaveBeenCalledWith('Email or password is incorrect')
        );
    });
});
