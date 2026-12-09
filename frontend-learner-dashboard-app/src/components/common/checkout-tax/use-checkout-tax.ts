import { useEffect, useState } from 'react';
import { instituteSettingsCache } from '@/services/institute-settings-cache';
import { getInstituteDetails } from '@/services/signup-api';
import { NO_CHECKOUT_TAX, readCheckoutTax, type CheckoutTax } from './checkout-tax';

const parse = (raw: unknown): unknown => {
    if (typeof raw === 'string' && raw.length > 0) {
        try {
            return JSON.parse(raw);
        } catch {
            return null;
        }
    }
    return raw && typeof raw === 'object' ? raw : null;
};

/**
 * The institute's "add tax at checkout" setting, for the page that shows the amount to pay.
 * Same two reads as the coupon switch: the persistent cache for the first paint, then the live
 * institute details so a freshly changed admin setting shows without clearing the app's cache.
 * Fails to "no tax", which is also what the server charges when it cannot read the setting.
 */
export const useCheckoutTax = (): CheckoutTax => {
    const [tax, setTax] = useState<CheckoutTax>(NO_CHECKOUT_TAX);

    useEffect(() => {
        let cancelled = false;
        (async () => {
            try {
                const cached = readCheckoutTax(await instituteSettingsCache.getCachedSettings());
                if (!cancelled && cached.components.length > 0) setTax(cached);
            } catch {
                // The live read below still runs.
            }
            try {
                const instituteId = await instituteSettingsCache.getCachedInstituteId();
                if (cancelled || !instituteId) return;
                const details = await getInstituteDetails(instituteId);
                if (cancelled) return;
                setTax(readCheckoutTax(parse((details as { setting?: unknown })?.setting)));
            } catch {
                // Keep whatever the cache said.
            }
        })();
        return () => {
            cancelled = true;
        };
    }, []);

    return tax;
};
