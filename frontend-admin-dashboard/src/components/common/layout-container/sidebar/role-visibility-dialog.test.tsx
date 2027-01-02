import React, { useEffect, useState } from 'react';
import { describe, expect, it, vi } from 'vitest';
import { render, screen, waitFor } from '@testing-library/react';

const getDisplaySettings = vi.fn();
let bumpParent: () => void = () => {};

vi.mock('react-i18next', () => ({
    useTranslation: () => ({ t: (k: string) => k }),
}));
vi.mock('@tanstack/react-router', () => ({ useNavigate: () => vi.fn() }));
vi.mock('sonner', () => ({ toast: { success: vi.fn(), error: vi.fn() } }));
vi.mock('@/routes/manage-custom-teams/-services/custom-team-services', () => ({
    getAllRoles: vi.fn(async () => [{ id: 'r1', name: 'Counsellor' }]),
}));
vi.mock('@/services/display-settings', () => ({
    getDisplaySettings: (...args: unknown[]) => getDisplaySettings(...args),
    saveDisplaySettings: vi.fn(),
}));

import { RoleVisibilityDialog } from './role-visibility-dialog';

// Like the menu: loading a role's settings refreshes the caches, which re-renders
// the parent, which passes a brand-new `target` object.
function Parent() {
    const [, setN] = useState(0);
    useEffect(() => {
        bumpParent = () => setN((n) => n + 1);
    }, []);
    return (
        <RoleVisibilityDialog
            open
            onOpenChange={() => {}}
            target={{ kind: 'group', id: 'CRM' }}
            label="Sales"
        />
    );
}

describe('Who sees this? dialog', () => {
    it('loads each role once even when the menu re-renders while loading', async () => {
        getDisplaySettings.mockImplementation(async () => {
            bumpParent();
            return {
                sidebar: [],
                sidebarCategories: [{ id: 'CRM', visible: true, default: true }],
            };
        });
        render(<Parent />);
        await waitFor(() => expect(screen.getByText('Counsellor')).toBeTruthy());
        // Give a runaway effect time to show itself.
        await new Promise((r) => setTimeout(r, 200));
        // Admin, Teacher, Counsellor: one read each.
        expect(getDisplaySettings).toHaveBeenCalledTimes(3);
    });
});
