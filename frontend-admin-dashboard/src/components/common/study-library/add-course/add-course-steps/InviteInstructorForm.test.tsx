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

import { toast } from 'sonner';
import InviteInstructorForm from './InviteInstructorForm';

const REFUSED = 'Only an admin of this institute can add team members.';

const refused = (data: unknown) =>
    Object.assign(new Error('Request failed with status code 403'), {
        response: { status: 403, data },
    });

const onInviteSuccess = vi.fn();

const renderForm = () => {
    const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
    return render(
        <QueryClientProvider client={client}>
            <InviteInstructorForm onInviteSuccess={onInviteSuccess} onCancel={vi.fn()} />
        </QueryClientProvider>
    );
};

/** Name, e-mail and one role, then the submit button. */
const fillAndSubmit = async () => {
    fireEvent.change(screen.getByPlaceholderText('Full name (First and Last)'), {
        target: { value: 'Asha Rao' },
    });
    fireEvent.change(screen.getByPlaceholderText('Enter Email'), {
        target: { value: 'asha@example.com' },
    });
    fireEvent.click(screen.getByText('Select options'));
    fireEvent.click(await screen.findByText('CONTENT CREATOR'));
    const submit = screen.getByRole('button', { name: 'Add Instructor' });
    await waitFor(() => expect(submit).toBeEnabled());
    fireEvent.click(submit);
};

beforeEach(() => {
    axiosMock.mockReset();
    onInviteSuccess.mockReset();
    vi.mocked(toast.success).mockClear();
    vi.mocked(toast.error).mockClear();
});

describe('inviting an instructor while adding a course', () => {
    it('shows the sentence of a refusal and adds nobody', async () => {
        axiosMock.mockRejectedValue(refused({ ex: REFUSED, responseCode: '403 FORBIDDEN' }));
        renderForm();

        await fillAndSubmit();

        await waitFor(() => expect(toast.error).toHaveBeenCalledWith(REFUSED));
        expect(toast.error).toHaveBeenCalledTimes(1);
        expect(axiosMock).toHaveBeenCalledTimes(1);
        expect(axiosMock.mock.calls[0]?.[0]).toMatchObject({
            method: 'POST',
            params: { instituteId: 'inst-1' },
            data: { email: 'asha@example.com', full_name: 'Asha Rao', roles: ['CONTENT CREATOR'] },
        });
        expect(toast.success).not.toHaveBeenCalled();
        expect(onInviteSuccess).not.toHaveBeenCalled();
        // The form is usable again, with what was typed.
        expect(screen.getByRole('button', { name: 'Add Instructor' })).toBeEnabled();
        expect(screen.getByPlaceholderText('Enter Email')).toHaveValue('asha@example.com');
    });

    it('shows a general text when the failure carries no sentence', async () => {
        axiosMock.mockRejectedValue(new Error('Network Error'));
        renderForm();

        await fillAndSubmit();

        await waitFor(() =>
            expect(toast.error).toHaveBeenCalledWith(
                'Could not invite the instructor. Please try again.'
            )
        );
        expect(onInviteSuccess).not.toHaveBeenCalled();
    });

    it('adds the instructor when the server accepts', async () => {
        axiosMock.mockResolvedValue({
            data: { id: 'user-9', profile_pic_file_id: null, roles: ['CONTENT CREATOR'] },
        });
        renderForm();

        await fillAndSubmit();

        await waitFor(() =>
            expect(onInviteSuccess).toHaveBeenCalledWith(
                'user-9',
                'Asha Rao',
                'asha@example.com',
                '',
                ['CONTENT CREATOR']
            )
        );
        expect(toast.success).toHaveBeenCalledWith('Instructor invited successfully');
        expect(toast.error).not.toHaveBeenCalled();
    });
});
