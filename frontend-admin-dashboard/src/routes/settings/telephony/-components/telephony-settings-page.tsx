import { useEffect } from 'react';
import { useNavHeadingStore } from '@/stores/layout-container/useNavHeadingStore';
import { TelephonyProviderCards } from './telephony-provider-cards';
import { PageTitle } from '@/components/design-system/page-header';

/**
 * Single-page admin surface for telephony. The cards shown adapt to the active
 * provider's capabilities (Exotel: wallet + inbound guide + number fleet;
 * Airtel: per-counsellor extension map) — see TelephonyProviderCards.
 */
export function TelephonySettingsPage() {
    const { setNavHeading } = useNavHeadingStore();
    useEffect(() => {
        setNavHeading('Calling');
    }, [setNavHeading]);

    return (
        <div className="flex w-full flex-col gap-5">
            <div>
                <PageTitle>Calling</PageTitle>
                <p className="text-sm text-neutral-500">
                    Connect your telephony provider, manage caller-ID numbers, and pick how
                    leads are routed across them.
                </p>
            </div>
            <TelephonyProviderCards />
        </div>
    );
}
