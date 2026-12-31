import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import type { ReactNode } from 'react';
import { beforeEach, describe, expect, it, vi } from 'vitest';

const axiosMock = vi.hoisted(() => ({
    get: vi.fn(),
    post: vi.fn(),
    put: vi.fn(),
    delete: vi.fn(),
}));
vi.mock('@/lib/auth/axiosInstance', () => ({ default: axiosMock }));
vi.mock('@/constants/urls', () => ({ BASE_URL: 'https://api.test' }));
vi.mock('@/config/baseUrl', () => ({ BACKEND_BASE_URL: 'https://api.test' }));
vi.mock('@/lib/auth/instituteUtils', () => ({ getCurrentInstituteId: () => 'inst-1' }));
vi.mock('@/lib/auth/sessionUtility', () => ({
    getTokenFromCookie: () => 'token',
    getTokenDecodedData: () => ({ user: 'me' }),
}));

import { SignInSecuritySection } from './SignInSecuritySection';
import { ResetSecondStepButton, SecondStepPauseCard } from './SecondStepStaffTools';
import { formatDateTime } from '@/lib/formatters';

const status = (over: Record<string, unknown> = {}) => ({
    mode: 'ENFORCE',
    applies: true,
    totp_enabled: false,
    recovery_codes_left: 0,
    remembered_devices: 0,
    methods: ['EMAIL'],
    email_hint: 'ad***@e***.com',
    ...over,
});

/** Answers GET routes: status, devices, and the staff check. */
const serve = (answer: Record<string, unknown>, staff = true) => {
    axiosMock.get.mockImplementation(async (url: string) => {
        if (url.endsWith('/second-step/status')) return { data: answer };
        if (url.endsWith('/second-step/devices')) return { data: [] };
        if (url.endsWith('/support-sign-ins?limit=1')) {
            if (staff) return { data: [] };
            throw Object.assign(new Error('forbidden'), { response: { status: 403 } });
        }
        throw new Error(`unexpected ${url}`);
    });
};

const wrap = (ui: ReactNode) => {
    const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
    return render(<QueryClientProvider client={client}>{ui}</QueryClientProvider>);
};

const settle = () => waitFor(() => expect(axiosMock.get).toHaveBeenCalled());

beforeEach(() => {
    Object.values(axiosMock).forEach((fn) => fn.mockReset());
});

describe('sign-in security panel', () => {
    it('shows nothing while the server is off', async () => {
        serve(status({ mode: 'OFF' }));
        const { container } = wrap(<SignInSecuritySection />);
        await settle();
        await new Promise((resolve) => setTimeout(resolve, 0));
        expect(container).toBeEmptyDOMElement();
        expect(axiosMock.get).not.toHaveBeenCalledWith(
            'https://api.test/auth-service/v1/second-step/devices'
        );
    });

    it('shows nothing to someone it does not apply to', async () => {
        serve(status({ applies: false }));
        const { container } = wrap(<SignInSecuritySection />);
        await settle();
        await new Promise((resolve) => setTimeout(resolve, 0));
        expect(container).toBeEmptyDOMElement();
    });

    it.each(['LOG', 'ENFORCE'])('shows the panel in %s mode, devices from their route', async (mode) => {
        serve(status({ mode, totp_enabled: true, recovery_codes_left: 4 }));
        wrap(<SignInSecuritySection />);
        expect(await screen.findByText('Sign-in security')).toBeInTheDocument();
        expect(screen.getByText('Authenticator app: on')).toBeInTheDocument();
        expect(screen.getByText(/4 unused/)).toBeInTheDocument();
        await waitFor(() =>
            expect(axiosMock.get).toHaveBeenCalledWith(
                'https://api.test/auth-service/v1/second-step/devices'
            )
        );
    });
});

describe('platform staff tools', () => {
    it('stay hidden while the server is off, without asking who is staff', async () => {
        serve(status({ mode: 'OFF' }));
        const { container } = wrap(
            <>
                <SecondStepPauseCard instituteId="inst-1" />
                <ResetSecondStepButton userId="someone" />
            </>
        );
        await settle();
        await new Promise((resolve) => setTimeout(resolve, 0));
        expect(container).toBeEmptyDOMElement();
        expect(axiosMock.get).not.toHaveBeenCalledWith(
            'https://api.test/auth-service/super-admin/v1/support-sign-ins?limit=1'
        );
    });

    it('show for platform staff while the server is on', async () => {
        serve(status({ mode: 'LOG', applies: false }));
        wrap(
            <>
                <SecondStepPauseCard instituteId="inst-1" />
                <ResetSecondStepButton userId="someone" />
            </>
        );
        expect(
            await screen.findByRole('button', { name: 'Reset two-step sign-in' })
        ).toBeInTheDocument();
        expect(
            screen.getByRole('button', { name: 'Pause two-step sign-in for this institute' })
        ).toBeInTheDocument();
    });

    it('do not show to others, or a reset of oneself', async () => {
        serve(status(), false);
        const { container } = wrap(<SecondStepPauseCard instituteId="inst-1" />);
        await waitFor(() =>
            expect(axiosMock.get).toHaveBeenCalledWith(
                'https://api.test/auth-service/super-admin/v1/support-sign-ins?limit=1'
            )
        );
        expect(container).toBeEmptyDOMElement();

        serve(status());
        const own = wrap(<ResetSecondStepButton userId="me" />);
        await new Promise((resolve) => setTimeout(resolve, 20));
        expect(own.container).toBeEmptyDOMElement();
    });

    const PAUSE_URL =
        'https://api.test/auth-service/super-admin/v1/institutes/inst-1/second-step-pause';
    const pauseButton = { name: 'Pause two-step sign-in for this institute' };

    /** The staff answers of `serve`, and this answer for the institute's pause. */
    const servePause = (answer: () => unknown) => {
        serve(status());
        const others = axiosMock.get.getMockImplementation();
        axiosMock.get.mockImplementation(async (url: string) =>
            url === PAUSE_URL ? { data: answer() } : others?.(url)
        );
    };

    it('says until when the institute is paused, and why', async () => {
        const until = '2030-01-31T18:30:00Z';
        servePause(() => ({ paused: true, until, reason: 'Mail outage' }));
        wrap(<SecondStepPauseCard instituteId="inst-1" />);
        expect(await screen.findByRole('status')).toHaveTextContent(
            `Paused until ${formatDateTime(until)}`
        );
        expect(screen.getByText('Reason: Mail outage')).toBeInTheDocument();
        expect(screen.getByRole('button', pauseButton)).toBeInTheDocument();
    });

    it.each([
        ['there is no pause', () => ({ paused: false, until: null, reason: null })],
        [
            'the pause has ended since it was read',
            () => ({ paused: true, until: '2020-01-31T18:30:00Z', reason: 'Mail outage' }),
        ],
        [
            'the pause cannot be read',
            () => {
                throw new Error('down');
            },
        ],
    ])('shows only the button when %s', async (_name, answer) => {
        servePause(answer);
        wrap(<SecondStepPauseCard instituteId="inst-1" />);
        expect(await screen.findByRole('button', pauseButton)).toBeInTheDocument();
        await waitFor(() => expect(axiosMock.get).toHaveBeenCalledWith(PAUSE_URL));
        await new Promise((resolve) => setTimeout(resolve, 20));
        expect(screen.queryByRole('status')).not.toBeInTheDocument();
    });

    it('reads the pause again after it is ended', async () => {
        let paused = true;
        servePause(() => ({
            paused,
            until: paused ? '2030-01-31T18:30:00Z' : null,
            reason: paused ? 'Mail outage' : null,
        }));
        axiosMock.delete.mockImplementation(async () => {
            paused = false;
            return { data: { institute_id: 'inst-1', was_paused: true } };
        });
        wrap(<SecondStepPauseCard instituteId="inst-1" />);
        await screen.findByRole('status');
        fireEvent.click(screen.getByRole('button', pauseButton));
        fireEvent.click(await screen.findByRole('button', { name: 'End pause now' }));
        await waitFor(() => expect(screen.queryByText(/Paused until/)).not.toBeInTheDocument());
    });
});
