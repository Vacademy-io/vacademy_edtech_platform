import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { SITE_PLAN, SITE_PLANS, SITE_PLAN_UNITS } from '@/constants/urls';

/**
 * Plot layouts of the institute — what the `sitePlan` page section reads live.
 * A change here is on the website within half a minute, without publishing it.
 */

export type PlotStatus = 'AVAILABLE' | 'HOLD' | 'BOOKED' | 'ON_REQUEST';
export const PLOT_STATUSES: PlotStatus[] = ['AVAILABLE', 'HOLD', 'ON_REQUEST', 'BOOKED'];

/** Directions a plot can face, clockwise from north. */
export const PLOT_DIRECTIONS = ['N', 'NE', 'E', 'SE', 'S', 'SW', 'W', 'NW'];

export interface SitePlanSummary {
    id: string;
    name: string;
}

export interface SitePlanPlot {
    code: string;
    dimensions?: string;
    area_sqft?: number;
    status: PlotStatus;
    /** Sides on a road, front first: "W:9,S:12" (direction : width in metres). Two = corner plot. */
    roads?: string;
    /** Rupees; absent = the website asks the visitor to call. */
    rate_per_sqft?: number;
    /** Staff only; the public site never receives it. */
    note?: string;
    updated_at?: string | number;
}

export interface SitePlan extends SitePlanSummary {
    drawing: {
        width: number;
        height: number;
        shapes?: Array<{ kind: string; d: string }>;
        labels?: Array<{ text: string; x: number; y: number; angle?: number; kind?: string }>;
        units: Array<{ code: string; d: string; x: number; y: number }>;
    };
    units: SitePlanPlot[];
}

/** A field left out is unchanged; note '', roads '' and rate_per_sqft 0 clear theirs. */
export interface PlotChange {
    code: string;
    status?: PlotStatus;
    note?: string;
    roads?: string;
    rate_per_sqft?: number;
}

export const listSitePlans = async (instituteId: string): Promise<SitePlanSummary[]> =>
    (await authenticatedAxiosInstance.get<SitePlanSummary[]>(SITE_PLANS(instituteId))).data;

export const getSitePlan = async (instituteId: string, planId: string): Promise<SitePlan> =>
    (await authenticatedAxiosInstance.get<SitePlan>(SITE_PLAN(instituteId, planId))).data;

export const updatePlots = async (
    instituteId: string,
    planId: string,
    units: PlotChange[]
): Promise<SitePlan> =>
    (await authenticatedAxiosInstance.put<SitePlan>(SITE_PLAN_UNITS(instituteId, planId), { units }))
        .data;
