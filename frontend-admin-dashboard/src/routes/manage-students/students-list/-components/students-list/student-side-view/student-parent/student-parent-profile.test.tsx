import { AxiosError } from 'axios';
import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { beforeEach, describe, expect, it, vi } from 'vitest';

const { api, post, toastError } = vi.hoisted(() => ({
    api: vi.fn(),
    post: vi.fn(),
    toastError: vi.fn(),
}));

vi.mock('react-i18next', () => ({ useTranslation: () => ({ t: (key: string) => key }) }));
vi.mock('@/i18n', () => ({ default: { t: (key: string) => key } }));
vi.mock('sonner', () => ({ toast: { error: toastError, success: vi.fn(), warning: vi.fn() } }));
vi.mock('@/lib/auth/axiosInstance', () => ({ default: Object.assign(api, { post }) }));
vi.mock('@/lib/auth/instituteUtils', () => ({
    getCurrentInstituteId: () => 'inst-1',
    getActiveRoleDisplaySettingsKey: () => 'role',
}));
vi.mock('@/services/display-settings', () => ({
    getDisplaySettingsFromCache: () => ({ learnerManagement: { allowViewPassword: false } }),
    getDisplaySettingsWithFallback: vi.fn(),
}));
vi.mock('@/services/student-list-section/getStudentCredentails', () => ({
    useStudentCredentails: () => ({ data: undefined, isLoading: false }),
}));
vi.mock('@/hooks/use-parent-settings', () => ({ useParentSettings: () => ({ enabled: false }) }));
vi.mock('../../../../-hooks/useParentLink', () => ({
    useParentLink: () => ({ mutateAsync: vi.fn(), isPending: false }),
}));
vi.mock('../../../../-components/enroll-bulk/components/GuardianLinkPanel', () => ({
    GuardianLinkPanel: () => null,
}));

import { GET_PARENT_LINK_CHILDREN } from '@/constants/urls';
import { StudentParentProfile } from './student-parent-profile';

/** A student with a guardian; asks for the guardian's login details to be sent. */
const share = async () => {
    render(
        <QueryClientProvider client={new QueryClient()}>
            <StudentParentProfile userId="student-1" />
        </QueryClientProvider>
    );
    fireEvent.click(await screen.findByText('guardianSection.shareCredentials'));
};

describe("a guardian's login details that are not sent", () => {
    beforeEach(() => {
        vi.clearAllMocks();
        api.mockImplementation(({ url }: { url: string }) =>
            Promise.resolve({
                data:
                    url === GET_PARENT_LINK_CHILDREN
                        ? []
                        : { id: 'guardian-1', full_name: 'Guardian One', email: 'g1@example.com' },
            })
        );
    });

    it('shows the sentence of the server when it refuses the send', async () => {
        post.mockRejectedValue(
            new AxiosError('Request failed', 'ERR_BAD_REQUEST', undefined, undefined, {
                status: 403,
                data: { ex: "You cannot send this person's login details" },
            } as never)
        );
        await share();
        await waitFor(() =>
            expect(toastError.mock.calls).toEqual([["You cannot send this person's login details"]])
        );
    });

    it('shows the fixed text when the server gave no sentence', async () => {
        post.mockRejectedValue(new AxiosError('Network Error', 'ERR_NETWORK'));
        await share();
        await waitFor(() =>
            expect(toastError.mock.calls).toEqual([['toast.guardianCredentialsSendFailed']])
        );
    });
});
