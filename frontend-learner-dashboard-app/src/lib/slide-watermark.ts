import { effectiveRoleKey, normalizeRoleKey } from "@/constants/slide-download-permission";

/**
 * The learner's own name and the last 4 digits of their phone, drawn over lessons so a leaked
 * recording or screenshot names who it came from. Set per role in admin Settings → Content
 * Protection, stored under SLIDE_WATERMARK_SETTING as { version: 1, roles: { LEARNER: { enabled } } }.
 *
 * Learners get it unless the institute switched it off; every other role only when switched on.
 */
export const SLIDE_WATERMARK_SETTING_KEY = "SLIDE_WATERMARK_SETTING";

export interface SlideWatermarkData {
  version?: number;
  roles?: Record<string, { enabled?: boolean }>;
}

/** The setting out of the institute's settings map (`{ KEY: { data } }`, optionally under `setting`). */
export function pickWatermark(map: unknown): SlideWatermarkData | null {
  if (!map || typeof map !== "object") return null;
  const setting = (map as { setting?: unknown }).setting;
  const inner = (setting && typeof setting === "object" ? setting : map) as Record<string, { data?: unknown } | undefined>;
  const data = inner[SLIDE_WATERMARK_SETTING_KEY]?.data;
  return data && typeof data === "object" ? (data as SlideWatermarkData) : null;
}

export function watermarkFromRaw(raw: string | null | undefined): SlideWatermarkData | null {
  if (!raw) return null;
  try {
    return pickWatermark(JSON.parse(raw));
  } catch {
    return null;
  }
}

/** Resolved from the most privileged role (ADMIN > TEACHER > LEARNER), like the other protections. */
export function isWatermarkOn(data: SlideWatermarkData | null, roleNames: string[]): boolean {
  const canonical = roleNames.map(normalizeRoleKey).filter(Boolean);
  const effective = effectiveRoleKey(canonical);
  if (effective) {
    const saved = data?.roles?.[effective]?.enabled;
    return typeof saved === "boolean" ? saved : effective === "LEARNER";
  }
  return canonical.some((r) => data?.roles?.[r]?.enabled === true);
}

export interface WatermarkIdentity {
  full_name?: string | null;
  mobile_number?: string | null;
  username?: string | null;
}

const lastFour = (value: string | null | undefined): string => {
  const digits = (value ?? "").replace(/\D/g, "");
  return digits.length >= 8 ? `••${digits.slice(-4)}` : "";
};

/** A username can be a whole phone number or an email address: neither is shown in full. */
const shortUsername = (value: string | null | undefined): string => {
  const username = (value ?? "").trim();
  if (/^[+\d\s()-]+$/.test(username) && lastFour(username)) return lastFour(username);
  return username.split("@")[0]!.slice(0, 16);
};

/** "Asha Verma · ••3210". Never the full phone number; the username stands in when there is no phone. */
export function watermarkText(who: WatermarkIdentity | null | undefined): string {
  const name = (who?.full_name ?? "").trim();
  const tail = lastFour(who?.mobile_number) || shortUsername(who?.username);
  return [name, tail].filter(Boolean).join(" · ").slice(0, 60);
}

/** "moving" = one mark that jumps around (video); "tiled" = faint repeated marks (pages read at leisure). */
export type WatermarkStyle = "moving" | "tiled";

const TILED_DOCUMENTS = new Set(["PDF", "DOC", "DOCX", "HTML", "PPT", "PPT_ANIM", "PRESENTATION"]);

/** Which mark a slide gets; null for quizzes, code, games and other slides the learner works in. */
export function watermarkStyleFor(
  sourceType: string | null | undefined,
  documentType: string | null | undefined
): WatermarkStyle | null {
  if (sourceType === "VIDEO" || sourceType === "AI_VIDEO" || sourceType === "HTML_VIDEO") return "moving";
  if (sourceType === "DOCUMENT" && TILED_DOCUMENTS.has((documentType ?? "").toUpperCase())) return "tiled";
  return null;
}
