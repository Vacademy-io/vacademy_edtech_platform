import {
    ArrowUUpLeft,
    BellRinging,
    Browser,
    Buildings,
    CashRegister,
    CreditCard,
    FileText,
    type IconProps,
    MapPin,
    Percent,
    Printer,
    Truck,
    UsersThree,
} from '@phosphor-icons/react';
import { COMMERCE_FEATURE, type CommerceFeatureKey } from '@/lib/commerce/commerce-access';

/**
 * The Commerce Settings cards. A card with a `to` opens its page; a card
 * without one would be drawn as "coming soon" (none today). Each card's
 * `anyFeature` matches the page gate of its route, so the grid and the page
 * agree on when it is available.
 * Titles and descriptions live in the `commerce` strings under `settings.cards`.
 */
export interface SettingsCard {
    id: string;
    icon: React.FC<IconProps>;
    /** Route of the card's page; undefined = coming soon. */
    to?: string;
    /**
     * Features the page's endpoints check (ANY). The card is shown as not
     * available, with the reason, when the institute has none of them.
     */
    anyFeature?: readonly CommerceFeatureKey[];
}

export const SETTINGS_CARDS: readonly SettingsCard[] = [
    {
        id: 'business',
        icon: Buildings,
        to: '/commerce/settings/business',
        anyFeature: [COMMERCE_FEATURE.TAX_REPORTS],
    },
    {
        id: 'taxClasses',
        icon: Percent,
        to: '/commerce/settings/tax-classes',
        anyFeature: [COMMERCE_FEATURE.TAX_REPORTS],
    },
    {
        id: 'locations',
        icon: MapPin,
        to: '/commerce/settings/locations',
        anyFeature: [COMMERCE_FEATURE.STOCK],
    },
    {
        id: 'staff',
        icon: UsersThree,
        to: '/commerce/settings/staff',
        anyFeature: [COMMERCE_FEATURE.STOCK, COMMERCE_FEATURE.POS],
    },
    // Settings routes accept any commerce feature, so no anyFeature here.
    { id: 'notifications', icon: BellRinging, to: '/commerce/settings/notifications' },
    {
        id: 'registers',
        icon: CashRegister,
        to: '/commerce/settings/registers',
        anyFeature: [COMMERCE_FEATURE.POS],
    },
    {
        id: 'shipping',
        icon: Truck,
        to: '/commerce/settings/shipping',
        anyFeature: [COMMERCE_FEATURE.ORDERS],
    },
    {
        id: 'payments',
        icon: CreditCard,
        to: '/commerce/settings/payments',
        anyFeature: [COMMERCE_FEATURE.ORDERS, COMMERCE_FEATURE.POS],
    },
    {
        id: 'documents',
        icon: FileText,
        to: '/commerce/settings/documents',
        anyFeature: [COMMERCE_FEATURE.ORDERS, COMMERCE_FEATURE.POS],
    },
    {
        id: 'returns',
        icon: ArrowUUpLeft,
        to: '/commerce/settings/returns',
        anyFeature: [COMMERCE_FEATURE.ORDERS, COMMERCE_FEATURE.POS],
    },
    {
        id: 'labels',
        icon: Printer,
        to: '/commerce/settings/labels',
        anyFeature: [COMMERCE_FEATURE.STOCK, COMMERCE_FEATURE.POS],
    },
    {
        id: 'storefront',
        icon: Browser,
        to: '/commerce/settings/storefront',
        anyFeature: [COMMERCE_FEATURE.CATALOGUE],
    },
];
