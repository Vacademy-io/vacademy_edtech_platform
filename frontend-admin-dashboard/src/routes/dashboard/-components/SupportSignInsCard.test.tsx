import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { beforeEach, describe, expect, it, vi } from 'vitest';

const axiosMock = vi.hoisted(() => ({
    get: vi.fn(),
    post: vi.fn(),
    put: vi.fn(),
    delete: vi.fn(),
}));
const toastMock = vi.hoisted(() => ({ success: vi.fn(), error: vi.fn() }));
vi.mock('sonner', () => ({ toast: toastMock }));
vi.mock('@/lib/auth/axiosInstance', () => ({ default: axiosMock }));
vi.mock('@/constants/urls', () => ({ BASE_URL: 'https://api.test' }));
vi.mock('@/config/baseUrl', () => ({ BACKEND_BASE_URL: 'https://api.test' }));
vi.mock('@/lib/auth/instituteUtils', () => ({ getCurrentInstituteId: () => 'inst-1' }));
vi.mock('@/lib/auth/sessionUtility', () => ({
    getTokenFromCookie: () => 'token',
    getTokenDecodedData: () => ({ user: 'me' }),
}));
// The real table brings in the student dialogs; its columns and rows are what matters here.
vi.mock('@/components/design-system/table', () => ({
    MyTable: ({
        data,
        columns,
    }: {
        data: { content: unknown[] };
        columns: {
            id: string;
            header: string;
            cell: (context: { row: { original: unknown } }) => React.ReactNode;
        }[];
    }) => (
        <table>
            <thead>
                <tr>
                    {columns.map((column) => (
                        <th key={column.id}>{column.header}</th>
                    ))}
                </tr>
            </thead>
            <tbody>
                {data.content.map((original, index) => (
                    <tr key={index}>
                        {columns.map((column) => (
                            <td key={column.id}>{column.cell({ row: { original } })}</td>
                        ))}
                    </tr>
                ))}
            </tbody>
        </table>
    ),
}));

import { probePlatformStaff } from '@/lib/auth/second-step-settings';
import { SIGN_INS_SHOWN, SupportSignInsCard } from './SupportSignInsCard';

const STAFF = 'https://api.test/auth-service/super-admin/v1';
const row = {
    id: 'use-1',
    created_at: '2026-12-24T10:00:00Z',
    dev_email: 'dev@example.com',
    dev: '0123456789ab',
    user_id: 'user-9',
    username: 'teacher9',
    full_name: 'Test Teacher',
    institute_id: 'inst-1',
    route: 'ADMIN_PASSWORD',
    client_name: 'ADMIN_PORTAL',
    reason: 'Report shows a wrong total',
    ip: '192.0.2.10',
    user_agent: 'Mozilla/5.0 (Windows NT 10.0) Chrome/120.0 Safari/537.36',
    outcome: 'SIGNED_IN',
    pass_id: 'pass/1',
};
const pass = {
    id: 'pass/1',
    dev_email: 'dev@example.com',
    created_at: '2026-12-24T10:00:00Z',
    expires_at: '2026-12-24T15:00:00Z',
    accounts: 5,
    accounts_used: 2,
    listed: true,
};

type Answer = unknown[] | Error;
/**
 * `any` answers the one-row question, `rows` the list, by its institute. A list goes out under
 * its name, as the server sends it; anything else goes out as it is.
 */
const serve = (answers: {
    mode?: string;
    staff?: boolean;
    any?: Answer;
    rows?: (institute?: string) => Answer | Promise<Answer>;
    passes?: Answer;
}) => {
    const reply = (answer: Answer, name: 'sign_ins' | 'passes') => {
        if (answer instanceof Error) throw answer;
        if (!Array.isArray(answer)) return { data: answer };
        return {
            data:
                name === 'sign_ins' ? { sign_ins: answer, next_before: null } : { passes: answer },
        };
    };
    axiosMock.get.mockImplementation(
        async (url: string, config?: { params?: { limit: number; institute_id?: string } }) => {
            if (url.endsWith('/second-step/status')) {
                return { data: { mode: answers.mode ?? 'ENFORCE', applies: true } };
            }
            if (url === `${STAFF}/support-sign-ins?limit=1`) {
                return reply(answers.staff === false ? new Error('forbidden') : [row], 'sign_ins');
            }
            if (url === `${STAFF}/support-sign-ins`) {
                if (config?.params?.limit === 1) return reply(answers.any ?? [row], 'sign_ins');
                return reply(
                    await (answers.rows?.(config?.params?.institute_id) ?? [row]),
                    'sign_ins'
                );
            }
            if (url === `${STAFF}/support-passes`) return reply(answers.passes ?? [pass], 'passes');
            throw new Error(`unexpected ${url}`);
        }
    );
};

const show = () =>
    render(
        <QueryClientProvider
            client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}
        >
            <SupportSignInsCard instituteId="inst-1" />
        </QueryClientProvider>
    );
const listCalls = () =>
    axiosMock.get.mock.calls
        .filter(([url, config]) => url.endsWith('/support-sign-ins') && config.params.limit > 1)
        .map(([, config]) => config.params);
const quiet = () => new Promise((resolve) => setTimeout(resolve, 20));

beforeEach(() => {
    Object.values(axiosMock).forEach((fn) => fn.mockReset());
});

describe('support sign-ins card', () => {
    it('asks a support route who is platform staff', async () => {
        axiosMock.get.mockResolvedValue({ data: [] });
        expect(await probePlatformStaff()).toBe(true);
        expect(axiosMock.get).toHaveBeenCalledWith(`${STAFF}/support-sign-ins?limit=1`);
        axiosMock.get.mockRejectedValue(new Error('forbidden'));
        expect(await probePlatformStaff()).toBe(false);
    });

    it.each([
        ['while the server is off', { mode: 'OFF' }],
        ['to others', { staff: false }],
        ['before the first support sign-in', { any: [] }],
    ])('shows nothing %s', async (_name, answers) => {
        serve(answers);
        const { container } = show();
        await waitFor(() => expect(axiosMock.get).toHaveBeenCalled());
        await quiet();
        expect(container).toBeEmptyDOMElement();
        expect(listCalls()).toEqual([]);
    });

    it('lists this institute, then all of them', async () => {
        serve({
            rows: (institute) =>
                institute ? [row] : [row, { ...row, institute_id: 'inst-2', outcome: 'STARTED' }],
        });
        show();
        expect(await screen.findByText('Report shows a wrong total')).toBeInTheDocument();
        expect(screen.getAllByRole('columnheader').map((cell) => cell.textContent)).toEqual([
            'When',
            'Who',
            'Account',
            'Why',
            'From',
        ]);
        expect(screen.getByText('Test Teacher')).toBeInTheDocument();
        expect(screen.getByText('teacher9')).toBeInTheDocument();
        expect(screen.getByText('192.0.2.10')).toBeInTheDocument();
        expect(screen.getByText('Chrome on Windows')).toBeInTheDocument();
        fireEvent.click(screen.getByRole('switch', { name: 'Show all institutes' }));
        expect(await screen.findByText('Institute inst-2')).toBeInTheDocument();
        expect(screen.getByText('Started')).toBeInTheDocument();
        expect(listCalls()).toEqual([
            { limit: SIGN_INS_SHOWN, institute_id: 'inst-1' },
            { limit: SIGN_INS_SHOWN },
        ]);
    });

    it('shows loading, then the empty state', async () => {
        let finish: (rows: unknown[]) => void = () => {};
        serve({ rows: () => new Promise((resolve) => (finish = resolve)), passes: [] });
        show();
        expect(await screen.findByTestId('support-sign-ins-loading')).toBeInTheDocument();
        finish([]);
        expect(
            await screen.findByText('No support sign-ins for this institute.')
        ).toBeInTheDocument();
        expect(await screen.findByText('No live passes.')).toBeInTheDocument();
    });

    it('says when a list could not be loaded, and tries again', async () => {
        serve({ rows: () => new Error('down'), passes: new Error('down') });
        show();
        expect(await screen.findByText('Could not load the support sign-ins.')).toBeInTheDocument();
        expect(await screen.findByText('Could not load the live passes.')).toBeInTheDocument();
        serve({});
        screen
            .getAllByRole('button', { name: 'Try again' })
            .forEach((button) => fireEvent.click(button));
        expect(await screen.findByText('Report shows a wrong total')).toBeInTheDocument();
        expect(await screen.findByText(/2 of 5 accounts used/)).toBeInTheDocument();
    });

    it('does not read an unexpected answer as an empty list', async () => {
        serve({ rows: () => ({ rows: [] }) as unknown as unknown[], passes: [{}] });
        show();
        expect(await screen.findByText('Could not load the support sign-ins.')).toBeInTheDocument();
        expect(await screen.findByText('Could not load the live passes.')).toBeInTheDocument();
    });

    it('does not read a list without its name as a list', async () => {
        axiosMock.get.mockImplementation(async (url: string) => {
            if (url.endsWith('/second-step/status'))
                return { data: { mode: 'ENFORCE', applies: true } };
            return { data: url.endsWith('/support-passes') ? [pass] : [row] };
        });
        show();
        expect(await screen.findByText('Could not load the support sign-ins.')).toBeInTheDocument();
        expect(await screen.findByText('Could not load the live passes.')).toBeInTheDocument();
    });

    it('names the account by its id when it has no name, and marks a pass that left the list', async () => {
        serve({
            rows: () => [{ ...row, full_name: null, username: null }],
            passes: [{ ...pass, listed: false }],
        });
        show();
        expect(await screen.findByText('user-9')).toBeInTheDocument();
        expect(
            await screen.findByText('No longer on the support list: this pass opens nothing.')
        ).toBeInTheDocument();
    });

    it('says when only the latest are shown', async () => {
        serve({ rows: () => Array.from({ length: SIGN_INS_SHOWN }, () => row) });
        show();
        expect(
            await screen.findByText(`Showing the latest ${SIGN_INS_SHOWN}.`)
        ).toBeInTheDocument();
    });

    it.each([false, true])('ends a pass with a reason (logins too: %s)', async (logins) => {
        serve({});
        axiosMock.post.mockResolvedValue({
            data: { pass_id: 'pass/1', revoked: true, logins_ended: logins ? 3 : 0 },
        });
        show();
        fireEvent.click(await screen.findByRole('button', { name: 'End pass' }));
        const dialog = await screen.findByRole('dialog');
        const confirm = () =>
            Array.from(dialog.querySelectorAll('button')).find(
                (button) => button.textContent === 'End pass'
            ) as HTMLButtonElement;
        expect(confirm().disabled).toBe(true);
        fireEvent.change(screen.getByPlaceholderText('Why, and who asked'), {
            target: { value: 'Left the team' },
        });
        if (logins) {
            fireEvent.click(
                screen.getByRole('checkbox', { name: 'Also sign out the logins it opened' })
            );
        }
        fireEvent.click(confirm());
        await waitFor(() =>
            expect(axiosMock.post).toHaveBeenCalledWith(`${STAFF}/support-passes/pass%2F1/revoke`, {
                reason: 'Left the team',
                end_logins: logins,
            })
        );
        await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
        expect(toastMock.success).toHaveBeenCalledWith(
            logins ? 'Pass ended. Logins signed out: 3' : 'Pass ended'
        );
        const passCalls = axiosMock.get.mock.calls.filter(([url]) =>
            url.endsWith('/support-passes')
        );
        expect(passCalls).toHaveLength(2);
    });
});
