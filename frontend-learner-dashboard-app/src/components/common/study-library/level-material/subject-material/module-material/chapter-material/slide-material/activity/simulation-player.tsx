import { useCallback, useEffect, useRef, useState, type CSSProperties, type KeyboardEvent } from "react";
import { createPortal } from "react-dom";
import { useTranslation } from "react-i18next";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { useBlocker } from "@tanstack/react-router";
import { Capacitor } from "@capacitor/core";
import { CircleNotch, Eye, SignOut, WarningCircle, WifiSlash } from "@phosphor-icons/react";
import { MyButton } from "@/components/design-system/button";
import { useImmersiveMode } from "@/hooks/use-immersive-mode";
import { registerBackGuard } from "@/lib/back-guard";
import { announceSlideCompleted } from "@/services/slide-engagement";
import { createSimRecorder, postSimEvents, SIM_REFUSED, type SimRecorder } from "@/services/slide-sim-recorder";
import { getPublicUrl } from "@/services/upload_file";
import { useLiveTestStore } from "@/stores/live-test-store";
import { bottomSafeAreaInset, topSafeAreaInset } from "@/utils/safe-area";
import { refreshProgressAfterSubmit } from "@/utils/study-library/tracking/refreshProgressAfterSubmit";
import { fetchSimStatus, simStatusKey } from "./activity-api";
import { SIMULATION_FRAME_NAME } from "./simulation-manifest";
import {
  attemptKeyOf,
  isComplete,
  isCounted,
  knowsAttempt,
  leavesAShutDoor,
  leavingCostsAnAttempt,
  leavingMayLoseAResult,
  PLAYER_START,
  playerStep,
  simulationConfig,
  type PlayerEvent,
  type PlayerState,
  type SimStatus,
} from "./simulation-player-state";
import { useSimulationPlayerStore, type SimulationSession } from "./simulation-player-store";
import { useSimulationTime } from "./use-simulation-time";

/**
 * The page runs with scripts only. It never gets the app's origin (every institute's files
 * share one host, so `allow-same-origin` would let a page read another's storage), and it
 * cannot navigate the app or submit forms.
 */
const FRAME_SANDBOX = "allow-scripts allow-popups allow-popups-to-escape-sandbox";
const FRAME_ALLOW = "autoplay; fullscreen";

/** Drawn once by the slide viewer: the player for whichever simulation is open, above everything. */
export function SimulationPlayerHost() {
  const session = useSimulationPlayerStore((s) => s.session);
  if (!session) return null;
  return createPortal(<SimulationPlayer key={session.key} session={session} />, document.body);
}

function SimulationPlayer({ session }: { session: SimulationSession }) {
  const { t } = useTranslation("studyContent");
  const queryClient = useQueryClient();
  const close = useSimulationPlayerStore((s) => s.close);
  const refusedAfterClose = useSimulationPlayerStore((s) => s.refusedAfterClose);
  const immersiveActive = useLiveTestStore((s) => s.immersiveActive);
  const { ids, fileId, name } = session;

  const status = useQuery({
    queryKey: simStatusKey(ids),
    queryFn: () => fetchSimStatus(ids),
    // The numbers change with every attempt: asked again each time the player opens.
    staleTime: 0,
    retry: 1,
  });
  const address = useQuery({
    queryKey: ["simulation-page", fileId],
    queryFn: async () => {
      const url = await getPublicUrl(fileId);
      if (typeof url !== "string" || !/^https?:\/\//i.test(url)) throw new Error("no address for the page");
      return url;
    },
    staleTime: 30 * 60_000,
    retry: 1,
  });

  const [state, setState] = useState<PlayerState>(PLAYER_START);
  const stateRef = useRef(state);
  const statusRef = useRef<SimStatus | undefined>(status.data);
  statusRef.current = status.data;
  const countedRef = useRef(false);
  countedRef.current = isCounted(status.data);
  const frameRef = useRef<HTMLIFrameElement | null>(null);
  const recorderRef = useRef<SimRecorder | null>(null);
  const goneRef = useRef(false);
  const panelRef = useRef<HTMLDivElement | null>(null);
  const [loaded, setLoaded] = useState(false);
  /** The question in front of the learner: leaving gives up the attempt, or may lose a finished one's result. */
  const [asking, setAsking] = useState<"attempt" | "result" | null>(null);

  useSimulationTime(ids);
  useImmersiveMode(true);

  /** Progress may have moved: bring the slide list up to date, and say so if the slide is now complete. */
  const afterProgress = useCallback(() => {
    void (async () => {
      try {
        if (ids.chapterId) await refreshProgressAfterSubmit(queryClient, ids.chapterId);
        // Asked directly and not through the cache, where a later refresh could cancel it.
        const fresh = await fetchSimStatus(ids);
        queryClient.setQueryData(simStatusKey(ids), fresh);
        if (isComplete(fresh)) announceSlideCompleted(ids.slideId);
      } catch {
        // The slide list refreshes on its own the next time it is opened.
      }
    })();
  }, [ids, queryClient]);

  /** The numbers have changed on the server: the player and the slide's card both read them again. */
  const refreshStatus = useCallback(() => {
    void queryClient.invalidateQueries({ queryKey: simStatusKey(ids) });
  }, [ids, queryClient]);

  const dispatch = useCallback(
    (event: PlayerEvent) => {
      const out = playerStep(stateRef.current, event, countedRef.current);
      if (out.state !== stateRef.current) {
        stateRef.current = out.state;
        if (!goneRef.current) setState(out.state);
      }
      for (const effect of out.effects) {
        if (effect === "SEND") recorderRef.current?.flush();
        else refreshStatus();
      }
    },
    [refreshStatus]
  );

  // The recorder lives as long as the player. What it tells us moves the player's state.
  useEffect(() => {
    goneRef.current = false;
    const recorder = createSimRecorder(
      () => ({ slideId: ids.slideId, packageSessionId: ids.packageSessionId, chapterId: ids.chapterId }),
      postSimEvents,
      {
        // A counted attempt must not lose its end to a bad connection.
        keepTrying: () => countedRef.current,
        watch: {
          onAccepted: (attempt) => dispatch({ type: "accepted", attempt }),
          onRefused: (attempt, reason) => {
            dispatch({ type: "refused", attempt, reason });
            // Refused after the player closed (a page that reports once, at the end, and closes
            // itself): the card says so, or the learner would never know it did not count.
            if (!goneRef.current) return;
            if (reason === "ATTEMPTS_USED" || reason === "UNKNOWN_PART") refusedAfterClose(ids.slideId, reason);
            else if (countedRef.current) refusedAfterClose(ids.slideId, "NOT_STARTED");
          },
          onTrouble: (attempt, failures, gaveUp) => dispatch({ type: "trouble", attempt, failures, gaveUp }),
          onRecovered: () => dispatch({ type: "recovered" }),
          onEndSaved: (attempt) => {
            dispatch({ type: "endSaved", attempt });
            // Saved after the player closed (the last steps were sent on the way out).
            if (goneRef.current) afterProgress();
          },
          // Steps sent on the way out reach the server after the card has read the numbers.
          onSaved: () => {
            if (goneRef.current) refreshStatus();
          },
        },
      }
    );
    recorderRef.current = recorder;
    // Leaving the tab or the app: send what is waiting while the page is still alive.
    const onHide = () => {
      if (document.visibilityState === "hidden") recorder.flush();
    };
    document.addEventListener("visibilitychange", onHide);
    return () => {
      document.removeEventListener("visibilitychange", onHide);
      goneRef.current = true;
      // Leaving a door the learner was told is shut: the attempt waiting there must not start
      // afterwards. Everything else is still sent, and what comes back still reaches the card.
      if (leavesAShutDoor(stateRef.current)) recorder.abandon();
      else recorder.dispose();
      recorderRef.current = null;
      // The card behind the player lists the learner's attempts: it reads them again now.
      refreshStatus();
      if (stateRef.current.progressMoved) afterProgress();
    };
  }, [ids, dispatch, afterProgress, refreshStatus, refusedAfterClose]);

  const postConfig = useCallback(() => {
    const target = frameRef.current?.contentWindow;
    if (!target || !statusRef.current) return;
    // The frame has no origin of its own (sandboxed), so "*" is the only target that reaches it.
    target.postMessage(simulationConfig(statusRef.current), "*");
  }, []);

  // Tell the page its settings when it has loaded, and again whenever the numbers change.
  useEffect(() => {
    if (loaded) postConfig();
  }, [loaded, status.dataUpdatedAt, postConfig]);

  const requestExit = useCallback(() => {
    if (leavingCostsAnAttempt(stateRef.current, countedRef.current)) setAsking("attempt");
    else if (leavingMayLoseAResult(stateRef.current, countedRef.current)) setAsking("result");
    else dispatch({ type: "exit" });
  }, [dispatch]);

  useEffect(() => {
    const onMessage = (event: MessageEvent) => {
      const frame = frameRef.current?.contentWindow;
      // Only the simulation's own frame is listened to.
      if (!frame || event.source !== frame) return;
      const data: unknown = event.data;
      if (!data || typeof data !== "object") return;
      const type = (data as { type?: unknown }).type;
      if (type === "vacademy:sim:hello") {
        postConfig();
        return;
      }
      if (type === "vacademy:sim:exit") {
        // The page's own way out (its "back to the course" button). It has asked its own
        // question about the attempt; only a finished result that is not saved yet stops it.
        if (leavingMayLoseAResult(stateRef.current, countedRef.current)) setAsking("result");
        else dispatch({ type: "exit" });
        return;
      }
      const attempt = attemptKeyOf(data);
      if (!attempt) return;
      const isNew = !knowsAttempt(stateRef.current, attempt);
      const taken = recorderRef.current?.push(data) ?? false;
      if (isNew && !taken) dispatch({ type: "refused", attempt, reason: SIM_REFUSED });
      else dispatch({ type: "message", attempt, end: !!(data as { end?: unknown }).end });
    };
    window.addEventListener("message", onMessage);
    return () => window.removeEventListener("message", onMessage);
  }, [dispatch, postConfig]);

  // The player closed itself (the page asked, the learner left, or the server refused).
  useEffect(() => {
    if (state.closed) close(state.closed);
  }, [state.closed, close]);

  // Browser back and in-app links: the same as pressing Exit, never a silent jump away.
  const blockLeaving = useCallback(() => {
    if (stateRef.current.closed) return false;
    requestExit();
    return true;
  }, [requestExit]);
  // Closing or reloading the tab asks only in the middle of a counted attempt, or while the
  // result of a finished one has not reached the server.
  const askOnUnload = useCallback(
    () =>
      leavingCostsAnAttempt(stateRef.current, countedRef.current) ||
      leavingMayLoseAResult(stateRef.current, countedRef.current),
    []
  );
  useBlocker({ shouldBlockFn: blockLeaving, enableBeforeUnload: askOnUnload });

  // Android's back button.
  useEffect(
    () =>
      registerBackGuard(() => {
        requestExit();
        return true;
      }),
    [requestExit]
  );

  // The app behind the player neither scrolls nor takes the keyboard while it is open.
  useEffect(() => {
    const root = document.getElementById("root");
    const overflow = document.body.style.overflow;
    document.body.style.overflow = "hidden";
    root?.setAttribute("inert", "");
    panelRef.current?.focus();
    return () => {
      document.body.style.overflow = overflow;
      root?.removeAttribute("inert");
    };
  }, []);

  /** The learner stays. With a result still unsaved, that is also the moment to try sending it again. */
  const stay = () => {
    if (asking === "result") recorderRef.current?.flush();
    setAsking(null);
  };

  const onKeyDown = (e: KeyboardEvent) => {
    // Keys pressed inside the simulation never arrive here: this is the top bar's Escape.
    if (e.key !== "Escape") return;
    e.stopPropagation();
    if (asking) setAsking(null);
    else requestExit();
  };

  const preview = status.data?.preview === true;
  const opening = !address.isError && (!address.data || !loaded);
  // Device insets (notch, system bars, home indicator) are known only at run time, so they
  // cannot be classes. The player pads every side: a page need not know about notches.
  const insets: CSSProperties = {
    paddingTop: topSafeAreaInset(immersiveActive),
    paddingBottom: Capacitor.isNativePlatform()
      ? bottomSafeAreaInset(immersiveActive)
      : "env(safe-area-inset-bottom, 0px)",
    paddingLeft: "env(safe-area-inset-left, 0px)",
    paddingRight: "env(safe-area-inset-right, 0px)",
  };

  return (
    <div
      ref={panelRef}
      role="dialog"
      aria-modal="true"
      aria-label={t("simulation.player.frameTitle", { name })}
      tabIndex={-1}
      onKeyDown={onKeyDown}
      className="fixed inset-0 z-50 flex flex-col bg-neutral-900 outline-none"
      style={insets}
    >
      <div className="flex min-h-12 shrink-0 items-center gap-2 border-b border-neutral-700 bg-neutral-800 px-3 py-1.5">
        <div className="min-w-0 flex-1">
          <p dir="auto" className="truncate text-body font-semibold text-neutral-50">
            {name}
          </p>
          {state.notice ? (
            <p className="flex items-center gap-1.5 text-caption text-warning-300" role="alert">
              <WifiSlash className="size-3.5 shrink-0" aria-hidden />
              <span className="min-w-0 truncate">
                {t(state.notice === "SAVING_FAILS" ? "simulation.player.savingFails" : "simulation.player.notRecorded")}
              </span>
            </p>
          ) : preview ? (
            <p className="flex items-center gap-1.5 text-caption text-neutral-300">
              <Eye className="size-3.5 shrink-0" aria-hidden />
              <span className="min-w-0 truncate">{t("simulation.player.preview")}</span>
            </p>
          ) : null}
        </div>
        <MyButton type="button" buttonType="secondary" scale="small" layoutVariant="default" onClick={requestExit}>
          <SignOut size={14} aria-hidden />
          {t("simulation.player.exit")}
        </MyButton>
      </div>

      <div className="relative min-h-0 flex-1">
        {address.data && (
          <iframe
            ref={frameRef}
            name={SIMULATION_FRAME_NAME}
            src={address.data}
            title={t("simulation.player.frameTitle", { name })}
            sandbox={FRAME_SANDBOX}
            allow={FRAME_ALLOW}
            onLoad={() => setLoaded(true)}
            className="size-full border-0 bg-neutral-900"
          />
        )}

        {opening && (
          <div className="absolute inset-0 flex flex-col items-center justify-center gap-3 bg-neutral-900 p-6 text-center" role="status">
            <CircleNotch size={32} className="animate-spin text-primary-300 motion-reduce:animate-none" aria-hidden />
            <p className="text-body text-neutral-200">{t("simulation.player.opening")}</p>
          </div>
        )}

        {address.isError && (
          <div className="absolute inset-0 flex flex-col items-center justify-center gap-3 bg-neutral-900 p-6 text-center" role="alert">
            <WarningCircle size={32} className="text-danger-400" aria-hidden />
            <p className="text-subtitle font-semibold text-neutral-50">{t("simulation.player.openFailed")}</p>
            <p className="text-body text-neutral-200">{t("simulation.player.openFailedHint")}</p>
            <div className="flex flex-wrap items-center justify-center gap-3">
              <MyButton type="button" buttonType="primary" scale="medium" layoutVariant="default" onClick={() => void address.refetch()}>
                {t("simulation.player.tryAgain")}
              </MyButton>
              <MyButton type="button" buttonType="secondary" scale="medium" layoutVariant="default" onClick={requestExit}>
                {t("simulation.player.exit")}
              </MyButton>
            </div>
          </div>
        )}

        {/* The door: a counted attempt does not go on until the server has taken it. */}
        {state.door === "starting" && (
          <div className="absolute inset-0 flex flex-col items-center justify-center gap-3 bg-neutral-900/90 p-6 text-center" role="status">
            <CircleNotch size={32} className="animate-spin text-primary-300 motion-reduce:animate-none" aria-hidden />
            <p className="text-body text-neutral-50">{t("simulation.player.starting")}</p>
          </div>
        )}
        {state.door === "unreachable" && (
          <div className="absolute inset-0 flex flex-col items-center justify-center gap-3 bg-neutral-900/90 p-6 text-center" role="alert">
            <WifiSlash size={32} className="text-warning-300" aria-hidden />
            <p className="text-subtitle font-semibold text-neutral-50">{t("simulation.player.unreachableTitle")}</p>
            <p className="max-w-md text-body text-neutral-200">{t("simulation.player.unreachable")}</p>
            <div className="flex flex-wrap items-center justify-center gap-3">
              <MyButton type="button" buttonType="primary" scale="medium" layoutVariant="default" onClick={() => dispatch({ type: "retry" })}>
                {t("simulation.player.tryAgain")}
              </MyButton>
              <MyButton type="button" buttonType="secondary" scale="medium" layoutVariant="default" onClick={requestExit}>
                {t("simulation.player.exit")}
              </MyButton>
            </div>
          </div>
        )}

        {asking && (
          <div className="absolute inset-0 flex items-center justify-center bg-neutral-900/80 p-4">
            <div
              role="alertdialog"
              aria-modal="true"
              aria-labelledby="simulation-exit-title"
              aria-describedby="simulation-exit-body"
              className="w-full max-w-md rounded-2xl border border-border bg-card p-card-lg shadow-lg"
            >
              <h2 id="simulation-exit-title" className="text-h3 font-semibold text-foreground">
                {t(asking === "result" ? "simulation.player.unsavedTitle" : "simulation.player.exitTitle")}
              </h2>
              <p id="simulation-exit-body" className="mt-2 text-body text-muted-foreground">
                {t(asking === "result" ? "simulation.player.unsavedBody" : "simulation.player.exitBody")}
              </p>
              <div className="mt-5 flex flex-wrap justify-end gap-3">
                <MyButton type="button" buttonType="secondary" scale="medium" layoutVariant="default" onClick={() => dispatch({ type: "exit" })}>
                  {t("simulation.player.exitLeave")}
                </MyButton>
                <MyButton type="button" autoFocus buttonType="primary" scale="medium" layoutVariant="default" onClick={stay}>
                  {t(asking === "result" ? "simulation.player.unsavedStay" : "simulation.player.exitStay")}
                </MyButton>
              </div>
            </div>
          </div>
        )}
      </div>
    </div>
  );
}
