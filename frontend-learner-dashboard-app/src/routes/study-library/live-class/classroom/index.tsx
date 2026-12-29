import { createFileRoute, useBlocker, useNavigate } from "@tanstack/react-router";
import { z } from "zod";
import { type ReactNode, useCallback, useEffect, useRef, useState } from "react";
import { useTranslation } from "react-i18next";
import { Capacitor } from "@capacitor/core";
import { App } from "@capacitor/app";
import { CircleNotch, MicrophoneSlash, SignOut, WarningCircle } from "@phosphor-icons/react";
import { MyButton } from "@/components/design-system/button";
import { registerBackGuard } from "@/lib/back-guard";
import {
  BBB_EXIT_MESSAGE,
  BBB_FRAME_ALLOW,
  BBB_PIP_HELLO,
  BBB_PIP_MESSAGE,
  BBB_PIP_REPLY,
  canHostClassInApp,
  takeClassroomJoin,
} from "@/lib/live-class/bbb-classroom";
import { fetchBbbJoin, openBbbExternally } from "@/lib/live-class/bbb-join";
import {
  VacademyLiveClass,
  enterNativeClass,
  enterNativePictureInPicture,
  exitNativeClass,
  nativePictureInPictureAvailable,
  prepareNativeClass,
} from "@/lib/live-class/native-live-class";
import {
  type DeviceProblem,
  type MediaDevice,
  blockedMediaDevices,
  detectBrowser,
  detectOs,
  probeMediaDevices,
  watchMediaPermissions,
} from "@/lib/live-class/media-preflight";

/**
 * In-app BBB class view (web, and the Android / iOS / desktop apps that carry
 * the native live-class support). The class runs in a full-screen frame under a
 * thin bar with "Leave". Learners get no "open in browser" option (owner
 * decision); picture-in-picture comes from the Vacademy PiP plugin inside the
 * class, or — on Android — from the app itself.
 *
 * No polling queries live here on purpose: one failed background refetch must
 * never replace a running class with an error card.
 */
export const Route = createFileRoute("/study-library/live-class/classroom/")({
  validateSearch: z.object({ scheduleId: z.string() }),
  component: ClassroomPage,
});

const LIST = "/study-library/live-class";

type State =
  | { kind: "loading" }
  | { kind: "ready"; url: string; title?: string }
  // The browser blocks the camera/mic for this site: show the fix first.
  | { kind: "blocked"; url: string; title?: string; devices: MediaDevice[] }
  // The site is allowed, but the camera/mic still does not open (computer
  // privacy setting, another app holding it, no device): show that fix first.
  | { kind: "device"; url: string; title?: string; problem: DeviceProblem }
  // Android / iOS app: the phone's permission for this app is off.
  | { kind: "app"; url: string; title?: string; devices: MediaDevice[] }
  | { kind: "error" };

function ClassroomPage() {
  const { scheduleId } = Route.useSearch();
  const navigate = useNavigate();
  const { t } = useTranslation("study");
  const [state, setState] = useState<State>({ kind: "loading" });
  const [frameLoaded, setFrameLoaded] = useState(false);
  const [inPip, setInPip] = useState(false);
  const frameRef = useRef<HTMLIFrameElement | null>(null);
  // Set before any navigation we start ourselves, so the blocker lets it through.
  const allowLeaveRef = useRef(false);

  const leaveTo = useCallback(
    (to: string) => {
      allowLeaveRef.current = true;
      navigate({ to: to as never });
    },
    [navigate]
  );

  // Every check before the class frame opens, in order. `skipChecks` = the
  // learner chose to join without camera and mic.
  const openWhenReady = useCallback(
    async (url: string, title: string | undefined, skipChecks = false) => {
      if (!skipChecks) {
        const blocked = await blockedMediaDevices();
        if (blocked.length > 0) {
          setState({ kind: "blocked", url, title, devices: blocked });
          return;
        }
        const problem = await probeMediaDevices();
        if (problem) {
          setState({ kind: "device", url, title, problem });
          return;
        }
      }
      const native = await prepareNativeClass();
      if (!skipChecks && native.checked && (!native.micOk || !native.camOk)) {
        const devices: MediaDevice[] = [];
        if (!native.camOk) devices.push("camera");
        if (!native.micOk) devices.push("microphone");
        setState({ kind: "app", url, title, devices });
        return;
      }
      setState({ kind: "ready", url, title });
    },
    []
  );

  // Get the join URL: handed over in memory by the join helper, or (after a
  // reload) fetched again. Native shells get mic/camera permission first, so
  // BBB's own requests inside the frame are already granted.
  const load = useCallback(async () => {
    setState({ kind: "loading" });
    let joinUrl: string | undefined;
    let title: string | undefined;
    const handed = takeClassroomJoin(scheduleId);
    if (handed) {
      joinUrl = handed.joinUrl;
      title = handed.title;
    } else {
      try {
        const res = await fetchBbbJoin(scheduleId);
        joinUrl = res.data?.joinUrl;
        if (joinUrl && !(res.data?.openMode === "IN_APP" && canHostClassInApp())) {
          // Not an in-app class (or this device can't host one): today's behaviour.
          await openBbbExternally(joinUrl);
          leaveTo(LIST);
          return;
        }
      } catch {
        joinUrl = undefined;
      }
    }
    if (!joinUrl) {
      setState({ kind: "error" });
      return;
    }
    await openWhenReady(joinUrl, title);
  }, [scheduleId, leaveTo, openWhenReady]);

  // Blocked or failing camera/mic: open the class as soon as the learner fixes
  // it, or when they choose to join without. The join URL is still the one fetched above.
  const continueToClass = useCallback(
    async (force: boolean) => {
      if (state.kind !== "blocked" && state.kind !== "device" && state.kind !== "app") return;
      await openWhenReady(state.url, state.title, force);
    },
    [state, openWhenReady]
  );

  useEffect(() => {
    if (state.kind !== "blocked") return;
    return watchMediaPermissions(() => void continueToClass(false));
  }, [state.kind, continueToClass]);

  useEffect(() => {
    void load();
  }, [load]);

  // Native class mode (screen on, audio when locked, auto-PiP) for as long as
  // the class is on screen.
  useEffect(() => {
    if (state.kind !== "ready") return;
    void enterNativeClass(state.title);
    return () => {
      void exitNativeClass();
    };
  }, [state]);

  // Android tells us when the app shrinks into its PiP window: show only the class.
  useEffect(() => {
    if (Capacitor.getPlatform() !== "android") return;
    let remove: (() => Promise<void>) | undefined;
    VacademyLiveClass.addListener("pictureInPictureChanged", (s) => setInPip(!!s?.active))
      .then((h) => {
        remove = h.remove;
      })
      .catch(() => undefined);
    return () => {
      void remove?.();
    };
  }, []);

  // Messages from inside the class frame:
  // - BBB's leave/ended page carries vxBbbExit=1; index.html there posts the exit;
  // - the Vacademy PiP plugin asks the app for PiP where the WebView can't do it.
  useEffect(() => {
    const onMessage = (event: MessageEvent) => {
      if (event.source !== frameRef.current?.contentWindow) return;
      const data = event.data as { type?: string; path?: string } | null;
      if (!data) return;
      if (data.type === BBB_PIP_HELLO) {
        // The PiP plugin asks whether the app can do PiP itself (Android only).
        (event.source as Window | null)?.postMessage(
          { type: BBB_PIP_REPLY, available: nativePictureInPictureAvailable() },
          "*"
        );
        return;
      }
      if (data.type === BBB_PIP_MESSAGE) {
        void enterNativePictureInPicture();
        return;
      }
      if (data.type !== BBB_EXIT_MESSAGE) return;
      const path =
        typeof data.path === "string" && data.path.startsWith(LIST) ? data.path : LIST;
      leaveTo(path);
    };
    window.addEventListener("message", onMessage);
    return () => window.removeEventListener("message", onMessage);
  }, [leaveTo]);

  const confirmLeave = useCallback(
    () => window.confirm(t("liveClass.classroom.leaveConfirm")),
    [t]
  );

  // Leaving by any in-app route (sidebar, browser back) asks first.
  useBlocker({
    shouldBlockFn: () => {
      if (allowLeaveRef.current || state.kind !== "ready") return false;
      return !confirmLeave();
    },
  });

  // Hardware back on Android: ask, then leave — never a silent history.back()
  // that would only step the class frame backwards.
  useEffect(
    () =>
      registerBackGuard(() => {
        if (confirmLeave()) leaveTo(LIST);
        return true;
      }),
    [confirmLeave, leaveTo]
  );

  // Closing or reloading the tab mid-class asks too.
  useEffect(() => {
    if (state.kind !== "ready") return;
    const onBeforeUnload = (e: BeforeUnloadEvent) => {
      if (allowLeaveRef.current) return;
      e.preventDefault();
    };
    window.addEventListener("beforeunload", onBeforeUnload);
    return () => window.removeEventListener("beforeunload", onBeforeUnload);
  }, [state.kind]);

  return (
    <div className="fixed inset-0 z-50 flex flex-col bg-neutral-900">
      {!inPip && (
        <div className="flex min-h-12 shrink-0 items-center gap-2 border-b border-neutral-700 bg-neutral-800 px-3 pt-safe">
          <p className="min-w-0 flex-1 truncate text-body font-semibold text-neutral-50">
            {state.kind === "ready" && state.title ? state.title : t("liveClass.classroom.title")}
          </p>
          <MyButton
            buttonType="primary"
            scale="small"
            layoutVariant="default"
            onClick={() => navigate({ to: LIST })}
          >
            <SignOut size={14} />
            {t("liveClass.classroom.leave")}
          </MyButton>
        </div>
      )}

      <div className="relative min-h-0 flex-1">
        {state.kind === "ready" && (
          <iframe
            ref={frameRef}
            src={state.url}
            title={state.title || t("liveClass.classroom.title")}
            allow={BBB_FRAME_ALLOW}
            allowFullScreen
            onLoad={() => setFrameLoaded(true)}
            className="size-full border-0 bg-neutral-900"
          />
        )}

        {(state.kind === "loading" || (state.kind === "ready" && !frameLoaded)) && (
          <div className="absolute inset-0 flex flex-col items-center justify-center gap-3 bg-neutral-900 p-6 text-center">
            <CircleNotch size={32} className="animate-spin text-primary-300" />
            <p className="text-body text-neutral-200">{t("liveClass.classroom.loading")}</p>
          </div>
        )}

        {state.kind === "blocked" && (
          <BlockedMediaPanel
            devices={state.devices}
            onRecheck={() => void continueToClass(false)}
            onJoinAnyway={() => void continueToClass(true)}
          />
        )}

        {state.kind === "device" && (
          <DeviceProblemPanel
            problem={state.problem}
            onRetry={() => void continueToClass(false)}
            onJoinAnyway={() => void continueToClass(true)}
          />
        )}

        {state.kind === "app" && (
          <AppPermissionPanel
            devices={state.devices}
            onRetry={() => void continueToClass(false)}
            onJoinAnyway={() => void continueToClass(true)}
          />
        )}

        {state.kind === "error" && (
          <div className="absolute inset-0 flex flex-col items-center justify-center gap-3 bg-neutral-900 p-6 text-center">
            <WarningCircle size={32} className="text-danger-400" />
            <p className="text-body text-neutral-200">{t("liveClass.classroom.error")}</p>
            <MyButton buttonType="primary" scale="medium" layoutVariant="default" onClick={() => void load()}>
              {t("liveClass.classroom.retry")}
            </MyButton>
          </div>
        )}
      </div>
    </div>
  );
}

/** Shown instead of the class while the browser blocks the camera or mic for this site. */
function BlockedMediaPanel({
  devices,
  onRecheck,
  onJoinAnyway,
}: {
  devices: MediaDevice[];
  onRecheck: () => void;
  onJoinAnyway: () => void;
}) {
  const { t } = useTranslation("study");
  const browser = detectBrowser();
  const titleKey =
    devices.length > 1
      ? "liveClass.classroom.blocked.title"
      : devices[0] === "camera"
        ? "liveClass.classroom.blocked.titleCamera"
        : "liveClass.classroom.blocked.titleMicrophone";
  const steps = t(`liveClass.classroom.blocked.steps.${browser === "firefox" ? "other" : browser}`, {
    returnObjects: true,
  });
  const stepList = Array.isArray(steps) ? (steps as string[]) : [];

  return (
    <ClassHelpCard
      title={t(titleKey)}
      body={t("liveClass.classroom.blocked.body")}
      steps={stepList}
      note={t("liveClass.classroom.blocked.auto")}
      primaryLabel={t("liveClass.classroom.blocked.recheck")}
      onPrimary={onRecheck}
      secondaryLabel={t("liveClass.classroom.blocked.joinAnyway")}
      onSecondary={onJoinAnyway}
    />
  );
}

/** Shown instead of the class while an allowed camera or mic still does not open. */
function DeviceProblemPanel({
  problem,
  onRetry,
  onJoinAnyway,
}: {
  problem: DeviceProblem;
  onRetry: () => void;
  onJoinAnyway: () => void;
}) {
  const { t } = useTranslation("study");
  const key = "liveClass.classroom.device";
  const browser = t(`${key}.browser.${detectBrowser()}`);
  const devices = t(
    `${key}.devices.${problem.devices.length > 1 ? "both" : problem.devices[0]}`
  );
  const os = detectOs();
  const stepsKey =
    problem.reason === "osBlocked"
      ? `${key}.steps.osBlocked.${os}`
      : `${key}.steps.inUse.${os === "windows" ? "windows" : "other"}`;
  const steps = t(stepsKey, { returnObjects: true, browser, devices });

  return (
    <ClassHelpCard
      title={t(`${key}.title.${problem.reason}`, { devices })}
      body={t(`${key}.body.${problem.reason}`, { browser, devices })}
      steps={Array.isArray(steps) ? (steps as string[]) : []}
      primaryLabel={t(`${key}.retry`)}
      onPrimary={onRetry}
      secondaryLabel={t(`${key}.joinAnyway`)}
      onSecondary={onJoinAnyway}
    />
  );
}

/** Shown in the Android / iOS app while the phone does not let the app use the camera or mic. */
function AppPermissionPanel({
  devices,
  onRetry,
  onJoinAnyway,
}: {
  devices: MediaDevice[];
  onRetry: () => void;
  onJoinAnyway: () => void;
}) {
  const { t } = useTranslation("study");
  const key = "liveClass.classroom.app";
  const [appName, setAppName] = useState<string | null>(null);
  useEffect(() => {
    let cancelled = false;
    App.getInfo()
      .then((info) => {
        if (!cancelled && info?.name) setAppName(info.name);
      })
      .catch(() => undefined);
    return () => {
      cancelled = true;
    };
  }, []);
  const app = appName || t(`${key}.thisApp`);
  const devicesText = t(
    `liveClass.classroom.device.devices.${devices.length > 1 ? "both" : devices[0]}`
  );
  const platform = Capacitor.getPlatform() === "ios" ? "ios" : "android";
  const steps = t(`${key}.steps.${platform}`, { returnObjects: true, app });

  return (
    <ClassHelpCard
      title={t(`${key}.title`, { app, devices: devicesText })}
      body={t(`${key}.body`, { devices: devicesText })}
      steps={Array.isArray(steps) ? (steps as string[]) : []}
      primaryLabel={t("liveClass.classroom.device.retry")}
      onPrimary={onRetry}
      secondaryLabel={t("liveClass.classroom.device.joinAnyway")}
      onSecondary={onJoinAnyway}
    />
  );
}

/** The card the camera/mic help panels share: what is wrong, the steps, and two ways on. */
function ClassHelpCard({
  title,
  body,
  steps,
  note,
  primaryLabel,
  onPrimary,
  secondaryLabel,
  onSecondary,
}: {
  title: string;
  body: string;
  steps: string[];
  note?: ReactNode;
  primaryLabel: string;
  onPrimary: () => void;
  secondaryLabel: string;
  onSecondary: () => void;
}) {
  return (
    <div className="absolute inset-0 flex items-center justify-center overflow-y-auto bg-neutral-900 p-6">
      <div className="flex w-full max-w-md flex-col gap-4 rounded-xl bg-white p-6">
        <div className="flex items-start gap-3">
          <MicrophoneSlash size={28} className="shrink-0 text-danger-500" />
          <div className="flex flex-col gap-1">
            <p className="text-subtitle font-semibold text-neutral-700">{title}</p>
            <p className="text-body text-neutral-500">{body}</p>
          </div>
        </div>
        <ol className="flex list-decimal flex-col gap-2 pl-5 text-body text-neutral-700">
          {steps.map((step) => (
            <li key={step}>{step}</li>
          ))}
        </ol>
        {note && <p className="text-caption text-neutral-500">{note}</p>}
        <div className="flex flex-col gap-2 sm:flex-row-reverse">
          <MyButton buttonType="primary" scale="medium" layoutVariant="default" onClick={onPrimary}>
            {primaryLabel}
          </MyButton>
          <MyButton buttonType="secondary" scale="medium" layoutVariant="default" onClick={onSecondary}>
            {secondaryLabel}
          </MyButton>
        </div>
      </div>
    </div>
  );
}
