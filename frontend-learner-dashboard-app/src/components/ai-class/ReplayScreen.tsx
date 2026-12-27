import { useCallback, useEffect, useMemo, useRef, useState, useSyncExternalStore } from "react";
import { ArrowClockwise, ArrowCounterClockwise, ArrowLeft, CaretDown, FilmSlate, ListBullets, Pause, Play } from "@phosphor-icons/react";
import { useTranslation } from "react-i18next";

import { MyButton } from "@/components/design-system/button";
import { EmptyState, ErrorState } from "@/components/design-system/states";
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select";
import { Sheet, SheetContent, SheetTitle } from "@/components/ui/sheet";
import { Skeleton } from "@/components/ui/skeleton";
import { Slider } from "@/components/ui/slider";
import { useMediaQuery } from "@/hooks/use-media-query";
import { ClassRefusedError } from "@/lib/ai-class/api";
import { ClassReplay, SPEEDS, type ReplayClock } from "@/lib/ai-class/replay/class-replay";
import { BrowserReplayMedia } from "@/lib/ai-class/replay/media";
import { chapterAt, mediaPlan, type ClassRecording, type ReadyRecording, type ReplayChapter } from "@/lib/ai-class/replay/plan";
import { cn } from "@/lib/utils";

import { ClassHeader } from "./ClassHeader";
import { ClassStage } from "./ClassStage";
import { countdown } from "./format";
import { Caption } from "./LiveClass";
import { Scores } from "./Scores";
import { screenShared } from "./ScreenStage";
import { speakerSeen, SpeakerTile, TeacherSpot, useSpeakerName } from "./SpeakerTile";
import { useNumbers } from "./use-numbers";
import { useScreenAwake } from "./use-screen-awake";

const JUMP_MS = 10_000;
const KEEP_EVERY_MS = 5_000;
const KEPT = "ai-class-replay:";

/** Where this person stopped watching, kept on this device only. */
function keptPlace(id: string): number | null {
  try {
    const kept = Number(window.localStorage.getItem(KEPT + id));
    return Number.isFinite(kept) && kept > 0 ? kept : null;
  } catch {
    return null;
  }
}
function keepPlace(id: string, at: number | null): void {
  try {
    if (at === null) window.localStorage.removeItem(KEPT + id);
    else window.localStorage.setItem(KEPT + id, String(Math.round(at)));
  } catch {
    /* no storage here: it begins from the start next time */
  }
}

const Chapters: React.FC<{ chapters: ReplayChapter[]; clock: ReplayClock; onPick(at: number): void }> = ({ chapters, clock, onPick }) => {
  const { t } = useTranslation("aiClass");
  const now = chapterAt(chapters, clock.at);
  return (
    <ol className="flex flex-col gap-1">
      {chapters.map((c, i) => (
        <li key={`${c.at_ms}-${i}`}>
          <MyButton
            type="button"
            buttonType="text"
            onClick={() => onPick(c.at_ms)}
            aria-current={i === now ? "true" : undefined}
            className={cn("h-auto min-h-11 w-full justify-start gap-3 whitespace-normal rounded-xl px-3 py-2 text-start", i === now && "bg-primary-50")}
          >
            <span className="shrink-0 text-caption tabular-nums text-muted-foreground">{countdown(c.at_ms - clock.from)}</span>
            <span className="flex min-w-0 flex-1 flex-col">
              <span className={cn("break-words text-body text-foreground", i === now && "font-semibold")}>{c.title || t("replay.start")}</span>
              {c.who !== null && (
                <span className="text-caption text-muted-foreground">{t("replay.with", { name: c.who || t("speaker.fallbackName") })}</span>
              )}
            </span>
          </MyButton>
        </li>
      ))}
    </ol>
  );
};

const Bar: React.FC<{ clock: ReplayClock; replay: ClassReplay; onChapters?: () => void }> = ({ clock, replay, onChapters }) => {
  const { t } = useTranslation("aiClass");
  const { number } = useNumbers();
  const { at, from, to, playing, speed, over } = clock;
  // While the handle is held it goes where the finger goes; the class follows when it is let go.
  const [held, setHeld] = useState<number | null>(null);
  const shown = held ?? at;
  const label = t(over ? "replay.again" : playing ? "replay.pause" : "replay.play");
  return (
    <div role="group" aria-label={t("replay.controls")} className="flex shrink-0 flex-col gap-1 border-t border-border bg-card px-3 pb-safe pt-3 sm:px-5">
      <Slider
        min={from}
        max={to}
        step={1_000}
        value={[shown]}
        onValueChange={([v]) => setHeld(v ?? null)}
        onValueCommit={([v]) => {
          setHeld(null);
          if (v !== undefined) replay.seek(v);
        }}
        aria-label={t("replay.place")}
        className="py-2"
      />
      <div className="flex items-center gap-1 pb-2 sm:gap-2">
        <MyButton type="button" layoutVariant="icon" onClick={playing ? replay.pause : replay.play} aria-label={label} title={label} className="size-11 shrink-0 rounded-full">
          {over ? <ArrowCounterClockwise size={20} weight="bold" /> : playing ? <Pause size={20} weight="fill" /> : <Play size={20} weight="fill" />}
        </MyButton>
        <MyButton type="button" buttonType="text" layoutVariant="icon" onClick={() => replay.seek(at - JUMP_MS)} aria-label={t("replay.back")} title={t("replay.back")} className="size-11 shrink-0">
          <ArrowCounterClockwise size={20} />
        </MyButton>
        <MyButton type="button" buttonType="text" layoutVariant="icon" onClick={() => replay.seek(at + JUMP_MS)} aria-label={t("replay.ahead")} title={t("replay.ahead")} className="size-11 shrink-0">
          <ArrowClockwise size={20} />
        </MyButton>
        <p className="min-w-0 flex-1 truncate text-caption tabular-nums text-muted-foreground sm:text-body">
          {clock.loading ? t("replay.loading") : `${countdown(shown - from)} / ${countdown(to - from)}`}
        </p>
        <Select value={String(speed)} onValueChange={(v) => replay.setSpeed(Number(v))}>
          <SelectTrigger aria-label={t("replay.speed")} className="h-11 w-20 shrink-0">
            <SelectValue />
          </SelectTrigger>
          <SelectContent>
            {SPEEDS.map((s) => (
              <SelectItem key={s} value={String(s)}>
                {t("replay.times", { speed: number(s) })}
              </SelectItem>
            ))}
          </SelectContent>
        </Select>
        {onChapters && (
          <MyButton type="button" buttonType="secondary" layoutVariant="icon" onClick={onChapters} aria-label={t("replay.chapters")} title={t("replay.chapters")} className="size-11 shrink-0">
            <ListBullets size={20} />
          </MyButton>
        )}
      </div>
    </div>
  );
};

const Player: React.FC<{ recording: ReadyRecording; myName: string | null; onExit(): void }> = ({ recording, myName, onExit }) => {
  const { t } = useTranslation("aiClass");
  const wide = useMediaQuery("(min-width: 1024px)");
  const [list, setList] = useState(false);
  const { id } = recording.class;
  const replay = useMemo(() => {
    const made = new ClassReplay(recording, new BrowserReplayMedia(mediaPlan(recording)), myName);
    const kept = keptPlace(id);
    if (kept !== null) made.seek(kept);
    return made;
  }, [recording, myName, id]);
  const { controller, clock } = useSyncExternalStore(replay.subscribe, replay.get);
  useEffect(() => {
    replay.start();
    return () => replay.stop();
  }, [replay]);
  useScreenAwake(clock.playing);

  const kept = useRef(0);
  const { at, over } = clock;
  useEffect(() => {
    if (over) keepPlace(id, null);
    else if (Math.abs(at - kept.current) > KEEP_EVERY_MS) {
      kept.current = at;
      keepPlace(id, at);
    }
  }, [at, over, id]);

  const pick = useCallback(
    (to: number) => {
      replay.seek(to);
      replay.play();
      setList(false);
    },
    [replay],
  );

  const { state, details } = controller;
  const teacherName = details?.teacherName ?? t("teacher");
  const speaker = useSpeakerName(controller);
  const floating = speaker !== null && speakerSeen(controller) && state.question === null && !screenShared(controller);
  const chapters = <Chapters chapters={recording.chapters} clock={clock} onPick={pick} />;
  const exit = (
    <MyButton type="button" buttonType="secondary" onClick={onExit} className="min-h-11 min-w-0 gap-2">
      <ArrowLeft size={18} className="rtl:rotate-180" />
      {t("replay.close")}
    </MyButton>
  );
  // Before the first tap (a browser plays no sound without one), and whenever it stands still at the start.
  const cover = !clock.playing && clock.at === clock.from && (
    <div className="absolute inset-0 z-10 grid place-items-center rounded-2xl bg-background/80">
      <MyButton type="button" scale="large" onClick={replay.play} className="h-14 gap-3 rounded-full px-8 text-title shadow-md">
        <Play size={24} weight="fill" />
        {t("replay.watch")}
      </MyButton>
    </div>
  );

  if (wide) {
    return (
      <div className="flex h-full flex-col bg-canvas">
        <ClassHeader controller={controller} replay>
          {exit}
        </ClassHeader>
        <div className="flex min-h-0 flex-1 gap-5 p-5">
          <main className="relative flex min-w-0 flex-1 flex-col gap-4">
            <ClassStage controller={controller} teacherName={teacherName} camera={null} />
            <Caption controller={controller} teacherName={teacherName} className="h-28 shrink-0 rounded-2xl border border-border bg-card px-5 py-3 text-title" />
            {cover}
          </main>
          <aside className="flex w-80 shrink-0 flex-col gap-4 overflow-y-auto xl:w-96">
            <TeacherSpot controller={controller} teacherName={teacherName} size="wide" />
            <section className="flex flex-col gap-2 rounded-2xl border border-border bg-card p-3 shadow-sm">
              <h2 className="px-2 text-subtitle font-semibold text-foreground">{t("replay.chapters")}</h2>
              {chapters}
            </section>
            {state.leaderboard.top.length > 0 && (
              <section className="flex flex-col gap-2 rounded-2xl border border-border bg-card p-3 shadow-sm">
                <h2 className="px-2 text-subtitle font-semibold text-foreground">{t("scores.title")}</h2>
                <Scores state={state} myName={null} />
              </section>
            )}
          </aside>
        </div>
        <Bar clock={clock} replay={replay} />
      </div>
    );
  }
  return (
    <div className="flex h-full flex-col bg-canvas">
      <ClassHeader controller={controller} replay>
        {exit}
      </ClassHeader>
      <div className="flex shrink-0 items-center gap-3 border-b border-border bg-card px-3 py-2 sm:px-5">
        <TeacherSpot controller={controller} teacherName={teacherName} size="small" picture={!floating} />
        <Caption controller={controller} teacherName={teacherName} className="h-20 min-w-0 flex-1 py-1 text-body sm:py-px sm:text-subtitle" />
      </div>
      <main className="relative flex min-h-0 flex-1 flex-col">
        <ClassStage controller={controller} teacherName={teacherName} camera={null} edgeToEdge />
        {floating && (
          <SpeakerTile controller={controller} label className="absolute bottom-3 end-3 z-20 aspect-video w-40 rounded-xl shadow-md sm:w-56" />
        )}
        {cover}
      </main>
      <Bar clock={clock} replay={replay} onChapters={() => setList(true)} />
      <Sheet open={list} onOpenChange={setList}>
        <SheetContent side="bottom" hideCloseButton aria-describedby={undefined} className="flex max-h-screen-80 flex-col gap-0 rounded-t-2xl p-0 pb-safe">
          <div className="flex items-center justify-between border-b border-border p-3">
            <SheetTitle className="px-2 text-subtitle font-semibold">{t("replay.chapters")}</SheetTitle>
            <MyButton type="button" buttonType="secondary" layoutVariant="icon" aria-label={t("bar.sheetClose")} title={t("bar.sheetClose")} onClick={() => setList(false)} className="size-11">
              <CaretDown size={18} />
            </MyButton>
          </div>
          <div className="min-h-0 flex-1 overflow-y-auto p-3">{chapters}</div>
        </SheetContent>
      </Sheet>
    </div>
  );
};

type Got = { recording: ClassRecording } | { problem: "soon" | "failed" } | null;

/** A class that is over, watched again in the class screen itself. */
export const ReplayScreen: React.FC<{ load(): Promise<ClassRecording>; myName: string | null; onExit(): void }> = ({ load, myName, onExit }) => {
  const { t } = useTranslation("aiClass");
  const [got, setGot] = useState<Got>(null);
  const [tries, setTries] = useState(0);
  useEffect(() => {
    let here = true;
    setGot(null);
    load().then(
      (recording) => here && setGot({ recording }),
      (e: unknown) => here && setGot({ problem: e instanceof ClassRefusedError && e.status === 409 ? "soon" : "failed" }),
    );
    return () => {
      here = false;
    };
  }, [load, tries]);

  if (got && "recording" in got && got.recording.state === "ready") {
    return <Player recording={got.recording} myName={myName} onExit={onExit} />;
  }
  return (
    <div className="grid h-full place-items-center bg-canvas p-4">
      <div className="flex w-full max-w-lg flex-col items-center gap-5 rounded-2xl border border-border bg-card p-6 text-center">
        {got === null ? (
          <div role="status" className="flex w-full flex-col items-center gap-4">
            <span className="text-body text-muted-foreground">{t("replay.fetching")}</span>
            <Skeleton className="h-40 w-full rounded-xl" />
          </div>
        ) : "problem" in got ? (
          <ErrorState
            title={t(got.problem === "soon" ? "replay.soon" : "replay.failed")}
            onRetry={() => setTries((n) => n + 1)}
            className="py-0"
          />
        ) : (
          <EmptyState compact icon={FilmSlate} title={t("replay.none")} description={t("replay.noneBody")} />
        )}
        <MyButton type="button" buttonType="text" onClick={onExit} className="min-h-11">
          {t("replay.close")}
        </MyButton>
      </div>
    </div>
  );
};
