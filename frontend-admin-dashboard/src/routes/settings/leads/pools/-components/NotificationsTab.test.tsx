import { beforeEach, describe, expect, it, vi } from 'vitest';
import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import type { CounselorPoolDTO, PoolNotificationSettings } from '@/services/counselor-pool';
import NotificationsTab from './NotificationsTab';

const { update, getMetaTemplates } = vi.hoisted(() => ({
    update: vi.fn(),
    getMetaTemplates: vi.fn(),
}));
vi.mock('@/services/counselor-pool', () => ({
    useUpdatePool: () => ({ mutate: update, isPending: false }),
}));
vi.mock('@/services/whatsapp-template-service', () => ({
    whatsappTemplateService: { getMetaTemplates },
}));
vi.mock('@/components/messaging/WhatsAppSenderLine', () => ({ WhatsAppSenderLine: () => null }));

const show = (notifications?: PoolNotificationSettings) =>
    render(
        <QueryClientProvider client={new QueryClient()}>
            <NotificationsTab
                pool={
                    { id: 'p', institute_id: 'i', name: 'Sales', notifications } as CounselorPoolDTO
                }
            />
        </QueryClientProvider>
    );
const save = () => screen.getByRole('button', { name: 'Save Changes' }) as HTMLButtonElement;

describe('NotificationsTab', () => {
    beforeEach(() => {
        update.mockReset();
        getMetaTemplates.mockResolvedValue([
            {
                id: '1',
                name: 'lead_alert',
                language: 'en',
                status: 'APPROVED',
                components: [{ type: 'BODY', text: 'New lead {{1}}, {{2}}' }],
            },
        ]);
    });

    it('is off for a pool that never set it, and saves email on its own', () => {
        show();
        expect(save().disabled).toBe(true);
        fireEvent.click(screen.getByRole('switch', { name: 'Email' }));
        fireEvent.click(save());
        expect(update.mock.calls[0]?.[0]).toEqual({
            notifications: { email: true, whatsapp: false },
        });
    });

    it('cannot save WhatsApp without a template', async () => {
        show({ email: false, whatsapp: false });
        fireEvent.click(screen.getByRole('switch', { name: 'WhatsApp' }));
        await waitFor(() => expect(getMetaTemplates).toHaveBeenCalled());
        expect(save().disabled).toBe(true);
    });

    it('cannot turn WhatsApp on while a blank has no value', async () => {
        show({
            email: false,
            whatsapp: false,
            whatsapp_template_name: 'lead_alert',
            whatsapp_template_variables: { '1': 'lead_name' },
        });
        fireEvent.click(screen.getByRole('switch', { name: 'WhatsApp' }));
        await screen.findByLabelText('Value for 2');
        expect(save().disabled).toBe(true);
    });

    it('can turn WhatsApp on once every blank has a value', async () => {
        show({
            email: false,
            whatsapp: false,
            whatsapp_template_name: 'lead_alert',
            whatsapp_template_variables: { '1': 'lead_name', '2': 'lead_phone' },
        });
        fireEvent.click(screen.getByRole('switch', { name: 'WhatsApp' }));
        await screen.findByLabelText('Value for 2');
        expect(save().disabled).toBe(false);
    });
});
