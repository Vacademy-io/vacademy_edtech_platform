import React, { useEffect, useRef, useState } from "react";
import { useTranslation } from "react-i18next";
import { useStore } from "zustand";
import { cn } from "@/lib/utils";
import { AssistantAvatar, SiteAssistantPanel, type SiteAssistantDisplay } from "./SiteAssistantPanel";
import type { LauncherSide } from "./settings";
import type { SiteAssistantCard } from "./types";
import { useSiteAssistantUi } from "./context";
import "./site-assistant.css";

interface Props {
  display: SiteAssistantDisplay;
  side: LauncherSide;
  variant: "hosted" | "embed";
  /** Hosted: bottom offset classes from launcherStack(). */
  launcherOffsetClassName?: string;
  /** Hosted: stack level, read by site-assistant.css for the checkout-bar lift. */
  stackLevel?: 0 | 1;
  /** Embed: the loader made the frame full-screen (phone width). */
  fullscreen?: boolean;
  fallbackContact?: Extract<SiteAssistantCard, { type: "contact_info" }> | null;
  /** Inline CSS custom properties (the assistant's accent colour ramp). */
  themeVars?: Record<string, string>;
}

const MOBILE_QUERY = "(max-width: 767px)";

/**
 * Launcher bubble + chat panel. Hosted: fixed to the page corner, a
 * full-screen sheet on phones. Embed: fills the iframe the loader sized
 * (launcher-sized when closed, panel-sized or full-screen when open).
 */
export const SiteAssistantWidget: React.FC<Props> = ({
  display,
  side,
  variant,
  launcherOffsetClassName,
  stackLevel = 0,
  fullscreen = false,
  fallbackContact = null,
  themeVars,
}) => {
  const { t } = useTranslation("siteAssistant");
  const { controller } = useSiteAssistantUi();
  const open = useStore(controller.store, (s) => s.open);
  const launcherRef = useRef<HTMLButtonElement>(null);
  const wasOpen = useRef(open);
  // Same look as the embed loader's bubble: the picture alone, no accent disc behind it.
  const [pictureShown, setPictureShown] = useState(false);

  // Return focus to the launcher when the panel closes.
  useEffect(() => {
    if (wasOpen.current && !open) launcherRef.current?.focus();
    wasOpen.current = open;
  }, [open]);

  // The session is created lazily, when the visitor first opens the chat.
  useEffect(() => {
    if (open) void controller.connect();
  }, [open, controller]);

  // Hosted phone sheet: the page behind must not scroll under it.
  useEffect(() => {
    if (variant !== "hosted" || !open) return;
    let mobile = false;
    try {
      mobile = window.matchMedia(MOBILE_QUERY).matches;
    } catch {
      mobile = false;
    }
    if (!mobile) return;
    const root = document.documentElement;
    root.classList.add("site-assistant-scroll-lock");
    return () => root.classList.remove("site-assistant-scroll-lock");
  }, [open, variant]);

  const close = () => controller.setOpen(false);
  const sideClass = side === "start" ? "start-4" : "end-4";

  const launcher = (
    <button
      ref={launcherRef}
      type="button"
      onClick={() => controller.setOpen(true)}
      aria-label={t("launcher.open", { name: display.name })}
      title={display.name}
      aria-haspopup="dialog"
      aria-expanded={false}
      className={cn(
        "group/sa-launcher flex size-14 items-center justify-center rounded-full text-primary-foreground shadow-lg transition duration-200 hover:scale-105 hover:shadow-xl focus-visible:scale-105 focus-visible:outline focus-visible:outline-2 focus-visible:outline-offset-4 focus-visible:outline-primary-500 active:scale-95",
        variant === "hosted"
          ? cn("site-assistant-launcher fixed z-catalogue-fixed", sideClass, launcherOffsetClassName)
          : cn("absolute bottom-3", side === "start" ? "start-3" : "end-3"),
      )}
      data-stack={stackLevel}
    >
      {/* The halo sits behind the face: the button paints nothing itself. */}
      <span aria-hidden="true" className="site-assistant-halo pointer-events-none absolute -inset-3 rounded-full bg-primary-100" />
      <span
        className={cn(
          "relative flex size-full rounded-full",
          // A white face in a tinted ring once the picture is up (no accent disc behind a transparent one).
          pictureShown && "border-2 border-primary-200 bg-white",
        )}
      >
        <AssistantAvatar url={display.avatarUrl} className="size-full" onPictureChange={setPictureShown} />
      </span>
      <span aria-hidden="true" className="pointer-events-none absolute end-0 top-0 size-3 rounded-full bg-danger-500 ring-2 ring-white" />
      {variant === "hosted" && (
        // The name on hover / keyboard focus (the embed frame is launcher-sized, so it has no room for it).
        <span
          aria-hidden="true"
          className={cn(
            "pointer-events-none absolute top-1/2 -translate-y-1/2 whitespace-nowrap rounded-full border border-palette-border-strong bg-catalogue-bg-elevated px-4 py-2 text-sm font-semibold text-palette-text opacity-0 shadow-lg transition duration-200 group-hover/sa-launcher:opacity-100 group-focus-visible/sa-launcher:opacity-100",
            side === "start" ? "start-full ms-4" : "end-full me-4",
          )}
        >
          {display.name}
        </span>
      )}
    </button>
  );

  const panelClass =
    variant === "hosted"
      ? cn(
          "fixed inset-0 z-60 md:inset-auto md:bottom-6 md:h-reg-600 md:max-h-screen-85 md:w-reg-380 md:rounded-catalogue-xl",
          side === "start" ? "md:start-4" : "md:end-4",
        )
      : fullscreen
        ? "absolute inset-0"
        : "absolute inset-2 rounded-catalogue-xl";

  return (
    // Dynamic: the assistant's accent colour (settings / session) as a primary ramp.
    <div className="site-assistant-root" data-variant={variant} style={themeVars}>
      {open ? <SiteAssistantPanel display={display} onClose={close} fallbackContact={fallbackContact} className={panelClass} /> : launcher}
    </div>
  );
};
