import { useEffect, useMemo, useRef, useState, type ReactNode } from "react";
import {
  renderHtmlPage,
  type HtmlAction,
} from "@/routes/$tagName/-utils/catalogue-html";
import {
  applySessionTokens,
  TEMPLATE_BASE_CSS,
} from "./session-template-tokens";

const SLOT_FORM = "registration-form";
const SLOT_COUNTDOWN = "countdown";

interface SessionTemplateViewProps {
  html: string;
  css: string;
  tokens: Record<string, string>;
  /** The live registration form (or the registered / payment card that replaces it). */
  form: ReactNode;
  countdown: ReactNode;
}

/**
 * Draws one designed page template for a live class.
 *
 * The markup runs through the same sanitiser as every pasted site page (no scripts, no forms, own-media images
 * only) inside a shadow root, so a template cannot restyle the app and the app cannot restyle a template. The
 * registration form and the countdown are NOT part of that markup: they are real app components rendered as
 * light-DOM children and shown through <slot>s placed where the template marks them. That keeps their styling,
 * validation, OTP and payment behaviour exactly as on the standard page.
 *
 * A template that forgot the form spot (a hand-pasted one) still gets the form, appended at the bottom — a page
 * nobody can register on is never acceptable.
 */
export default function SessionTemplateView({
  html,
  css,
  tokens,
  form,
  countdown,
}: SessionTemplateViewProps) {
  const hostRef = useRef<HTMLDivElement>(null);
  const [slots, setSlots] = useState<string[]>([]);
  const markup = useMemo(
    () => applySessionTokens(html, tokens),
    [html, tokens],
  );

  useEffect(() => {
    const host = hostRef.current;
    if (!host) return;
    const onAction = (action: HtmlAction) => {
      if (action.kind === "link") {
        window.open(action.href, "_blank", "noopener,noreferrer");
      }
      // 'scroll' is handled inside the shadow root; site routes, lead forms and enrolment do not exist here.
    };
    const teardown = renderHtmlPage(host, markup, `${TEMPLATE_BASE_CSS}\n${css}`, {
      onAction,
    });
    const root = host.shadowRoot;
    if (!root) return teardown;

    const found: string[] = [];
    for (const name of [SLOT_FORM, SLOT_COUNTDOWN]) {
      const spots = root.querySelectorAll(`[data-vacademy="${name}"]`);
      spots.forEach((spot, i) => {
        spot.replaceChildren();
        if (i > 0) return; // one live copy of each widget
        const slot = document.createElement("slot");
        slot.name = name;
        spot.appendChild(slot);
        found.push(name);
      });
    }
    if (!found.includes(SLOT_FORM)) {
      const fallback = document.createElement("div");
      fallback.setAttribute("style", "max-width:520px;margin:0 auto;padding:24px 16px 48px");
      const slot = document.createElement("slot");
      slot.name = SLOT_FORM;
      fallback.appendChild(slot);
      root.appendChild(fallback);
      found.push(SLOT_FORM);
    }
    setSlots(found);
    return () => {
      teardown();
      setSlots([]);
    };
  }, [markup, css]);

  return (
    <div ref={hostRef} className="block w-full" data-live-session-template="">
      {slots.includes(SLOT_COUNTDOWN) && (
        <div slot={SLOT_COUNTDOWN}>{countdown}</div>
      )}
      {slots.includes(SLOT_FORM) && <div slot={SLOT_FORM}>{form}</div>}
    </div>
  );
}
