import { AxiosError } from 'axios';
import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';

const { sendEmail, toastError } = vi.hoisted(() => ({ sendEmail: vi.fn(), toastError: vi.fn() }));

vi.mock('react-i18next', () => ({ useTranslation: () => ({ t: (key: string) => key }) }));
vi.mock('sonner', () => ({ toast: { error: toastError, success: vi.fn() } }));
vi.mock('@/services/learner-password-reset', () => ({
    getPasswordResetLink: () => Promise.resolve(null),
    getPasswordResetTemplateConfig: vi.fn(),
    setPasswordResetTemplateConfig: vi.fn(),
    sendPasswordResetEmail: sendEmail,
}));
vi.mock('@/components/templates/use-credential-delivery-choice', () => ({
    useCredentialDeliveryChoice: () => ({
        mode: 'DEFAULT',
        setMode: vi.fn(),
        selectedTemplate: null,
        handleTemplateSelect: vi.fn(),
    }),
}));
vi.mock('@/components/templates/CredentialDeliveryModePicker', () => ({
    CredentialDeliveryModePicker: () => null,
}));
vi.mock('./sample-reset-password-template', () => ({ buildSampleResetPasswordTemplate: vi.fn() }));

import { SendResetPasswordDialog } from './send-reset-password-dialog';

const send = () => {
    render(<SendResetPasswordDialog open onOpenChange={vi.fn()} userId="u1" />);
    fireEvent.click(screen.getByText('actions.send'));
};

describe('a reset email that is not sent', () => {
    beforeEach(() => {
        vi.clearAllMocks();
        vi.spyOn(console, 'error').mockImplementation(() => undefined);
    });

    it('shows the sentence of the server when it refuses the send', async () => {
        sendEmail.mockRejectedValue(
            new AxiosError('Request failed', 'ERR_BAD_REQUEST', undefined, undefined, {
                status: 403,
                data: { ex: 'This person does not belong to this institute' },
            } as never)
        );
        send();
        await waitFor(() =>
            expect(toastError.mock.calls).toEqual([
                ['This person does not belong to this institute'],
            ])
        );
    });

    it('shows the fixed text when the server gave no sentence', async () => {
        sendEmail.mockRejectedValue(new AxiosError('Network Error', 'ERR_NETWORK'));
        send();
        await waitFor(() => expect(toastError.mock.calls).toEqual([['toast.sendFailed']]));
    });
});
