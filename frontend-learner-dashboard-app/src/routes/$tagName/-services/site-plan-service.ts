import axios from "axios";
import { BASE_URL } from "@/constants/urls";

/**
 * Public read of a plot layout (Manage Pages → Plot layouts), for the
 * catalogue `sitePlan` section: the drawing, and each plot's size and status.
 * Staff notes never reach this endpoint (see PublicSitePlanController).
 */

const publicAxios = axios.create({ withCredentials: false });

export type PlotStatus = "AVAILABLE" | "HOLD" | "BOOKED" | "ON_REQUEST";

export interface SitePlanShape {
  kind: "ground" | "park" | "road";
  d: string;
}

export interface SitePlanLabel {
  text: string;
  x: number;
  y: number;
  angle?: number;
  kind?: "road" | "park" | "gate";
}

export interface SitePlanPlotShape {
  code: string;
  d: string;
  x: number;
  y: number;
}

export interface SitePlanDrawing {
  width: number;
  height: number;
  shapes?: SitePlanShape[];
  labels?: SitePlanLabel[];
  units: SitePlanPlotShape[];
}

export interface SitePlanPlot {
  code: string;
  dimensions?: string | null;
  area_sqft?: number | null;
  status: PlotStatus;
  /** Sides on a road, front first: "W:9,S:12" (direction : width in metres). */
  roads?: string | null;
  /** Rupees; absent = the visitor is asked to call for the price. */
  rate_per_sqft?: number | null;
}

export interface SitePlan {
  id: string;
  name: string;
  drawing: SitePlanDrawing;
  units: SitePlanPlot[];
}

export const getSitePlan = async (planId: string): Promise<SitePlan> => {
  const res = await publicAxios.get<SitePlan>(
    `${BASE_URL}/admin-core-service/public/site-plan/v1/${encodeURIComponent(planId)}`
  );
  return res.data;
};
