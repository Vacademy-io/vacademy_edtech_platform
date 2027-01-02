import { Capacitor } from "@capacitor/core";
import { toast } from "sonner";
import i18n from "@/i18n";

/** The list API is snake_case. */
interface WithMeetingLink {
  link_type?: string | null;
  provider_meeting_id?: string | null;
  session_streaming_service_type?: string | null;
  meeting_link?: string | null;
  custom_meeting_link?: string | null;
}

/**
 * A Zoom class whose link the teacher pasted, rather than a meeting we created.
 * It has no provider_meeting_id and never will, so it must not wait for one. It
 * opens with the class like any other link, and straight away in the waiting-room
 * window: Zoom has its own waiting room.
 */
export function isPastedZoomLink(s: WithMeetingLink): boolean {
  const type = (s.link_type ?? "").toLowerCase();
  return (
    (type === "zoom" || type === "zoom_meeting") &&
    !s.provider_meeting_id &&
    s.session_streaming_service_type === "redirect" &&
    /^https?:\/\//i.test((s.custom_meeting_link || s.meeting_link || "").trim())
  );
}

/**
 * Opens a class link outside the app. Attendance is saved first, so by now the
 * browser may treat the new tab as a pop-up and block it; the learner then gets
 * a button to press instead of nothing happening.
 */
export async function openClassLink(
  url: string,
  openNative: (url: string) => void | Promise<void> = (u) => {
    window.open(u, "_blank", "noopener,noreferrer");
  }
): Promise<void> {
  const isApp =
    Capacitor.isNativePlatform() || !!(window as { electronAPI?: unknown }).electronAPI;
  if (isApp) {
    await openNative(url);
    return;
  }
  // "noopener" would make window.open return null even when the tab opened.
  const tab = window.open(url, "_blank");
  if (tab) {
    tab.opener = null;
    return;
  }
  await i18n.loadNamespaces("study");
  toast.info(i18n.t("liveClass.toast.linkBlocked", { ns: "study" }), {
    duration: Infinity,
    action: {
      label: i18n.t("liveClass.button.openClass", { ns: "study" }),
      onClick: () => window.open(url, "_blank", "noopener,noreferrer"),
    },
  });
}
