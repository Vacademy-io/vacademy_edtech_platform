/**
 * Shop settings grid (settings build, lane Z): every card opens its page; a
 * card whose features are all off is drawn as "not in your plan" and is not a
 * link; nothing is drawn as coming soon.
 */
import type { ReactNode } from 'react';
import { render, screen, within } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import {
    COMMERCE_FEATURE,
    COMMERCE_ROLE,
    type CommerceFeatureKey,
    resolveCommerceAccess,
} from '@/lib/commerce/commerce-access';
import type { CommerceAccessState } from '@/lib/commerce/use-commerce-access';

const state = vi.hoisted(() => ({ access: null as unknown }));

vi.mock('@/lib/commerce/use-commerce-access', () => ({ useCommerceAccess: () => state.access }));
vi.mock('react-i18next', async (importOriginal) => ({
    ...(await importOriginal<object>()),
    useTranslation: () => ({ t: (key: string) => key, i18n: { language: 'en' } }),
}));
vi.mock('@tanstack/react-router', () => ({
    Link: ({ children, to }: { children: ReactNode; to: string }) => (
        <a href={to} data-testid="card-link">
            {children}
        </a>
    ),
}));

import { SettingsCardGrid } from './SettingsCardGrid';
import { SETTINGS_CARDS } from './settings-cards';

const setFeatures = (on: readonly CommerceFeatureKey[]) => {
    state.access = {
        ...resolveCommerceAccess({
            roles: [COMMERCE_ROLE.STORE_MANAGER],
            isFeatureOn: (key: string) => (on as readonly string[]).includes(key),
        }),
        isResolved: true,
    } satisfies CommerceAccessState;
};

const ALL = Object.values(COMMERCE_FEATURE) as CommerceFeatureKey[];

const cardOf = (id: string) =>
    screen.getByText(`settings.cards.${id}.title`).closest('li') as HTMLElement;

describe('SettingsCardGrid', () => {
    it('with every feature on, every card is a link to its page and none is coming soon', () => {
        setFeatures(ALL);
        render(<SettingsCardGrid />);
        const hrefs = screen.getAllByTestId('card-link').map((a) => a.getAttribute('href'));
        expect(hrefs).toEqual(SETTINGS_CARDS.map((card) => card.to));
        expect(hrefs).toEqual(
            expect.arrayContaining([
                '/commerce/settings/shipping',
                '/commerce/settings/payments',
                '/commerce/settings/documents',
                '/commerce/settings/returns',
                '/commerce/settings/labels',
                '/commerce/settings/storefront',
            ])
        );
        expect(screen.queryByText('comingSoon.badge')).toBeNull();
        expect(screen.queryByText('settings.featureOffBadge')).toBeNull();
    });

    it('the six new cards carry the features their pages check', () => {
        const features = Object.fromEntries(SETTINGS_CARDS.map((card) => [card.id, card.anyFeature]));
        expect(features.shipping).toEqual([COMMERCE_FEATURE.ORDERS]);
        expect(features.payments).toEqual([COMMERCE_FEATURE.ORDERS, COMMERCE_FEATURE.POS]);
        expect(features.documents).toEqual([COMMERCE_FEATURE.ORDERS, COMMERCE_FEATURE.POS]);
        expect(features.returns).toEqual([COMMERCE_FEATURE.ORDERS, COMMERCE_FEATURE.POS]);
        expect(features.labels).toEqual([COMMERCE_FEATURE.STOCK, COMMERCE_FEATURE.POS]);
        expect(features.storefront).toEqual([COMMERCE_FEATURE.CATALOGUE]);
    });

    it('storefront without the catalogue is "feature off" and not a link', () => {
        setFeatures(ALL.filter((key) => key !== COMMERCE_FEATURE.CATALOGUE));
        render(<SettingsCardGrid />);
        const card = cardOf('storefront');
        expect(within(card).getByText('settings.featureOffBadge')).toBeTruthy();
        expect(within(card).queryByTestId('card-link')).toBeNull();
        expect(within(cardOf('shipping')).getByTestId('card-link')).toBeTruthy();
    });

    it('a counter-only shop: shipping off; payments, documents, returns and labels open', () => {
        setFeatures([COMMERCE_FEATURE.POS]);
        render(<SettingsCardGrid />);
        expect(within(cardOf('shipping')).getByText('settings.featureOffBadge')).toBeTruthy();
        ['payments', 'documents', 'returns', 'labels'].forEach((id) =>
            expect(within(cardOf(id)).getByTestId('card-link').getAttribute('href')).toBe(
                `/commerce/settings/${id}`
            )
        );
        expect(within(cardOf('storefront')).getByText('settings.featureOffBadge')).toBeTruthy();
    });
});
