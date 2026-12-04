import { Capacitor } from "@capacitor/core";
import { BASE_URL } from "@/constants/urls";
import { getSessionUtm } from "@/lib/utm-attribution";

/**
 * Analytics for the public, unauthenticated pages: enrolment invite links,
 * audience (lead) forms, product pages and invoice payment.
 *
 * TWO AUDIENCES, ONE EVENT STREAM. Every event goes to:
 *   1. Vacademy's own GA4 property (VITE_GA4_MEASUREMENT_ID): the platform
 *      view across every institute, always on. Each event carries
 *      institute_id / page_type / entity_id, so one institute or one page is
 *      a filter in that property, not a separate setup.
 *   2. The institute's own tools, when it connected them in Settings
 *      (GTM_SETTING): a GA4 property, a Meta Pixel and/or a GTM container.
 *      Those are theirs, for their own reports and ad optimisation; they only
 *      ever see their own pages.
 * gtag sends one event to every GA4 id configured on the page, so (1) and
 * (2) never need to be added together and never mix.
 *
 * Standard names (view_item, begin_checkout, purchase, generate_lead and the
 * Meta equivalents) are used so both consoles fill their built-in reports and
 * an institute can mark them as ad conversions without any mapping.
 *
 * Nothing that identifies a person is sent: no name, email or phone.
 * Never throws; analytics must not break a page.
 */

export type PublicPageType =
  | "invite"
  | "product_page"
  | "audience_form"
  | "invoice_payment"
  | "payment_result";

export interface PublicTrackingContext {
  instituteId: string;
  pageType: PublicPageType;
  /** Invite code, product page code, audience id, invoice id or order id. */
  entityId?: string;
  /** Human-readable name of the thing on the page (course, campaign). */
  entityName?: string;
}

interface InstituteTrackingIds {
  gtmContainerId?: string;
  ga4MeasurementId?: string;
  metaPixelId?: string;
}

type Params = Record<string, unknown>;

interface TrackingWindow {
  dataLayer?: unknown[];
  gtag?: (...args: unknown[]) => void;
  fbq?: ((...args: unknown[]) => void) & { queue?: unknown[]; loaded?: boolean; callMethod?: (...a: unknown[]) => void };
  _fbq?: unknown;
}

const win = (): TrackingWindow => window as unknown as TrackingWindow;

const PLATFORM_GA4 = String(import.meta.env.VITE_GA4_MEASUREMENT_ID ?? "").trim();
const GA4_FORMAT = /^G-[A-Z0-9]+$/;
const GTM_FORMAT = /^GTM-[A-Z0-9]+$/;
const PIXEL_FORMAT = /^[0-9]{6,20}$/;

/** How long events wait for the institute's ids before going out without them. */
const IDS_WAIT_MS = 2500;

/**
 * Off for the page editor's preview (an admin looking at a draft) and for the
 * native iOS app: Apple treats cross-site analytics without an ATT prompt as
 * tracking (Guideline 5.1.2), the same reason lib/analytics.ts stays off there.
 */
const isDisabled = (): boolean => {
  try {
    if (typeof window === "undefined") return true;
    if (new URLSearchParams(window.location.search).get("preview") === "true") return true;
    return Capacitor.getPlatform() === "ios";
  } catch {
    return true;
  }
};

/* ── loaders ───────────────────────────────────────────────────────────── */

const configuredGa4 = new Set<string>();
const pixelInitialised = new Set<string>();

const ensureGtag = (firstId: string): void => {
  const w = win();
  w.dataLayer = w.dataLayer || [];
  if (!w.gtag) {
    // gtag must push `arguments` (an Arguments object), not a spread array:
    // GA's snippet contract.
    w.gtag = function gtag() {
      // eslint-disable-next-line prefer-rest-params
      w.dataLayer!.push(arguments);
    } as (...args: unknown[]) => void;
    w.gtag("js", new Date());
  }
  if (!document.querySelector('script[src*="googletagmanager.com/gtag/js"]')) {
    const s = document.createElement("script");
    s.async = true;
    s.src = `https://www.googletagmanager.com/gtag/js?id=${encodeURIComponent(firstId)}`;
    document.head.appendChild(s);
  }
};

const configureGa4 = (id: string | undefined, pageParams: Params = {}): void => {
  if (!id || !GA4_FORMAT.test(id) || configuredGa4.has(id)) return;
  ensureGtag(id);
  configuredGa4.add(id);
  // SameSite=None lets the audience form keep its GA cookie inside the iframe
  // it is embedded in on institutes' own websites. The automatic page_view
  // carries neither gtag("set") nor config custom params, so it is replaced by
  // an explicit one that does (institute_id etc. on every page view).
  const w = win();
  w.gtag!("config", id, { cookie_flags: "SameSite=None;Secure", send_page_view: false });
  w.gtag!("event", "page_view", { ...pageParams, send_to: id });
};

const injectGtm = (id: string | undefined): void => {
  if (!id || !GTM_FORMAT.test(id)) return;
  // A page that loads its own container first (product page override, invite
  // response) wins; one container per page.
  if (document.getElementById("gtm-script") || document.getElementById("vac-gtm")) return;
  const w = win();
  w.dataLayer = w.dataLayer || [];
  w.dataLayer.push({ "gtm.start": Date.now(), event: "gtm.js" });
  const s = document.createElement("script");
  s.id = "gtm-script";
  s.async = true;
  s.src = `https://www.googletagmanager.com/gtm.js?id=${encodeURIComponent(id)}`;
  document.head.appendChild(s);
};

const initPixel = (id: string | undefined): void => {
  if (!id || !PIXEL_FORMAT.test(id) || pixelInitialised.has(id)) return;
  const w = win();
  if (!w.fbq) {
    // Standard Meta base code, minus the IIFE wrapper.
    const n = function (...args: unknown[]) {
      if (n.callMethod) n.callMethod(...args);
      else n.queue!.push(args);
    } as NonNullable<TrackingWindow["fbq"]>;
    n.queue = [];
    n.loaded = true;
    w.fbq = n;
    w._fbq = n;
    const s = document.createElement("script");
    s.async = true;
    s.src = "https://connect.facebook.net/en_US/fbevents.js";
    document.head.appendChild(s);
  }
  pixelInitialised.add(id);
  w.fbq!("init", id);
  w.fbq!("track", "PageView");
};

/* ── institute ids ─────────────────────────────────────────────────────── */

const idsByInstitute = new Map<string, Promise<InstituteTrackingIds>>();

const fetchInstituteIds = (instituteId: string): Promise<InstituteTrackingIds> => {
  const cached = idsByInstitute.get(instituteId);
  if (cached) return cached;
  const request: Promise<InstituteTrackingIds> = fetch(
    `${BASE_URL}/admin-core-service/open/institute/setting/v1/public-tracking?instituteId=${encodeURIComponent(instituteId)}`
  )
    .then((r): Promise<InstituteTrackingIds> | InstituteTrackingIds =>
      r.ok ? (r.json() as Promise<InstituteTrackingIds>) : {}
    )
    .catch((): InstituteTrackingIds => ({}));
  idsByInstitute.set(instituteId, request);
  return request;
};

/* ── first-party beacon ────────────────────────────────────────────────── */

/**
 * The institute's dashboard reads our own copy of these events (the
 * catalogue_page_event table), which needs no GA4 or Pixel setup and can be
 * joined to leads and payments. Same endpoint, session key and no-PII rules
 * as the catalogue sites' beacon ($tagName/-utils/catalogue-tracking.ts): the
 * visitor hash is derived server-side, nothing identifying is sent.
 */
const FIRST_PARTY_EVENTS: Record<string, string> = {
  form_start: "FORM_START",
  generate_lead: "LEAD",
  begin_checkout: "CHECKOUT",
  purchase: "PURCHASE",
  sign_up: "SIGNUP",
  payment_failed: "PAYMENT_FAILED",
};

/** Shared with the catalogue beacon so a site → product page visit is one session. */
const SESSION_KEY = "vacademy_cat_sid";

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
    return "";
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

const sendFirstParty = (eventType: string, amount?: number, currency?: string): void => {
  try {
    if (!context) return;
    const utm = getSessionUtm();
    // On the payment pages the referrer is the gateway (or our own checkout),
    // which would bury the real source; the session UTM still carries it.
    const paymentPage = context.pageType === "invoice_payment" || context.pageType === "payment_result";
    const body = JSON.stringify({
      instituteId: context.instituteId,
      pageType: context.pageType,
      entityId: context.entityId,
      entityName: context.entityName,
      eventType,
      sessionId: sessionId(),
      referrer: paymentPage ? undefined : document.referrer || undefined,
      utmSource: utm.utm_source,
      utmMedium: utm.utm_medium,
      utmCampaign: utm.utm_campaign,
      device: deviceClass(),
      ...(amount !== undefined ? { amount } : {}),
      ...(currency ? { currency } : {}),
    });
    const url = `${BASE_URL}/admin-core-service/open/v1/catalogue-analytics/event`;
    // sendBeacon survives the page being left (a purchase right before the
    // redirect, a bounce); keepalive fetch where it is missing.
    // text/plain, NOT application/json: sendBeacon always sends cookies, and a
    // JSON body makes the cross-origin request need a CORS preflight, which the
    // backend wildcard origin fails, so the browser dropped every event.
    // text/plain needs no preflight; the server parses the JSON either way.
    if (navigator.sendBeacon) {
      navigator.sendBeacon(url, new Blob([body], { type: "text/plain" }));
      return;
    }
    void fetch(url, { method: "POST", headers: { "Content-Type": "text/plain" }, body, keepalive: true });
  } catch {
    /* analytics must never break a page */
  }
};

/* ── context + queue ───────────────────────────────────────────────────── */

let context: PublicTrackingContext | null = null;
/**
 * Resolves once the institute's own tools are configured (or after
 * IDS_WAIT_MS). Events chain on it so the page's first event (view_item) also
 * reaches the institute's GA4, which is configured only after a network read.
 */
let ready: Promise<void> = Promise.resolve();

const contextParams = (): Params => {
  if (!context) return {};
  return {
    institute_id: context.instituteId,
    page_type: context.pageType,
    ...(context.entityId ? { entity_id: context.entityId } : {}),
  };
};

/**
 * Start tracking for a public page. Safe to call more than once (re-renders,
 * StrictMode); a change of page or institute re-applies the context.
 */
export const initPublicTracking = (ctx: PublicTrackingContext): void => {
  try {
    if (isDisabled() || !ctx?.instituteId) return;
    const same =
      context &&
      context.instituteId === ctx.instituteId &&
      context.pageType === ctx.pageType &&
      context.entityId === ctx.entityId;
    context = ctx;
    if (same) return;

    // One first-party view per page. The payment-result page is the end of a
    // checkout that was already viewed, so it is not a visit of its own.
    if (ctx.pageType !== "payment_result") sendFirstParty("VIEW");

    // Campaign of this visit, passed explicitly: the router strips utm_* off
    // the address bar before gtag.js has loaded to read them itself.
    const utm = getSessionUtm();
    const campaign: Params = {
      ...(utm.utm_source ? { campaign_source: utm.utm_source } : {}),
      ...(utm.utm_medium ? { campaign_medium: utm.utm_medium } : {}),
      ...(utm.utm_campaign ? { campaign_name: utm.utm_campaign } : {}),
      ...(utm.utm_content ? { campaign_content: utm.utm_content } : {}),
      ...(utm.utm_term ? { campaign_term: utm.utm_term } : {}),
    };

    if (PLATFORM_GA4) ensureGtag(PLATFORM_GA4);
    win().gtag?.("set", { ...contextParams(), ...campaign });
    configureGa4(PLATFORM_GA4, { ...contextParams(), ...campaign });

    const instituteReady = fetchInstituteIds(ctx.instituteId).then((ids) => {
      try {
        if (ids.ga4MeasurementId) {
          ensureGtag(ids.ga4MeasurementId);
          win().gtag?.("set", { ...contextParams(), ...campaign });
        }
        configureGa4(ids.ga4MeasurementId, { ...contextParams(), ...campaign });
        initPixel(ids.metaPixelId);
        injectGtm(ids.gtmContainerId);
      } catch {
        /* telemetry only */
      }
    });
    const timeout = new Promise<void>((resolve) => setTimeout(resolve, IDS_WAIT_MS));
    ready = Promise.race([instituteReady, timeout]);
  } catch {
    /* analytics must never break a page */
  }
};

export interface PublicEvent {
  /** GA4 event name; a standard one where one fits. */
  name: string;
  params?: Params;
  /** The Meta Pixel standard event, when there is one. */
  meta?: { name: string; params?: Params; eventId?: string };
}

/** Send one event to every configured GA4 property and to the institute's Pixel. */
export const trackPublic = (event: PublicEvent): void => {
  if (isDisabled() || !context) return;
  const params = { ...contextParams(), ...(event.params ?? {}) };
  // Our own copy goes out now, not after the institute ids: it needs none,
  // and a purchase is often followed straight away by a redirect.
  const firstParty = FIRST_PARTY_EVENTS[event.name];
  if (firstParty) {
    sendFirstParty(
      firstParty,
      toNumber(params.value),
      typeof params.currency === "string" ? params.currency : undefined
    );
  }
  void ready.then(() => {
    try {
      const w = win();
      // send_to keeps these out of the app's own Firebase Analytics, which
      // shares the same gtag and would otherwise get every event too.
      if (configuredGa4.size > 0) {
        w.gtag?.("event", event.name, { ...params, send_to: [...configuredGa4] });
      }
      if (event.meta && w.fbq) {
        const metaParams = event.meta.params ?? {};
        if (event.meta.eventId) w.fbq("track", event.meta.name, metaParams, { eventID: event.meta.eventId });
        else w.fbq("track", event.meta.name, metaParams);
      }
    } catch {
      /* telemetry only */
    }
  });
};

/* ── standard events ───────────────────────────────────────────────────── */

const toNumber = (v: unknown): number | undefined => {
  const n = typeof v === "string" ? Number(v) : v;
  return typeof n === "number" && Number.isFinite(n) ? Math.round(n * 100) / 100 : undefined;
};

const money = (value: unknown, currency: unknown): Params => {
  const v = toNumber(value);
  if (v === undefined) return {};
  const c = typeof currency === "string" && currency.trim() ? currency.trim().toUpperCase() : undefined;
  return c ? { value: v, currency: c } : { value: v };
};

const item = (name?: unknown): Params[] => [
  {
    item_id: context?.entityId || context?.pageType || "item",
    item_name: (typeof name === "string" && name) || context?.entityName || context?.entityId || "",
    item_category: context?.pageType,
  },
];

const metaContent = (name?: unknown, sums: Params = {}): Params => ({
  content_ids: [context?.entityId || ""],
  content_name: (typeof name === "string" && name) || context?.entityName || "",
  content_type: "product",
  ...sums,
});

/** The page was opened and its content (course, plans, form) is on screen. */
export const trackItemViewed = (name?: string, value?: number, currency?: string): void => {
  const sums = money(value, currency);
  trackPublic({
    name: "view_item",
    params: { ...sums, items: item(name) },
    meta: { name: "ViewContent", params: metaContent(name, sums) },
  });
};

/** A lead form was submitted (audience form, or the invite registration step). */
export const trackLead = (name?: string): void => {
  trackPublic({
    name: "generate_lead",
    params: { lead_source: context?.pageType, ...(name ? { form_name: name } : {}) },
    meta: { name: "Lead", params: { content_name: name || context?.entityName || "", content_category: context?.pageType } },
  });
};

export const trackCheckoutStarted = (value?: number, currency?: string, extra: Params = {}): void => {
  const sums = money(value, currency);
  trackPublic({
    name: "begin_checkout",
    params: { ...sums, ...extra, items: item() },
    meta: { name: "InitiateCheckout", params: metaContent(undefined, sums) },
  });
};

/**
 * A paid order completed. `transactionId` (when known) lets GA4 drop a repeat
 * and lets Meta match a later server-side copy of the same purchase.
 */
export const trackPurchase = (opts: { value?: number; currency?: string; transactionId?: string; extra?: Params }): void => {
  const sums = money(opts.value, opts.currency);
  trackPublic({
    name: "purchase",
    params: {
      ...(opts.transactionId ? { transaction_id: opts.transactionId } : {}),
      ...sums,
      ...(opts.extra ?? {}),
      items: item(),
    },
    meta: { name: "Purchase", params: metaContent(undefined, sums), eventId: opts.transactionId },
  });
};

/** A free enrolment completed: a conversion, but not revenue. */
export const trackFreeSignup = (): void => {
  trackPublic({
    name: "sign_up",
    params: { method: context?.pageType },
    meta: { name: "CompleteRegistration", params: { content_name: context?.entityName || "", status: true } },
  });
};

export const trackPaymentFailed = (reason?: string, extra: Params = {}): void => {
  trackPublic({
    name: "payment_failed",
    params: { ...extra, ...(reason ? { error_message: reason.slice(0, 100) } : {}) },
  });
};

/* ── existing funnel events → standard events ──────────────────────────── */

/**
 * The invite and product-page funnels push their own event names to the
 * dataLayer (enrollment_page_view, payment_initiated, ...), which institutes
 * may already have GTM triggers on, so those pushes stay as they are. This
 * forwards each one under its standard name to GA4 and the Pixel as well.
 */
export const forwardFunnelEvent = (legacyName: string, d: Params): void => {
  const courseName = d.enrollment_course_name;
  const value = d.enrollment_amount ?? d.plan_amount ?? d.total_amount;
  const currency = d.enrollment_currency ?? d.plan_currency ?? d.currency;
  const sums = money(value, currency);
  switch (legacyName) {
    case "enrollment_page_view":
    case "product_page_view":
      return trackItemViewed(typeof courseName === "string" ? courseName : undefined);
    case "registration_completed":
      return trackLead(typeof courseName === "string" ? courseName : undefined);
    case "payment_plan_selected":
      return trackPublic({
        name: "add_to_cart",
        params: { ...sums, plan_name: d.plan_name, items: item(courseName) },
        meta: { name: "AddToCart", params: metaContent(courseName, sums) },
      });
    case "review_step_viewed":
    case "product_page_cart_viewed":
      return trackPublic({ name: "view_cart", params: { ...sums, items: item(courseName) } });
    case "product_page_course_selection_changed":
      return trackPublic({ name: "course_selection_changed", params: { selected_count: d.selected_count, ...sums } });
    case "product_page_coupon_applied":
      return trackPublic({ name: "coupon_applied", params: { coupon: d.coupon_code, discount: toNumber(d.discount_amount) } });
    case "product_page_tnc_accepted":
      return trackPublic({ name: "tnc_accepted" });
    case "payment_initiated":
    case "product_page_payment_initiated":
      return trackCheckoutStarted(toNumber(value), typeof currency === "string" ? currency : undefined, {
        payment_vendor: d.payment_vendor ?? d.vendor,
        ...(d.course_count !== undefined ? { course_count: d.course_count } : {}),
      });
    case "enrollment_success":
    case "product_page_enrollment_success": {
      const amount = toNumber(value);
      if (amount && amount > 0) {
        // Recorded to be paid later (offline): enrolled, but not revenue yet.
        if (d.payment_confirmed === false) {
          return trackPublic({ name: "enrollment_payment_pending", params: { ...sums } });
        }
        return trackPurchase({
          value: amount,
          currency: typeof currency === "string" ? currency : undefined,
          transactionId: typeof d.transaction_id === "string" ? d.transaction_id : undefined,
          extra: d.course_count !== undefined ? { course_count: d.course_count } : {},
        });
      }
      return trackFreeSignup();
    }
    case "payment_failed":
    case "product_page_payment_failed":
      return trackPaymentFailed(typeof d.error_message === "string" ? d.error_message : undefined, {
        payment_vendor: d.payment_vendor ?? d.vendor,
      });
    default:
      return trackPublic({ name: legacyName, params: d });
  }
};
