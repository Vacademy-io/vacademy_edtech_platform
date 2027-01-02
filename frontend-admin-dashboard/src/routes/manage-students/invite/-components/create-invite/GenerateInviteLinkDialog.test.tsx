import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';
import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { Component, Suspense, type ReactNode } from 'react';
import i18next from 'i18next';
import { toast } from 'sonner';
import {
    GET_PAYMENTS_URL,
    GET_REFERRAL_LIST_URL,
    GET_SINGLE_INVITE_DETAILS,
    UPDATE_INVITE_URL,
} from '@/constants/urls';
import GenerateInviteLinkDialog from './GenerateInviteLinkDialog';

const { axiosMock, instituteStore, translation, nothing } = vi.hoisted(() => ({
    axiosMock: Object.assign(vi.fn(), { get: vi.fn(), put: vi.fn(), post: vi.fn() }),
    // One object for every render: the dialog's effects depend on what it holds.
    instituteStore: {
        instituteDetails: { tags: [], institute_logo_file_id: '', learner_portal_base_url: '' },
        getPackageSessionId: () => 'batch-1',
    },
    translation: { t: (key: string) => key, i18n: { language: 'en' } },
    nothing: () => null,
}));

vi.mock('@/lib/auth/axiosInstance', () => ({ default: axiosMock }));
vi.mock('sonner', () => ({ toast: { success: vi.fn(), error: vi.fn() } }));
vi.mock('react-i18next', async (importOriginal) => ({
    ...(await importOriginal<typeof import('react-i18next')>()),
    useTranslation: () => translation,
}));
vi.mock('@/lib/auth/instituteUtils', async (importOriginal) => ({
    ...(await importOriginal<typeof import('@/lib/auth/instituteUtils')>()),
    getCurrentInstituteId: () => 'institute-1',
}));
vi.mock('@/stores/students/students-list/useInstituteDetailsStore', () => ({
    useInstituteDetailsStore: () => instituteStore,
}));
vi.mock('@/hooks/use-file-upload', () => ({
    useFileUpload: () => ({ uploadFile: vi.fn(), getPublicUrl: vi.fn() }),
}));
vi.mock('@/components/common/layout-container/sidebar/utils', () => ({
    getTerminology: (_key: string, fallback: string) => fallback,
}));
vi.mock('@/routes/settings/-components/NamingSettings', () => ({
    OtherTerms: { Invite: 'Invite' },
    SystemTerms: { Invite: 'Invite' },
}));
vi.mock('@/routes/study-library/courses/course-details/-utils/helper', () => ({
    transformApiDataToCourseDataForInvite: vi.fn(),
}));
vi.mock('../../-utils/getInviteListCustomFields', () => ({
    getInviteListCustomFields: () => [],
    getInviteListCustomFieldsAsync: async () => [],
}));

// The referral card and the two referral dialogs are the real ones; the other parts of the
// dialog are left out.
vi.mock('./PaymentPlansDialog', () => ({ PaymentPlansDialog: nothing }));
vi.mock('./AddPaymentPlanDialog', () => ({ default: nothing }));
vi.mock('./DiscountSettingsDialog', () => ({ DiscountSettingsDialog: nothing }));
vi.mock('./AddDiscountDialog', () => ({ AddDiscountDialog: nothing }));
vi.mock('./AddReferralProgramDialog', () => ({ AddReferralProgramDialog: nothing }));
vi.mock('./PreviewInviteLink', () => ({ default: nothing }));
vi.mock('./-components/InviteNameCard', () => ({ default: nothing }));
vi.mock('./-components/InstituteBrandingCard', () => ({ default: nothing }));
vi.mock('./-components/CoursePreviewCard', () => ({ default: nothing }));
vi.mock('./-components/PaymentPlanCard', () => ({ default: nothing }));
vi.mock('./-components/AutopaySettingsCard', () => ({ default: nothing }));
vi.mock('./-components/RestrictSameBatch', () => ({ default: nothing }));
vi.mock('./-components/CustomInviteFormCard', () => ({ default: nothing }));
vi.mock('./-components/LearnerAccessDurationCard', () => ({ default: nothing }));
vi.mock('./-components/CustomHTMLCard', () => ({ default: nothing }));
vi.mock('./-components/InviteAvailabilityCard', () => ({ default: nothing }));
vi.mock('./-components/PostFormFillConfigurationCard', () => ({ default: nothing }));
vi.mock('./-components/SubOrgSettingsCard', () => ({ default: nothing }));
vi.mock('./-components/TeamNotificationsCard', async () => {
    const { forwardRef } = await import('react');
    return { default: forwardRef(() => null) };
});

const referral = (name: string) => ({
    id: 'r-1',
    name,
    status: 'ACTIVE',
    source: 'INSTITUTE',
    source_id: 'institute-1',
    referrer_discount_json: '{"tiers":[]}',
    referee_discount_json: '{"tiers":[]}',
    referrer_vesting_days: 0,
    tag: '',
    description: '',
    created_at: '2026-01-01T00:00:00Z',
    updated_at: '2026-01-01T00:00:00Z',
});

// The option as the invite holds it, and the same option as the list gives it.
const onInvite = referral('Friends');
const onList = referral('Friends and family');

const plan = { id: 'plan-1', name: 'One payment', actual_price: 100, currency: 'INR' };

const paymentOption = {
    id: 'pay-1',
    name: 'One payment',
    status: 'ACTIVE',
    source: 'INSTITUTE',
    source_id: 'institute-1',
    tag: 'DEFAULT',
    type: 'ONE_TIME',
    require_approval: false,
    payment_option_metadata_json: '{"currency":"INR","upfrontData":{"fullPrice":"100"}}',
    payment_plans: [plan],
};

const invite = {
    id: 'invite-1',
    name: 'Spring intake',
    start_date: '',
    end_date: '',
    invite_code: 'spring',
    status: 'ACTIVE',
    institute_id: 'institute-1',
    vendor: 'STRIPE',
    vendor_id: 'STRIPE',
    currency: 'INR',
    tag: '',
    learner_access_days: 30,
    web_page_meta_data_json: '{}',
    setting_json: '{}',
    institute_custom_fields: [],
    package_session_to_payment_options: [
        {
            id: 'link-1',
            package_session_id: 'batch-1',
            payment_option: {
                ...paymentOption,
                payment_plans: [{ ...plan, referral_option: onInvite }],
            },
        },
    ],
};

const inviteUrl = GET_SINGLE_INVITE_DETAILS.replace('{instituteId}', 'institute-1').replace(
    '{enrollInviteId}',
    'invite-1'
);

const refusal = () =>
    Object.assign(new Error('Request failed with status code 403'), {
        response: {
            status: 403,
            data: { ex: 'Referral options are for the staff', responseCode: '403 FORBIDDEN' },
        },
    });

const serve = (referralList: 'refused' | unknown[]) => {
    axiosMock.mockImplementation(async (request: { method: string; url: string }) => {
        if (request.url === GET_REFERRAL_LIST_URL) {
            if (referralList === 'refused') throw refusal();
            return { data: referralList };
        }
        if (request.url === GET_PAYMENTS_URL) return { data: [paymentOption] };
        if (request.url === inviteUrl) return { data: invite };
        throw new Error(`not expected: ${request.method} ${request.url}`);
    });
    axiosMock.get.mockResolvedValue({ data: [] });
    axiosMock.put.mockResolvedValue({ data: {} });
};

const referralListRequests = () =>
    axiosMock.mock.calls.filter(([request]) => request.url === GET_REFERRAL_LIST_URL).length;

class Page extends Component<{ children: ReactNode }, { broken: boolean }> {
    state = { broken: false };

    static getDerivedStateFromError() {
        return { broken: true };
    }

    render() {
        return this.state.broken ? <p>page broken</p> : this.props.children;
    }
}

let client: QueryClient;

const openDialog = (existing?: { inviteLinkId: string; isEditInviteLink: boolean }) => {
    // As in the app: a read that fails is repeated three times before it is an error.
    client = new QueryClient();
    return render(
        <QueryClientProvider client={client}>
            <Page>
                <Suspense fallback={<p>page waiting</p>}>
                    <p>course page</p>
                    <GenerateInviteLinkDialog
                        showSummaryDialog
                        setShowSummaryDialog={vi.fn()}
                        selectedCourse={{ id: 'course-1', name: 'Algebra' }}
                        selectedBatches={[
                            {
                                sessionId: 'session-1',
                                levelId: 'level-1',
                                sessionName: '2026',
                                levelName: 'Beginner',
                                courseId: 'course-1',
                                courseName: 'Algebra',
                            },
                        ]}
                        singlePackageSessionId
                        {...existing}
                    />
                </Suspense>
            </Page>
        </QueryClientProvider>
    );
};

const savedReferralOption = () => {
    const [url, body] = axiosMock.put.mock.calls[0] as [
        string,
        {
            package_session_to_payment_options: {
                payment_option: { payment_plans: { referral_option: unknown }[] };
            }[];
        },
    ];
    expect(url).toBe(UPDATE_INVITE_URL);
    return body.package_session_to_payment_options[0]?.payment_option.payment_plans[0]
        ?.referral_option;
};

describe('GenerateInviteLinkDialog and the list of referral options', () => {
    beforeAll(async () => {
        // The form's schema takes default labels from i18next.t: without a catalog it gives the key.
        await i18next.init({ lng: 'en', resources: {} });
    });

    beforeEach(() => {
        vi.clearAllMocks();
    });

    afterEach(() => {
        // Ends a read that is still being repeated, so it cannot reach the next test.
        client.clear();
    });

    it('opens without referral options and says so when the list is refused', async () => {
        serve('refused');
        openDialog();

        expect(await screen.findByText('header.listRefused')).toBeTruthy();
        expect(screen.getByRole('button', { name: 'dialogTitle.create' })).toBeTruthy();
        expect(screen.getByText('course page')).toBeTruthy();
        expect(screen.queryByText('page waiting')).toBeNull();
        expect(screen.queryByText('page broken')).toBeNull();
        expect(referralListRequests()).toBe(1);
    });

    it('shows no such line when the list is given', async () => {
        serve([onList]);
        openDialog();

        expect(await screen.findByRole('button', { name: 'dialogTitle.create' })).toBeTruthy();
        expect(screen.queryByText('header.listRefused')).toBeNull();
        expect(referralListRequests()).toBe(1);
    });

    it('offers an empty list for a plan when the list is refused', async () => {
        serve('refused');
        openDialog({ inviteLinkId: 'invite-1', isEditInviteLink: true });

        fireEvent.click(await screen.findByRole('button', { name: 'card.configureReferrals' }));
        const choice = await screen.findByRole('dialog', { name: 'dialog.titleSelectPlan' });
        fireEvent.click(within(choice).getByText('One payment'));

        expect(await screen.findByText('referralList.empty')).toBeTruthy();
        expect(screen.queryByText('page broken')).toBeNull();
    });

    it('saves an invite with the referral option it has when the list is refused', async () => {
        serve('refused');
        openDialog({ inviteLinkId: 'invite-1', isEditInviteLink: true });

        const save = await screen.findByRole('button', { name: 'dialogTitle.update' });
        await waitFor(() => expect(save).toBeEnabled());
        fireEvent.click(save);

        await waitFor(() => expect(axiosMock.put).toHaveBeenCalledTimes(1));
        expect(savedReferralOption()).toEqual(onInvite);
        expect(toast.error).not.toHaveBeenCalled();
    });

    it('saves with the option of the list when the list is given', async () => {
        serve([onList]);
        openDialog({ inviteLinkId: 'invite-1', isEditInviteLink: true });

        const save = await screen.findByRole('button', { name: 'dialogTitle.update' });
        await waitFor(() => expect(save).toBeEnabled());
        fireEvent.click(save);

        await waitFor(() => expect(axiosMock.put).toHaveBeenCalledTimes(1));
        expect(savedReferralOption()).toEqual(onList);
        expect(toast.error).not.toHaveBeenCalled();
    });
});
