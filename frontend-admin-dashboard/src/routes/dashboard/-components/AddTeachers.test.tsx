import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { beforeEach, describe, expect, it, vi } from 'vitest';

const axiosMock = vi.hoisted(() => vi.fn());
vi.mock('@/lib/auth/axiosInstance', () => ({ default: axiosMock }));
vi.mock('@/lib/auth/instituteUtils', async (importOriginal) => ({
    ...(await importOriginal<typeof import('@/lib/auth/instituteUtils')>()),
    getCurrentInstituteId: () => 'inst-1',
}));
vi.mock('sonner', () => ({ toast: { success: vi.fn(), error: vi.fn() } }));
vi.mock('react-i18next', () => ({ useTranslation: () => ({ t: (key: string) => key }) }));
// The batch and subject picker is not under test: it fills in one batch with one subject.
vi.mock('./BatchAndSubjectSelection', async () => {
    const { useEffect } = await import('react');
    const { useFormContext } = await import('react-hook-form');
    const BatchAndSubjectStub = () => {
        const { setValue } = useFormContext();
        useEffect(() => {
            setValue('batch_subject_mappings', [{ batchId: 'batch-1', subjectIds: ['subject-1'] }]);
        }, [setValue]);
        return null;
    };
    return { default: BatchAndSubjectStub };
});

import { toast } from 'sonner';
import { GET_INSTITUTE_USERS, INVITE_TEACHERS_URL } from '@/constants/urls';
import AddTeachers from './AddTeachers';

const REFUSED = 'Only an admin of this institute can add team members.';

const refused = (data: unknown) =>
    Object.assign(new Error('Request failed with status code 403'), {
        response: { status: 403, data },
    });

/** The member list always loads; `add` is the answer to the request that adds someone. */
const serve = (add: () => Promise<unknown>) => {
    axiosMock.mockImplementation(async (config: { url: string }) => {
        if (config.url === GET_INSTITUTE_USERS) {
            return { data: [{ id: 'user-1', full_name: 'Asha Rao', email: 'asha@example.com' }] };
        }
        if (config.url === INVITE_TEACHERS_URL) return add();
        throw new Error(`unexpected ${config.url}`);
    });
};

const addRequests = () =>
    axiosMock.mock.calls
        .map(([config]) => config as { url: string; data: unknown })
        .filter((config) => config.url === INVITE_TEACHERS_URL);

const openDialog = () => {
    const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
    render(
        <QueryClientProvider client={client}>
            <AddTeachers packageSessionId="batch-1" courseId="course-1" />
        </QueryClientProvider>
    );
    fireEvent.click(screen.getByText('trigger.inviteUsers'));
};

const assignExistingMember = async () => {
    fireEvent.click(await screen.findByText('Asha Rao'));
    const assign = await screen.findByRole('button', { name: 'existing.assignButton' });
    await waitFor(() => expect(assign).toBeEnabled());
    fireEvent.click(assign);
};

const inviteNewMember = async () => {
    fireEvent.click(await screen.findByText('tabs.inviteNew'));
    fireEvent.change(await screen.findByPlaceholderText('invite.form.namePlaceholder'), {
        target: { value: 'Ravi Menon' },
    });
    fireEvent.change(screen.getByPlaceholderText('invite.form.emailPlaceholder'), {
        target: { value: 'ravi@example.com' },
    });
    const invite = screen.getByRole('button', { name: 'invite.inviteButton' });
    await waitFor(() => expect(invite).toBeEnabled());
    fireEvent.click(invite);
};

beforeEach(() => {
    axiosMock.mockReset();
    vi.mocked(toast.success).mockClear();
    vi.mocked(toast.error).mockClear();
});

describe('adding a team member to a batch', () => {
    it('shows the sentence of a refusal when an existing member is assigned', async () => {
        serve(async () => {
            throw refused({ ex: REFUSED, responseCode: '403 FORBIDDEN' });
        });
        openDialog();

        await assignExistingMember();

        await waitFor(() => expect(toast.error).toHaveBeenCalledWith(REFUSED));
        expect(toast.error).toHaveBeenCalledTimes(1);
        expect(addRequests()).toHaveLength(1);
        expect(addRequests()[0]?.data).toMatchObject({
            user: { id: 'user-1', roles: ['TEACHER'] },
            batch_subject_mappings: [{ batch_id: 'batch-1', subject_ids: ['subject-1'] }],
            new_user: false,
        });
        // The dialog stays open with the member still selected.
        expect(screen.getByRole('button', { name: 'existing.assignButton' })).toBeInTheDocument();
    });

    it('shows the sentence of a refusal when a new member is invited', async () => {
        serve(async () => {
            throw refused({ ex: REFUSED });
        });
        openDialog();

        await inviteNewMember();

        await waitFor(() => expect(toast.error).toHaveBeenCalledWith(REFUSED));
        expect(toast.error).toHaveBeenCalledTimes(1);
        expect(addRequests()[0]?.data).toMatchObject({
            user: { email: 'ravi@example.com', full_name: 'Ravi Menon', roles: ['TEACHER'] },
            new_user: true,
        });
        expect(screen.getByPlaceholderText('invite.form.emailPlaceholder')).toHaveValue(
            'ravi@example.com'
        );
    });

    it('shows the general text when the failure carries no sentence', async () => {
        serve(async () => {
            throw new Error('Network Error');
        });
        openDialog();

        await assignExistingMember();

        await waitFor(() => expect(toast.error).toHaveBeenCalledWith('toast.addFailed'));
    });

    it('closes the dialog without an error when the server accepts', async () => {
        serve(async () => ({ data: { id: 'user-1' } }));
        openDialog();

        await assignExistingMember();

        await waitFor(() =>
            expect(
                screen.queryByRole('button', { name: 'existing.assignButton' })
            ).not.toBeInTheDocument()
        );
        expect(addRequests()).toHaveLength(1);
        expect(toast.error).not.toHaveBeenCalled();
    });
});
