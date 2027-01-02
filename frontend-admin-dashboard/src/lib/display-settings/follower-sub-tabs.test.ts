import { describe, expect, it } from 'vitest';
import type { DisplaySettingsData } from '@/types/display-settings';
import { applyFollowerSubTabs } from './follower-sub-tabs';

type Sub = { id: string; visible: boolean; order: number; route: string; locked?: boolean };

const settings = (subs: Sub[]): DisplaySettingsData =>
    ({
        sidebar: [{ id: 'membership-management', visible: true, order: 1, subTabs: subs }],
    }) as unknown as DisplaySettingsData;

const feeDues = (s: DisplaySettingsData) =>
    s.sidebar[0]!.subTabs!.find((sub) => sub.id === 'fee-dues-sub');

const fees = (visible: boolean): Sub => ({
    id: 'student-fees-sub',
    visible,
    order: 3,
    route: '/financial-management/student-fees',
});
const dues = (visible: boolean): Sub => ({
    id: 'fee-dues-sub',
    visible,
    order: 4,
    route: '/financial-management/fee-dues',
});

describe('applyFollowerSubTabs', () => {
    it('copies Student Fees for settings saved before Fee dues existed', () => {
        const saved = settings([fees(false)]);
        const merged = applyFollowerSubTabs(settings([fees(false), dues(true)]), saved);
        expect(feeDues(merged)).toMatchObject({ visible: false, order: 3.5 });

        const on = applyFollowerSubTabs(settings([fees(true), dues(true)]), settings([fees(true)]));
        expect(feeDues(on)).toMatchObject({ visible: true, order: 3.5 });
    });

    it('never shows Fee dues where Student Fees is hidden, even when saved on', () => {
        const merged = applyFollowerSubTabs(
            settings([fees(false), dues(true)]),
            settings([fees(false), dues(true)])
        );
        expect(feeDues(merged)?.visible).toBe(false);
    });

    it('keeps Fee dues hidden when an admin hid it on its own', () => {
        const merged = applyFollowerSubTabs(
            settings([fees(true), dues(false)]),
            settings([fees(true), dues(false)])
        );
        expect(feeDues(merged)?.visible).toBe(false);
    });

    it('adds a hidden-unless-led entry when the tab does not list Fee dues at all', () => {
        const merged = applyFollowerSubTabs(settings([fees(false)]), settings([fees(false)]));
        expect(feeDues(merged)).toMatchObject({ visible: false });
    });

    it('shows Pricing only where the Payment dashboard is', () => {
        const dashboard = (visible: boolean): Sub => ({
            id: 'payment-dashboard-sub',
            visible,
            order: 1,
            route: '/payment-dashboard',
        });
        const pricing = (visible: boolean) =>
            applyFollowerSubTabs(
                settings([dashboard(visible)]),
                settings([dashboard(visible)])
            ).sidebar[0]!.subTabs!.find((sub) => sub.id === 'course-pricing-sub');
        expect(pricing(true)).toMatchObject({ visible: true, order: 1.5 });
        expect(pricing(false)).toMatchObject({ visible: false });
    });
});
