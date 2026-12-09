import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { PUBLIC_PAGES_ANALYTICS } from '@/constants/urls';
import { getBrowserTimezoneOrUndefined } from '@/utils/timezone';

export type PublicPageType =
    | 'invite'
    | 'product_page'
    | 'audience_form'
    | 'invoice_payment'
    | 'payment_result';

export interface PublicPagesRevenue {
    currency: string;
    amount: number;
    purchases: number;
}

export interface PublicPagesDailyPoint {
    /** YYYY-MM-DD in the viewer zone. */
    day: string;
    views: number;
    visitors: number;
    leads: number;
    enrolments: number;
}

export interface PublicPagesBreakdown {
    name: string;
    views: number;
    visitors: number;
    leads: number;
    enrolments: number;
}

export interface PublicPagesLink {
    pageType: PublicPageType;
    entityId: string;
    name: string | null;
    views: number;
    visitors: number;
    formStarts: number;
    leads: number;
    enrolments: number;
}

export interface PublicPagesAnalytics {
    views: number;
    visitors: number;
    sessions: number;
    formStarts: number;
    leads: number;
    checkouts: number;
    purchases: number;
    signups: number;
    paymentFailures: number;
    revenue: PublicPagesRevenue[];
    daily: PublicPagesDailyPoint[];
    pageTypes: PublicPagesBreakdown[];
    links: PublicPagesLink[];
    sources: PublicPagesBreakdown[];
    /** Every link and form with activity in the range (unfiltered), for the picker. */
    entities: PublicPagesLink[];
}

/** The page families the widget can be narrowed to. */
export type PublicPagesTypeFilter = 'invite' | 'audience_form' | 'product_page';

export interface PublicPagesFilter {
    /** Page families to include; empty or absent means all of them. */
    pageTypes?: PublicPagesTypeFilter[];
    /**
     * Picked links as `type:id` (see entityKey). A picked link narrows only its
     * own type: invites + form X is every invite and just form X.
     */
    entities?: string[];
}

/** The filter key of one link or form: `invite:abc12`, `audience_form:<uuid>`. */
export const entityKey = (link: Pick<PublicPagesLink, 'pageType' | 'entityId'>): string =>
    `${link.pageType}:${link.entityId}`;

export const PUBLIC_PAGES_RANGES = [7, 30, 90] as const;
export type PublicPagesRange = (typeof PUBLIC_PAGES_RANGES)[number];

/**
 * First-party traffic, funnel and enrolments for the institute's public pages.
 * The server checks the instituteId against the caller's own institutes.
 */
export const fetchPublicPagesAnalytics = async (
    instituteId: string,
    days: PublicPagesRange,
    filter: PublicPagesFilter = {}
): Promise<PublicPagesAnalytics> => {
    const { data } = await authenticatedAxiosInstance.get<PublicPagesAnalytics>(
        PUBLIC_PAGES_ANALYTICS,
        {
            params: {
                instituteId,
                days,
                timeZone: getBrowserTimezoneOrUndefined(),
                // Comma separated: Spring binds it to a List, while the default
                // axios array form (pageType[]=…) would not bind at all.
                pageType: filter.pageTypes?.length ? filter.pageTypes.join(',') : undefined,
                entity: filter.entities?.length ? filter.entities.join(',') : undefined,
            },
        }
    );
    return data;
};
