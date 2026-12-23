import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';

const { get, post } = vi.hoisted(() => ({ get: vi.fn(), post: vi.fn() }));

vi.mock('react-i18next', () => ({ useTranslation: () => ({ t: (key: string) => key }) }));
vi.mock('sonner', () => ({ toast: { error: vi.fn(), success: vi.fn() } }));
vi.mock('@/i18n', () => ({ default: { t: (key: string) => key } }));
vi.mock('@/lib/auth/axiosInstance', () => ({ default: { get, post } }));
vi.mock('@/constants/helper', () => ({ getInstituteId: () => 'inst-1' }));
vi.mock('@/components/messaging/MessageSendersCard', () => ({ MessageSendersCard: () => null }));
vi.mock('@/services/email-configuration-service', () => ({
    getEmailConfigurations: () => Promise.resolve([]),
}));
vi.mock('@/services/email-verification-service', () => ({
    getVerificationEnabled: () => Promise.resolve(false),
}));

import { EMAIL_CC_TRIGGERS } from '@/services/notification-settings';
import NotificationSettings from './NotificationSettings';

const rule = { enabled: true, cc: ['office@example.com'] };
const settings = {
    community: { allowed_tags: [] },
    dashboardPins: { max_duration_hours: 24, max_pins_per_user: 3 },
    systemAlerts: { high_priority_roles: [], auto_dismiss_hours: 24 },
    directMessages: {},
    streams: { auto_archive_hours: 24 },
    resources: { allowed_folders: [], allowed_categories: [], max_file_size_mb: 10 },
    general: { max_announcements_per_day: 10, default_timezone: 'UTC', retention_days: 30 },
    emailCc: {
        enabled: true,
        mode: 'BCC',
        global_cc: [],
        // One rule for a mail on the list, one for a mail the list does not offer.
        triggers: { INVOICE: rule, GUARDIAN_ACCOUNT_CREATED: rule },
        senders: {},
    },
};

describe('the emails that can be copied', () => {
    beforeEach(() => {
        vi.clearAllMocks();
        get.mockResolvedValue({ data: { id: 'settings-1', settings } });
        post.mockResolvedValue({ data: { id: 'settings-1', settings } });
    });

    it('leaves out the login emails that are never copied', () => {
        const keys = EMAIL_CC_TRIGGERS.map((trigger) => trigger.key);
        expect(keys).toContain('INVOICE');
        for (const login of [
            'auth-service',
            'USER_CREDENTIALS',
            'OTP_SERVICE',
            'LEARNER_CREDENTIALS_SHARED',
            'GUARDIAN_ACCOUNT_CREATED',
        ]) {
            expect(keys).not.toContain(login);
        }
    });

    it('shows every email of the list and saves a change next to the stored rules', async () => {
        render(<NotificationSettings isTab />);
        fireEvent.click(await screen.findByText('subTabs.email'));
        for (const trigger of EMAIL_CC_TRIGGERS) {
            expect(screen.getByText(trigger.label)).toBeTruthy();
        }

        const certificate = screen.getByText('Certificate issued').closest('.rounded-md');
        fireEvent.click(within(certificate as HTMLElement).getByRole('switch'));
        fireEvent.click(screen.getAllByText('header.saveSettings')[0] as HTMLElement);

        await waitFor(() => expect(post).toHaveBeenCalledTimes(1));
        expect(post.mock.calls[0]?.[1].settings.emailCc.triggers).toEqual({
            INVOICE: rule,
            GUARDIAN_ACCOUNT_CREATED: rule,
            CERTIFICATE_ISSUED: { enabled: true, cc: [] },
        });
    });
});
