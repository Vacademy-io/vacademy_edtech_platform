import { useEffect } from "react";
import { BASE_URL } from "@/constants/urls";
import { captureUtmOnce, getStoredUtm } from "@/lib/utm-attribution";

/**
 * Tracking for institute catalogue sites — GA4 / Meta Pixel / GTM, configured
 * per-site in the page builder (Global Settings → Tracking & Analytics,
 * stored as globalSettings.tracking in the catalogue JSON).
 *
 * WHY THIS EXISTS: these sites had zero measurement — no pixel, no analytics,
 * no conversion events — so an institute buying Meta/Google ads could neither
 * optimise campaigns on enquiries nor answer "did the website work?". Scripts
 * inject only on catalogue routes (this hook lives in the two catalogue page
 * shells), never on the learner LMS surface.
 *
 * Every capture surface dispatches `vacademy:lead-captured` on success; this
 * hook forwards it as a GA4 `generate_lead` and a Meta `Lead` event.
 *
 * Each lead carries one `eventId` — the saved lead's id when the server
 * returned one, else a random id — sent as the Meta Pixel `eventID` and
 * pushed to the dataLayer as `event_id`. An institute that also sends the
 * lead to Meta from a server (Conversions API) passes the same id as
 * `event_id`, and Meta counts the two as one lead instead of two.
 */

export interface TrackingSettings {
  ga4MeasurementId?: string;
  metaPixelId?: string;
  gtmId?: string;
  /**
   * Meta advanced matching, off unless the site turns it on: the Lead event
   * then carries what the visitor typed (phone, e-mail, first name, city),
   * which the Pixel hashes before sending.
   */
  metaAdvancedMatching?: boolean;
}

declare global {
  interface Window {
    dataLayer?: unknown[];
    gtag?: (...args: unknown[]) => void;
    fbq?: ((...args: unknown[]) => void) & { queue?: unknown[]; loaded?: boolean };
    _fbq?: unknown;
  }
}

/** The page editor's preview (`?preview=true`) is an admin looking at a
 *  draft, not a visitor: no analytics event and no GA4/GTM/Pixel from it.
 *  Checked here, at the lowest level, so every caller is covered. */
const isEditorPreview = (): boolean =>
  typeof window !== "undefined" &&
  new URLSearchParams(window.location.search).get("preview") === "true";

const once = (id: string): boolean => {
  if (document.getElementById(id)) return false;
  return true;
};

const injectGa4 = (measurementId: string) => {
  if (!once("vac-ga4")) return;
  const s = document.createElement("script");
  s.id = "vac-ga4";
  s.async = true;
  s.src = `https://www.googletagmanager.com/gtag/js?id=${encodeURIComponent(measurementId)}`;
  document.head.appendChild(s);
  window.dataLayer = window.dataLayer || [];
  // gtag must push `arguments` (an Arguments object), not a spread array —
  // GA's snippet contract.
  // eslint-disable-next-line prefer-rest-params
  window.gtag = function gtag() { window.dataLayer!.push(arguments); } as never;
  window.gtag("js", new Date());
  window.gtag("config", measurementId);
};

const injectGtm = (gtmId: string) => {
  if (!once("vac-gtm")) return;
  window.dataLayer = window.dataLayer || [];
  window.dataLayer.push({ "gtm.start": Date.now(), event: "gtm.js" });
  const s = document.createElement("script");
  s.id = "vac-gtm";
  s.async = true;
  s.src = `https://www.googletagmanager.com/gtm.js?id=${encodeURIComponent(gtmId)}`;
  document.head.appendChild(s);
};

const injectMetaPixel = (pixelId: string) => {
  if (!once("vac-fbq")) return;
  const marker = document.createElement("meta");
  marker.id = "vac-fbq";
  document.head.appendChild(marker);
  // Standard Meta base code, minus the IIFE wrapper.
  const f = window as Window;
  if (!f.fbq) {
    const n: Window["fbq"] = function (...args: unknown[]) {
      (n as { callMethod?: (...a: unknown[]) => void }).callMethod
        ? (n as unknown as { callMethod: (...a: unknown[]) => void }).callMethod(...args)
        : n!.queue!.push(args);
    } as never;
    n!.queue = [];
    n!.loaded = true;
    f.fbq = n;
    f._fbq = n;
    const s = document.createElement("script");
    s.async = true;
    s.src = "https://connect.facebook.net/en_US/fbevents.js";
    document.head.appendChild(s);
  }
  f.fbq!("init", pixelId);
  f.fbq!("track", "PageView");
};

export interface LeadCapturedDetail {
  audienceId?: string;
  sourceType?: string;
  sourceId?: string;
  /** The saved lead's id, when the submit endpoint returned one. */
  leadId?: string;
  /** Deduplication id for this lead's browser + server events (set by emitLeadCaptured). */
  eventId?: string;
  /**
   * What the visitor typed, for Meta advanced matching. Never put on the
   * window event (any script on the page can read that) and never sent to GA4
   * or the dataLayer: only to the site's own Pixel, and only when the site
   * turned advanced matching on.
   */
  contact?: LeadContact;
}

export interface LeadContact {
  email?: string;
  phone?: string;
  fullName?: string;
  city?: string;
}

/**
 * Meta's advanced-matching keys from a form's values, normalised the way Meta
 * expects before it hashes them: e-mail trimmed and lower-case, phone digits
 * only (with whatever country code the form stored), first name and city
 * lower-case, city without spaces or punctuation. Empty when nothing usable.
 */
export const metaUserData = (contact?: LeadContact): Record<string, string> | undefined => {
  if (!contact) return undefined;
  const out: Record<string, string> = {};
  const em = (contact.email || "").trim().toLowerCase();
  if (/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(em)) out.em = em;
  const ph = (contact.phone || "").replace(/\D/g, "");
  if (ph.length >= 7) out.ph = ph;
  const fn = (contact.fullName || "").trim().split(/\s+/)[0]?.toLowerCase() || "";
  if (fn) out.fn = fn;
  const ct = (contact.city || "").toLowerCase().replace(/[^\p{L}\p{N}]/gu, "");
  if (ct) out.ct = ct;
  return Object.keys(out).length ? out : undefined;
};

/** Contacts waiting for their Lead event, by event id (kept off the window event). */
const pendingContacts = new Map<string, LeadContact>();

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

/**
 * The lead id in a submit endpoint's 200 body. The body is the saved lead's id
 * (a UUID: new lead, or the person's existing lead on a repeat) or a sentence —
 * "already submitted", an error, or the institute's own duplicate-rejection
 * text, which may be a single word. Only a UUID counts, so no shared text ever
 * becomes one event id for many visitors.
 */
export const leadIdFromResponse = (body: unknown): string | undefined => {
  if (typeof body !== "string") return undefined;
  const id = body.trim().replace(/^"(.*)"$/, "$1");
  return UUID.test(id) ? id : undefined;
};

const randomEventId = (): string => {
  try {
    if (typeof crypto !== "undefined" && typeof crypto.randomUUID === "function") return crypto.randomUUID();
  } catch {
    /* fall through */
  }
  return `lead-${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 10)}`;
};

/** Fired by every capture surface after a successful submission. */
export const emitLeadCaptured = (detail: LeadCapturedDetail) => {
  try {
    const { contact, ...rest } = detail;
    const eventId = rest.eventId || rest.leadId || randomEventId();
    if (contact) pendingContacts.set(eventId, contact);
    window.dispatchEvent(new CustomEvent("vacademy:lead-captured", { detail: { ...rest, eventId } }));
    // Listeners run during dispatchEvent; nothing is kept after it.
    pendingContacts.delete(eventId);
  } catch {
    /* never let telemetry break a submission */
  }
};

export const useCatalogueTracking = (tracking?: TrackingSettings | null) => {
  const ga4 = tracking?.ga4MeasurementId?.trim();
  const pixel = tracking?.metaPixelId?.trim();
  const gtm = tracking?.gtmId?.trim();
  const advancedMatching = tracking?.metaAdvancedMatching === true;

  useEffect(() => {
    if (isEditorPreview()) return;
    if (ga4) injectGa4(ga4);
    if (gtm) injectGtm(gtm);
    if (pixel) injectMetaPixel(pixel);
  }, [ga4, pixel, gtm]);

  useEffect(() => {
    if (!ga4 && !pixel && !gtm) return;
    const onLead = (e: Event) => {
      // emitLeadCaptured never puts the contact on the event, so spreading d below is safe.
      const d = (e as CustomEvent<LeadCapturedDetail>).detail || {};
      // Read, not taken: every tracking hook on the page sees it; emitLeadCaptured clears it.
      const contact = d.eventId ? pendingContacts.get(d.eventId) : undefined;
      try {
        window.gtag?.("event", "generate_lead", {
          source_type: d.sourceType,
          source_id: d.sourceId,
          audience_id: d.audienceId,
        });
        // Advanced matching: re-init the site's Pixel with what the visitor
        // typed right before the Lead, so Meta can match the lead to a person.
        // Its own try: a bad value here must never cost the Lead event below.
        try {
          const userData = pixel && advancedMatching ? metaUserData(contact) : undefined;
          if (userData) window.fbq?.("init", pixel, userData);
        } catch {
          /* send the Lead without matching data */
        }
        // eventID lets Meta merge this with the same lead sent from a server.
        window.fbq?.("track", "Lead", { content_name: d.sourceId }, d.eventId ? { eventID: d.eventId } : undefined);
        window.dataLayer?.push({ event: "lead_submitted", ...d, lead_id: d.leadId, event_id: d.eventId });
      } catch {
        /* telemetry only */
      }
    };
    window.addEventListener("vacademy:lead-captured", onLead);
    return () => window.removeEventListener("vacademy:lead-captured", onLead);
  }, [ga4, pixel, gtm, advancedMatching]);
};

/**
 * First-touch UTM capture.
 *
 * Re-exported from `@/lib/utm-attribution` rather than reimplemented: this file
 * used to own its own copy of the store, so a UTM captured on a catalogue page
 * was invisible to every other capture surface (and vice versa). One store, one
 * key — see the header comment there.
 */
export { captureUtmOnce, getStoredUtm };

/* ─── First-party page analytics ─────────────────────────────────────────
 * GA4 and Pixel above are the institute's OWN tools; most never connect one,
 * and even when they do the data lives somewhere we cannot join to the leads
 * in our database. This beacon is the first-party half: it lets the admin
 * dashboard answer "how many arrived, from where, and how many converted"
 * without any setup.
 *
 * Deliberately minimal on the wire — no identifiers are sent. The visitor
 * hash is derived server-side from IP + user-agent against a daily-rotating
 * salt, so this call carries nothing that identifies a person. */

const SESSION_KEY = "vacademy_cat_sid";

/** Per browsing session, not per person: cleared when the tab closes. */
const sessionId = (): string => {
  try {
    let id = sessionStorage.getItem(SESSION_KEY);
    if (!id) {
      id =
        typeof crypto !== "undefined" && "randomUUID" in crypto
          ? crypto.randomUUID()
          : `${Date.now()}-${Math.random().toString(36).slice(2)}`;
      sessionStorage.setItem(SESSION_KEY, id);
    }
    return id;
  } catch {
    return ""; // private mode — the view still counts, the session does not
  }
};

const deviceClass = (): string => {
  try {
    return window.matchMedia("(max-width: 767px)").matches
      ? "mobile"
      : window.matchMedia("(max-width: 1024px)").matches
        ? "tablet"
        : "desktop";
  } catch {
    return "desktop";
  }
};

export interface CatalogueEventInput {
  instituteId: string;
  catalogueId?: string;
  /** '' for the site root, otherwise the page's route slug. */
  pageRoute?: string;
  /** COURSE_VIEW / PREVIEW: a course page with free lessons, and a free lesson opened. */
  eventType?: "VIEW" | "CTA" | "LEAD" | "COURSE_VIEW" | "PREVIEW";
  /** What the event is about (the course, for COURSE_VIEW and PREVIEW), and its name. */
  entityId?: string;
  entityName?: string;
}

/**
 * Send one analytics event. Uses sendBeacon so it survives the page being
 * navigated away from — a plain fetch is cancelled on unload, which loses
 * exactly the bounce views that matter most. Falls back to keepalive fetch.
 */
export const sendCatalogueEvent = (input: CatalogueEventInput): void => {
  try {
    if (!input?.instituteId || isEditorPreview()) return;
    const utm = getStoredUtm();
    const body = JSON.stringify({
      instituteId: input.instituteId,
      catalogueId: input.catalogueId,
      pageRoute: input.pageRoute ?? "",
      eventType: input.eventType ?? "VIEW",
      entityId: input.entityId,
      entityName: input.entityName,
      sessionId: sessionId(),
      referrer: document.referrer || undefined,
      utmSource: utm.utm_source,
      utmMedium: utm.utm_medium,
      utmCampaign: utm.utm_campaign,
      device: deviceClass(),
    });
    const url = `${BASE_URL}/admin-core-service/open/v1/catalogue-analytics/event`;
    // text/plain, NOT application/json: a JSON beacon needs a CORS preflight
    // (sendBeacon always sends cookies) that the backend wildcard origin
    // fails, so the browser dropped every event. See public-tracking.ts.
    if (navigator.sendBeacon) {
      navigator.sendBeacon(url, new Blob([body], { type: "text/plain" }));
      return;
    }
    void fetch(url, {
      method: "POST",
      headers: { "Content-Type": "text/plain" },
      body,
      keepalive: true,
    });
  } catch {
    /* analytics must never break a page */
  }
};

/** Record one page view. Re-fires when the route changes (SPA navigation). */
export const useCataloguePageView = (input: CatalogueEventInput | null): void => {
  const instituteId = input?.instituteId;
  const catalogueId = input?.catalogueId;
  const pageRoute = input?.pageRoute ?? "";
  useEffect(() => {
    if (!instituteId) return;
    sendCatalogueEvent({ instituteId, catalogueId, pageRoute, eventType: "VIEW" });
  }, [instituteId, catalogueId, pageRoute]);
};
