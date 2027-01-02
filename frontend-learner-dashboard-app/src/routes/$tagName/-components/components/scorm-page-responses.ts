import { useEffect, useRef, type RefObject } from "react";
import { BASE_URL } from "@/constants/urls";

/**
 * Saving a website visitor's answers to the SCORM package of a scormViewer
 * section, when the admin turned "Save visitors' answers" on for it
 * (props.saveResponses). Off by default: a section without it sends nothing.
 *
 * The player wrapper reports every SetValue / Commit / Terminate the package
 * makes (type "vacademy_scorm"). The page keeps the cmi.* values and sends them
 * to admin-core after each commit and when the visitor leaves, under one random
 * id per visit. Nothing identifies the visitor; the backend also checks that the
 * page really has this package with saving on.
 */
export const SCORM_PAGE_RESPONSE_SAVE_URL = `${BASE_URL}/admin-core-service/open/v1/scorm-page-response/save`;

/** Wait after a commit before sending, so a burst of commits is one request. */
export const SAVE_DELAY_MS = 1500;
/** keepalive requests (sent while the page closes) may carry at most 64 KB. */
const KEEPALIVE_MAX_BYTES = 60_000;
/** Resume state is large and means nothing outside the player. */
const SKIPPED_KEYS = new Set(["cmi.suspend_data"]);

export type ScormStore = Record<string, string>;

/** What a wrapper message asks the page to do. */
export type ScormMessageEffect = "changed" | "commit" | "finish" | null;

/** Applies one wrapper message to the store and says what it calls for. */
export function applyScormMessage(store: ScormStore, data: unknown): ScormMessageEffect {
  if (!data || typeof data !== "object") return null;
  const { type, action, key, value } = data as { type?: unknown; action?: unknown; key?: unknown; value?: unknown };
  if (type !== "vacademy_scorm" || typeof action !== "string") return null;
  switch (action) {
    case "SetValue":
    case "LMSSetValue": {
      if (typeof key !== "string" || !key.startsWith("cmi.") || SKIPPED_KEYS.has(key)) return null;
      const text = value == null ? "" : String(value);
      if (store[key] === text) return null;
      store[key] = text;
      return "changed";
    }
    case "Commit":
    case "LMSCommit":
      return "commit";
    case "Terminate":
    case "LMSFinish":
      return "finish";
    default:
      return null;
  }
}

const FINISHED = new Set(["completed", "passed", "failed"]);

/** Worth saving: at least one answer, or the package says it is done. */
export function hasAnswers(store: ScormStore): boolean {
  for (const key of Object.keys(store)) {
    if (/^cmi\.interactions\.\d+\./.test(key)) return true;
  }
  const status = store["cmi.completion_status"] ?? store["cmi.core.lesson_status"] ?? "";
  return FINISHED.has(status.toLowerCase());
}

/** Size of the text as sent (the keepalive limit counts bytes; Hindi is 3 bytes a letter). */
export function utf8Bytes(text: string): number {
  return new TextEncoder().encode(text).length;
}

/** A random UUID, also where crypto.randomUUID is missing (older Safari). */
export function newVisitId(): string {
  const c = globalThis.crypto;
  if (c && typeof c.randomUUID === "function") return c.randomUUID();
  const b = new Uint8Array(16);
  if (c && typeof c.getRandomValues === "function") c.getRandomValues(b);
  else for (let i = 0; i < 16; i++) b[i] = Math.floor(Math.random() * 256);
  b[6] = (b[6]! & 0x0f) | 0x40;
  b[8] = (b[8]! & 0x3f) | 0x80;
  const h = Array.from(b, (x) => x.toString(16).padStart(2, "0")).join("");
  return `${h.slice(0, 8)}-${h.slice(8, 12)}-${h.slice(12, 16)}-${h.slice(16, 20)}-${h.slice(20)}`;
}

interface Options {
  enabled: boolean;
  iframeRef: RefObject<HTMLIFrameElement | null>;
  instituteId?: string;
  catalogueTag?: string;
  /** The section's launchUrl exactly as stored in the page. */
  launchUrl?: string;
}

/** Listens to the package in the section's frame and saves the visitor's answers. */
export function useScormPageResponses({ enabled, iframeRef, instituteId, catalogueTag, launchUrl }: Options): void {
  const visitId = useRef<string>("");
  const store = useRef<ScormStore>({});
  const dirty = useRef(false);
  /** The server refused this visit for good (page not saving, bad request): stop sending. */
  const refused = useRef(false);
  const timer = useRef<ReturnType<typeof setTimeout> | null>(null);

  useEffect(() => {
    const url = (launchUrl ?? "").trim();
    if (!enabled || !instituteId || !catalogueTag || !url) return;
    if (!visitId.current) visitId.current = newVisitId();

    const send = (closing: boolean) => {
      if (timer.current) {
        clearTimeout(timer.current);
        timer.current = null;
      }
      if (refused.current || !dirty.current || !hasAnswers(store.current)) return;
      dirty.current = false;
      const body = JSON.stringify({
        visit_id: visitId.current,
        institute_id: instituteId,
        catalogue_tag: catalogueTag,
        launch_url: url,
        cmi: store.current,
      });
      fetch(SCORM_PAGE_RESPONSE_SAVE_URL, {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body,
        keepalive: closing && utf8Bytes(body) < KEEPALIVE_MAX_BYTES,
      })
        .then((res) => {
          if (res.ok) return;
          // Busy or failing: try again with the next commit. Any other 4xx will
          // not change by sending again.
          if (res.status === 429 || res.status === 408 || res.status >= 500) dirty.current = true;
          else refused.current = true;
        })
        .catch(() => {
          dirty.current = true;
        });
    };

    const onMessage = (event: MessageEvent) => {
      if (!event.source || event.source !== iframeRef.current?.contentWindow) return;
      const effect = applyScormMessage(store.current, event.data);
      if (effect === "changed") dirty.current = true;
      else if (effect === "commit") {
        if (timer.current) clearTimeout(timer.current);
        timer.current = setTimeout(() => send(false), SAVE_DELAY_MS);
      } else if (effect === "finish") send(false);
    };
    const onHide = () => send(true);
    const onVisibility = () => {
      if (document.visibilityState === "hidden") send(true);
    };

    window.addEventListener("message", onMessage);
    window.addEventListener("pagehide", onHide);
    document.addEventListener("visibilitychange", onVisibility);
    return () => {
      window.removeEventListener("message", onMessage);
      window.removeEventListener("pagehide", onHide);
      document.removeEventListener("visibilitychange", onVisibility);
      send(true);
    };
  }, [enabled, iframeRef, instituteId, catalogueTag, launchUrl]);
}
