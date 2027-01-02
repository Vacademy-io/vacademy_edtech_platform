import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { LeadPanel } from '@/routes/communication/inbox/-components/lead-panel';
import type { InboxLead } from '@/routes/communication/inbox/-services/inbox-leads-api';

const { post, updateLeadTier, role } = vi.hoisted(() => ({
    post: vi.fn(),
    updateLeadTier: vi.fn(),
    role: { admin: true },
}));

vi.mock('react-i18next', () => ({
    useTranslation: () => ({
        t: (key: string, o?: Record<string, unknown>) => (o?.name ? `${key}:${o.name}` : key),
        i18n: { language: 'en' },
    }),
}));
vi.mock('@/lib/auth/axiosInstance', () => ({ default: { post } }));
vi.mock('@/lib/auth/roleUtils', () => ({ isAdminForInstitute: () => role.admin }));
vi.mock('@/lib/display-settings/lead-actions', () => ({
    useLeadActionVisibility: () => ({ canAddLead: false, canEditFormResponses: false }),
}));
vi.mock('@/hooks/use-lead-terminology', () => ({
    useLeadTerminology: () => ({
        tier: 'Tier',
        leadStatus: 'Lead status',
        campaignType: 'Source',
        leadSource: 'Audience list',
    }),
}));
vi.mock('@/hooks/use-lead-statuses', () => ({ useLeadStatuses: () => ({ statuses: [] }) }));
vi.mock('@/hooks/use-lead-tiers', () => {
    const tiers = ['HOT', 'WARM', 'COLD'].map((k) => ({ tier_key: k, label: k, color: '#000000' }));
    return {
        tierChipStyle: () => ({}),
        useLeadTiers: () => ({
            tiers,
            byKey: (k?: string) => tiers.find((x) => x.tier_key === k),
            resolve: () => 'WARM',
            labelFor: (k: string) => k,
        }),
    };
});
vi.mock('@/components/shared/leads/services/update-lead-tier', () => ({ updateLeadTier }));
vi.mock('@/components/shared/lead-status-select', () => ({ LeadStatusSelect: () => null }));
vi.mock('@/components/shared/assign-counselor-to-lead-dialog', () => ({
    AssignCounselorToLeadDialog: () => null,
}));
vi.mock('@/components/shared/leads/migrate-leads-dialog', () => ({
    MigrateLeadsDialog: (p: { responseIds: string[]; currentAudienceId: string }) => (
        <div data-testid="move">{`${p.responseIds.join()} from ${p.currentAudienceId}`}</div>
    ),
}));
vi.mock('@/routes/audience-manager/recent-leads/-components/add-lead-dialog', () => ({
    AddLeadDialog: () => null,
}));
vi.mock(
    '@/routes/manage-students/students-list/-components/students-list/student-side-view/student-lead-profile/student-lead-profile',
    () => ({ AddNoteForm: () => <div>note box</div> })
);

const PHONE = '919000000001';
const entry = (id: string, list: string) => ({
    response_id: id,
    user_id: 'u1',
    lead_name: 'Riya Jain',
    audience_id: `aud-${id}`,
    list_name: list,
    best_score: 60,
    opted_out: false,
});

function show(lead: Partial<InboxLead>) {
    post.mockResolvedValue({ data: [{ phone: PHONE, ...lead }] });
    render(
        <QueryClientProvider client={new QueryClient()}>
            <LeadPanel
                instituteId="inst"
                phone={PHONE}
                onOpenProfile={vi.fn()}
                onNext={vi.fn()}
                findingNext={false}
                onClose={vi.fn()}
            />
        </QueryClientProvider>
    );
}

describe('LeadPanel', () => {
    beforeEach(() => {
        role.admin = true;
        updateLeadTier.mockReset().mockResolvedValue({});
        post.mockReset();
    });
    afterEach(cleanup);

    it('shows a score’s suggestion without choosing it, and marks in one click', async () => {
        show({ state: 'LEAD', entries: [entry('r1', 'Site visits')] });
        const hot = await screen.findByRole('button', { name: 'HOT' });
        expect(screen.getByText('scoreSuggests')).toBeTruthy();
        expect(screen.getByRole('button', { name: 'WARM' }).getAttribute('aria-pressed')).toBe(
            'false'
        );

        updateLeadTier.mockImplementation(async () => {
            const saved = { ...entry('r1', 'Site visits'), lead_tier: 'HOT' };
            post.mockResolvedValue({ data: [{ phone: PHONE, state: 'LEAD', entries: [saved] }] });
        });
        fireEvent.click(hot);

        await waitFor(() => expect(post).toHaveBeenCalledTimes(2));
        expect(hot.getAttribute('aria-pressed')).toBe('true');
        expect(updateLeadTier).toHaveBeenCalledWith('u1', 'inst', 'HOT');
    });

    it('takes the mark back when it could not be saved', async () => {
        updateLeadTier.mockRejectedValue(new Error('down'));
        show({ state: 'LEAD', entries: [entry('r1', 'Site visits')] });
        const hot = await screen.findByRole('button', { name: 'HOT' });
        fireEvent.click(hot);
        await waitFor(() => expect(post).toHaveBeenCalledTimes(2));
        await waitFor(() => expect(hot.getAttribute('aria-pressed')).toBe('false'));
    });

    it('moves the entry of the list that is chosen', async () => {
        show({ state: 'LEAD', entries: [entry('r1', 'Site visits'), entry('r2', 'Old leads')] });
        fireEvent.change(await screen.findByRole('combobox'), { target: { value: 'r2' } });
        fireEvent.click(screen.getByRole('button', { name: 'move' }));
        expect(screen.getByTestId('move').textContent).toBe('r2 from aud-r2');
    });

    it('offers moving to admins only', async () => {
        role.admin = false;
        show({ state: 'LEAD', entries: [entry('r1', 'Site visits')] });
        await screen.findByRole('button', { name: 'HOT' });
        expect(screen.queryByRole('button', { name: 'move' })).toBeNull();
    });

    it('only names the counsellor of someone else’s lead', async () => {
        show({ state: 'ASSIGNED_ELSEWHERE', counsellor_name: 'Asha' });
        await screen.findByText('assignedTo:Asha');
        expect(screen.queryByRole('button', { name: 'HOT' })).toBeNull();
        expect(screen.queryByText('openProfile')).toBeNull();
    });

    it('offers to add a number that is not a lead', async () => {
        show({ state: 'NONE' });
        await screen.findByText('notALead');
        expect(screen.getByRole('button', { name: 'addLead' })).toBeTruthy();
    });
});
