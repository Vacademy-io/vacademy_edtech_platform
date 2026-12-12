/**
 * "Show only Active by default" (Display Settings → learner list). When a role turns it
 * on, the learner lists send ACTIVE until a Status is picked; the pickers that share
 * the hook, and roles that left it off, keep the institute-wide statuses.
 */
import { describe, it, expect, vi, beforeEach } from 'vitest';
import { act, renderHook } from '@testing-library/react';

const navigate = () => {};
const searchParams: Record<string, unknown> = {};
vi.mock('@tanstack/react-router', () => ({
    useNavigate: () => navigate,
    useSearch: () => searchParams,
}));

const I18N = { t: (key: string) => key };
vi.mock('react-i18next', () => ({
    useTranslation: () => I18N,
}));

vi.mock('@/lib/auth/instituteUtils', () => ({
    getCurrentInstituteId: () => 'inst-1',
    getActiveRoleDisplaySettingsKey: () => 'ADMIN_DISPLAY_SETTINGS',
}));

const roleSettings = { learnerListColumns: { hiddenColumns: [], activeOnlyByDefault: true } };
vi.mock('@/services/display-settings', () => ({
    getDisplaySettingsFromCache: () => roleSettings,
}));

const NO_CUSTOM_FIELDS = { data: [] as unknown[] };
vi.mock('@/routes/audience-manager/list/-hooks/useCustomFieldSetup', () => ({
    useCustomFieldSetup: () => NO_CUSTOM_FIELDS,
}));

vi.mock('@/components/common/layout-container/sidebar/utils', () => ({
    getTerminologyPlural: () => 'Sessions',
    getTerminology: () => 'Session',
}));

const SELECTED_SESSION_STORE = { selectedSession: null, setSelectedSession: () => {} };
vi.mock('@/stores/study-library/selected-session-store', () => ({
    useSelectedSessionStore: () => SELECTED_SESSION_STORE,
}));

const STORE = {
    getAllSessions: () => [],
    instituteDetails: {
        batches_for_sessions: [],
        student_statuses: ['ACTIVE', 'INACTIVE'],
        dropdown_custom_fields: [],
        session_expiry_days: [],
    },
};
vi.mock('@/stores/students/students-list/useInstituteDetailsStore', () => ({
    useInstituteDetailsStore: () => STORE,
}));

import { useStudentFilters } from './useStudentFilters';

const render = (useRoleDefaultStatus: boolean) =>
    renderHook(() => useStudentFilters({ allowAllSessions: true, useRoleDefaultStatus }));

const search = async (hook: ReturnType<typeof render>['result'], text: string) => {
    act(() => {
        hook.current.handleSearchInputChange({
            target: { value: text },
        } as React.ChangeEvent<HTMLInputElement>);
    });
    await act(async () => {
        await hook.current.handleSearchEnter();
    });
};

describe('Active-only default on the learner list', () => {
    beforeEach(() => {
        roleSettings.learnerListColumns.activeOnlyByDefault = true;
    });

    it('lists only ACTIVE on load, while searching and after clearing', async () => {
        const { result } = render(true);
        expect(result.current.appliedFilters.statuses).toEqual(['ACTIVE']);

        await search(result, 'asha');
        expect(result.current.appliedFilters.statuses).toEqual(['ACTIVE']);

        await act(async () => {
            await result.current.handleClearFilters();
        });
        expect(result.current.appliedFilters.statuses).toEqual(['ACTIVE']);
    });

    it('still honours a Status the admin picks', async () => {
        const { result } = render(true);
        act(() => {
            result.current.handleFilterChange('statuses', [{ id: 'INACTIVE', label: 'INACTIVE' }]);
        });
        await act(async () => {
            await result.current.handleFilterClick();
        });
        expect(result.current.appliedFilters.statuses).toEqual(['INACTIVE']);
    });

    it('leaves the pickers and roles with the switch off unchanged', async () => {
        expect(render(false).result.current.appliedFilters.statuses).toEqual([
            'ACTIVE',
            'INACTIVE',
        ]);

        roleSettings.learnerListColumns.activeOnlyByDefault = false;
        const { result } = render(true);
        expect(result.current.appliedFilters.statuses).toEqual(['ACTIVE', 'INACTIVE']);
        await search(result, 'asha');
        expect(result.current.appliedFilters.statuses).toEqual([
            'ACTIVE',
            'INACTIVE',
            'TERMINATED',
        ]);
    });
});
