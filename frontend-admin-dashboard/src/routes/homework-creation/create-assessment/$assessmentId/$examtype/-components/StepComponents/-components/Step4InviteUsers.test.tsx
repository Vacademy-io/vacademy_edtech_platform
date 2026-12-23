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
vi.mock('@/utils/roleUtils', () => ({ mapRoleToCustomName: (role: string) => role }));

import { toast } from 'sonner';
import Step4InviteUsers from './Step4InviteUsers';

const REFUSED = 'Only an admin of this institute can invite people.';

const refused = (data: unknown) =>
    Object.assign(new Error('Request failed with status code 403'), {
        response: { status: 403, data },
    });

const refetchData = vi.fn();

const renderStep = () => {
    const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
    return render(
        <QueryClientProvider client={client}>
            <Step4InviteUsers refetchData={refetchData} />
        </QueryClientProvider>
    );
};

/** Opens the dialog, enters name, e-mail and one role, and submits. */
const inviteSomeone = async () => {
    fireEvent.click(screen.getByText('trigger.inviteUsers'));
    fireEvent.change(await screen.findByPlaceholderText('dialog.fullNamePlaceholder'), {
        target: { value: 'Asha Rao' },
    });
    fireEvent.change(screen.getByPlaceholderText('dialog.emailPlaceholder'), {
        target: { value: 'asha@example.com' },
    });
    fireEvent.click(screen.getByText('Select options'));
    fireEvent.click(await screen.findByText('EVALUATOR'));
    const submit = screen.getByRole('button', { name: 'dialog.submitButton' });
    await waitFor(() => expect(submit).toBeEnabled());
    fireEvent.click(submit);
};

beforeEach(() => {
    axiosMock.mockReset();
    refetchData.mockReset();
    vi.mocked(toast.success).mockClear();
    vi.mocked(toast.error).mockClear();
});

describe('inviting a user while creating homework', () => {
    it('shows the sentence of a refusal and keeps the dialog open', async () => {
        axiosMock.mockRejectedValue(refused({ ex: REFUSED, responseCode: '403 FORBIDDEN' }));
        renderStep();

        await inviteSomeone();

        await waitFor(() => expect(toast.error).toHaveBeenCalledWith(REFUSED));
        expect(toast.error).toHaveBeenCalledTimes(1);
        expect(axiosMock).toHaveBeenCalledTimes(1);
        expect(axiosMock.mock.calls[0]?.[0]).toMatchObject({
            method: 'POST',
            params: { instituteId: 'inst-1' },
            data: { email: 'asha@example.com', full_name: 'Asha Rao', roles: ['EVALUATOR'] },
        });
        expect(refetchData).not.toHaveBeenCalled();
        expect(screen.getByPlaceholderText('dialog.emailPlaceholder')).toHaveValue(
            'asha@example.com'
        );
    });

    it('shows the general text when the failure carries no sentence', async () => {
        axiosMock.mockRejectedValue(new Error('Network Error'));
        renderStep();

        await inviteSomeone();

        await waitFor(() => expect(toast.error).toHaveBeenCalledWith('toast.inviteFailed'));
        expect(refetchData).not.toHaveBeenCalled();
    });

    it('closes the dialog and reloads the list when the server accepts', async () => {
        axiosMock.mockResolvedValue({ data: { id: 'user-9' } });
        renderStep();

        await inviteSomeone();

        await waitFor(() => expect(refetchData).toHaveBeenCalledTimes(1));
        expect(toast.error).not.toHaveBeenCalled();
        await waitFor(() =>
            expect(screen.queryByPlaceholderText('dialog.emailPlaceholder')).not.toBeInTheDocument()
        );
    });
});
