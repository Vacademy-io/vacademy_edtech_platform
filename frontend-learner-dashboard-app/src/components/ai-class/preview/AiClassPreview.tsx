import { useCallback, useEffect, useMemo, useRef, useState, useSyncExternalStore } from "react";

import recording from "@/lib/ai-class/__fixtures__/class-events.json";
import { useAiClass } from "@/hooks/useAiClass";
import { replayOf } from "@/lib/ai-class/api";
import { readPreviewHash, type LiveSettings, type ReplaySettings } from "@/lib/ai-class/preview/hash";
import { createPreviewApi } from "@/lib/ai-class/preview/preview-api";
import { ReplayController, type Recording } from "@/lib/ai-class/preview/replay";

import { AiClassScreen } from "../AiClassScreen";

/** What the end-to-end test driver reads. */
interface ClassProbe {
  readonly phase: string;
  readonly connection: string;
  readonly snapshotSeen: boolean;
  readonly faceDrawn: boolean;
  readonly soundBlocked: boolean;
  readonly lastSeq: number | null;
  readonly errors: readonly string[];
}

declare global {
  interface Window {
    __aiClass?: ClassProbe;
  }
}

const stay = () => undefined;

const Replay: React.FC<{ settings: ReplaySettings }> = ({ settings }) => {
  const replay = useMemo(() => new ReplayController(recording as unknown as Recording, settings), [settings]);
  useEffect(() => {
    replay.start();
    return () => replay.stop();
  }, [replay]);
  const controller = useSyncExternalStore(replay.subscribe, replay.get);
  return <AiClassScreen controller={controller} onExit={stay} />;
};

const Live: React.FC<{ settings: LiveSettings }> = ({ settings }) => {
  const api = useMemo(() => createPreviewApi(settings.api, settings.user), [settings]);
  // No attendance here: the real route marks it.
  const controller = useAiClass({ scheduleId: settings.schedule, api });
  const loadReplay = useCallback(() => replayOf(api, settings.schedule), [api, settings.schedule]);
  const errors = useRef<string[]>([]);
  const { stage, connection, problem, refusal, soundBlocked, state, face, join } = controller;

  window.__aiClass = Object.freeze({
    phase: state.phase, connection, snapshotSeen: state.snapshotSeen, faceDrawn: face.status === "drawn", soundBlocked,
    lastSeq: state.lastSeq, errors: errors.current,
  });

  useEffect(() => {
    const onError = (e: ErrorEvent) => errors.current.push(e.message);
    const onRejection = (e: PromiseRejectionEvent) => errors.current.push(String(e.reason));
    window.addEventListener("error", onError);
    window.addEventListener("unhandledrejection", onRejection);
    return () => {
      window.removeEventListener("error", onError);
      window.removeEventListener("unhandledrejection", onRejection);
      delete window.__aiClass;
    };
  }, []);
  useEffect(() => {
    if (problem) errors.current.push(`problem: ${problem}`);
  }, [problem]);
  useEffect(() => {
    if (refusal) errors.current.push(`refused: ${refusal.reason}`);
  }, [refusal]);
  useEffect(() => {
    // Once refused by the network, the next try is a tap: never a loop.
    if (settings.autojoin && stage === "ready" && !problem) void join();
  }, [settings.autojoin, stage, problem, join]);

  return <AiClassScreen controller={controller} onExit={stay} loadReplay={loadReplay} />;
};

/** Development only: the class screen from a recording, or against a test server. See `hash.ts` for the address. */
const AiClassPreview: React.FC = () => {
  const [hash, setHash] = useState(() => window.location.hash);
  useEffect(() => {
    const onChange = () => setHash(window.location.hash);
    window.addEventListener("hashchange", onChange);
    return () => window.removeEventListener("hashchange", onChange);
  }, []);
  const settings = useMemo(() => readPreviewHash(hash), [hash]);
  if (!settings) return <p className="p-6 text-body">ai-class-preview: live mode needs api, user and schedule in the address.</p>;
  return settings.mode === "live" ? <Live key={hash} settings={settings} /> : <Replay key={hash} settings={settings} />;
};

export default AiClassPreview;
