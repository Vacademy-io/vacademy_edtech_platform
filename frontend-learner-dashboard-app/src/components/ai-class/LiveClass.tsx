import { useCallback, useEffect, useState } from "react";
import { CaretDown, ChatCircleDots, Faders, Ranking, SignOut } from "@phosphor-icons/react";
import { useTranslation } from "react-i18next";

import { MyButton } from "@/components/design-system/button";
import { Sheet, SheetContent, SheetTitle } from "@/components/ui/sheet";
import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs";
import { useMediaQuery } from "@/hooks/use-media-query";
import { isStaff, type AiClassController } from "@/lib/ai-class/controller";
import { cn } from "@/lib/utils";

import { AssistantPanel } from "./AssistantPanel";
import { BarButton } from "./BarButton";
import { Caption } from "./Caption";
import { ClassHeader } from "./ClassHeader";
import { ClassStage } from "./ClassStage";
import { DoubtsPanel } from "./Doubts";
import { HandButton } from "./HandButton";
import { MeetStage, type MeetTab } from "./MeetStage";
import { stageMoment, waitingDoubts } from "./moment";
import { NamesHere } from "./NamesHere";
import { NoticeStrips } from "./Notices";
import { OwnCameraThumb, OwnCameraTile } from "./OwnCameraTile";
import { lostUnseen, type LookAt } from "./OwnQuestions";
import { ReactionButtons } from "./Reactions";
import { Scores } from "./Scores";
import { screenShared } from "./ScreenStage";
import { speakerSeen, SpeakerTile, TeacherSpot, useSpeakerName } from "./SpeakerTile";
import { SpeakingBars } from "./TeacherTile";
import { useFlat } from "./use-flat";
import type { InHand } from "./use-in-hand";
import { useKeepPlace } from "./use-keep-place";
import { useMeetForm } from "./use-meet-form";
import { useNumbers } from "./use-numbers";
import type { OwnCamera } from "./use-own-camera";
import { useScreenAwake } from "./use-screen-awake";

type SheetTab = "ask" | "scores" | "run";

interface LiveClassProps {
  controller: AiClassController;
  camera: OwnCamera;
  hand: InHand;
  /** Left out = the way out is not here (in a meeting). */
  onLeave?(): void;
}

/** Who has the class, in one line. */
const WhoTeaches: React.FC<{ controller: AiClassController; teacherName: string }> = ({ controller, teacherName }) => {
  const speakerName = useSpeakerName(controller);
  return (
    <p className="flex min-w-0 flex-1 items-center gap-2 text-body font-semibold text-foreground">
      <span className="truncate">{speakerName ?? teacherName}</span>
      <SpeakingBars on={speakerName !== null || controller.teacherSpeaking} />
    </p>
  );
};

/** In the class: a wide screen has everything side by side, a phone keeps doubts and scores in a sheet. */
export const LiveClass: React.FC<LiveClassProps> = ({ controller, camera, hand, onLeave }) => {
  const { t } = useTranslation("aiClass");
  const { number } = useNumbers();
  const wide = useMediaQuery("(min-width: 1024px)");
  // In a meeting it has a part of the window, and often little height: the board and what is asked come first then.
  const low = useMediaQuery("(max-height: 600px)");
  const short = low && Boolean(controller.meeting);
  const flat = useFlat() && Boolean(controller.meeting);
  // There a learner has the class the way a meeting shows any teacher's.
  const form = useMeetForm();
  const meets = Boolean(controller.meeting) && !isStaff(controller);
  const beside = meets && form === "beside";
  const { draft, setDraft, write, work } = hand;
  // A question for the class that was being typed on the screen before this one (in a meeting) is gone on with: on a
  // narrow screen its form is in the sheet for running the class.
  const [sheet, setSheet] = useState<SheetTab | null>(work.asking ? "run" : null);
  const [tab, setTab] = useState<MeetTab>("ask");
  const [look, setLook] = useState<LookAt | null>(null);
  const place = useKeepPlace<HTMLDivElement>();
  useScreenAwake(true);

  const { state, details } = controller;
  const teacherName = details?.teacherName ?? state.info?.teacher_name ?? t("teacher");
  const moment = stageMoment(state);
  const taught = state.snapshotSeen && state.phase !== "lobby";
  // Staff who run the class: their own panel in place of what a learner has.
  const runs = state.assistant;
  const speakerName = useSpeakerName(controller);
  // A learner sees themselves here; in a meeting they have the meeting's own camera for that.
  const ownCamera = !runs && !controller.meeting;

  // A question or a turn to speak does not wait behind an open sheet. What was being written is kept.
  const calls = moment === "question" ? `q-${state.question?.round.round_id}-${state.question?.round.opens_at_ms}` : moment === "my_turn" ? "turn" : null;
  useEffect(() => {
    if (calls && !runs) setSheet(null);
  }, [calls, runs]);

  // Being seen is said on the browser's tab too, for a learner who has another one in front.
  const { seen } = controller;
  useEffect(() => {
    if (!seen) return;
    const before = document.title;
    document.title = t("camera.seen");
    return () => void (document.title = before);
  }, [seen, t]);

  // On a phone the photos are behind the sheet they were asked for in.
  const wall = controller.assist.wall.open;
  useEffect(() => {
    if (wall) setSheet(null);
  }, [wall]);

  // To the answer, or whatever else, that the line above the class speaks of.
  const { openPrivate } = controller;
  const { own } = state.doubts;
  const lookAt = useCallback(
    (id: string) => {
      if (own.some((q) => q.id === id && q.state === "care" && q.unread)) openPrivate(); // it may have folded since
      const next: LookAt = { id, used: () => setLook((now) => (now === next ? null : now)) };
      setLook(next);
      if (beside) setTab("ask");
      else if (!wide || meets) setSheet(runs ? "run" : "ask");
    },
    [runs, openPrivate, own, wide, meets, beside],
  );
  const closeSheet = () => {
    setSheet(null);
    setLook(null); // opened by hand next time, it begins at the top
  };

  const doubts = (
    <DoubtsPanel controller={controller} teacherName={teacherName} draft={draft} setDraft={setDraft} write={write} look={look} />
  );
  const strips = (
    <div ref={place} tabIndex={-1} className="shrink-0 focus:outline-none">
      <NoticeStrips controller={controller} onLook={lookAt} work={work} />
    </div>
  );
  const scores = <Scores state={state} myName={controller.myName} />;
  const scoresTab = (
    <>
      {scores}
      {!runs && <NamesHere controller={controller} className="border-0 p-0 shadow-none" />}
    </>
  );
  const asking = moment === "question";

  // What waits: for whoever runs the class what learners want of them; for a learner answers to read and what did not
  // arrive, and where nothing is answered in writing the questions there are to vote for.
  // All that is private is one card, and counts as one.
  const lost = lostUnseen(state.doubts);
  const unread = new Set([
    ...own.filter((q) => q.unread && !q.closed).map((q) => (q.state === "care" ? "private" : q.id)),
    ...(lost ? [lost.about ? "private" : lost.ref] : []),
  ]).size;
  const waiting = runs
    ? (state.desk?.doubts_open ?? 0) + (state.roster?.people.filter((p) => p.asks_in).length ?? 0)
    : unread || (state.written ? 0 : waitingDoubts(state.doubts).length);
  const tabSize = cn("flex-1", flat ? "h-9" : "h-11");
  const sheets = (
    <Sheet open={sheet !== null} onOpenChange={(open) => !open && closeSheet()}>
      <SheetContent
        side="bottom"
        hideCloseButton
        aria-describedby={undefined}
        className={cn("flex flex-col gap-0 p-0 pb-safe", flat ? "h-full" : "max-h-screen-80 rounded-t-2xl")}
      >
        <SheetTitle className="sr-only">{t(sheet === "scores" ? "scores.title" : runs ? "assist.title" : "doubts.title")}</SheetTitle>
        <Tabs value={sheet ?? (runs ? "run" : "ask")} onValueChange={(next) => setSheet(next as SheetTab)} className="flex min-h-0 flex-1 flex-col">
          <div className={cn("flex items-center gap-2 border-b border-border", flat ? "px-3 py-1" : "p-3")}>
            <TabsList className="h-auto flex-1">
              {runs ? (
                <TabsTrigger value="run" className={tabSize}>
                  {t("assist.title")}
                </TabsTrigger>
              ) : (
                <TabsTrigger value="ask" className={tabSize}>
                  {t("doubts.title")}
                </TabsTrigger>
              )}
              <TabsTrigger value="scores" className={tabSize}>
                {t("scores.title")}
              </TabsTrigger>
            </TabsList>
            <MyButton
              type="button"
              buttonType="secondary"
              layoutVariant="icon"
              aria-label={t("bar.sheetClose")}
              title={t("bar.sheetClose")}
              onClick={closeSheet}
              className="size-11 shrink-0"
            >
              <CaretDown size={18} />
            </MyButton>
          </div>
          <div className={cn("min-h-0 flex-1 overflow-y-auto", flat ? "px-4 py-2" : "p-4")}>
            {runs ? (
              <TabsContent value="run" className="mt-0">
                <AssistantPanel controller={controller} camera={camera} work={work} look={look} className="border-0 p-0 shadow-none" />
              </TabsContent>
            ) : (
              <TabsContent value="ask" className="mt-0">
                {doubts}
              </TabsContent>
            )}
            <TabsContent value="scores" className="mt-0 flex flex-col gap-5">
              {scoresTab}
              {ownCamera && <OwnCameraTile camera={camera} seen={controller.seen} />}
            </TabsContent>
          </div>
        </Tabs>
      </SheetContent>
    </Sheet>
  );

  if (meets) {
    return (
      <>
        <MeetStage
          controller={controller}
          teacherName={teacherName}
          form={form}
          moment={moment}
          strips={strips}
          ask={doubts}
          scores={scoresTab}
          waiting={waiting}
          tab={tab}
          onTab={beside ? setTab : setSheet}
        />
        {!beside && sheets}
      </>
    );
  }

  if (wide && !flat) {
    const ask = !runs && (
      <section className="flex flex-col gap-3 rounded-2xl border border-border bg-card p-4 shadow-sm">
        <h2 className="text-subtitle font-semibold text-foreground">{t("doubts.title")}</h2>
        {doubts}
      </section>
    );
    return (
      <div className="flex h-full flex-col bg-canvas">
        <ClassHeader controller={controller} cameraInUse={camera.on}>
          {onLeave && (
            <MyButton type="button" buttonType="secondary" onClick={onLeave} className="min-h-11 min-w-0 gap-2">
              <SignOut size={18} />
              {t("leave.action")}
            </MyButton>
          )}
        </ClassHeader>
        {strips}
        <div className={cn("flex min-h-0 flex-1", short ? "gap-3 p-3" : "gap-5 p-5")}>
          <main className={cn("flex min-w-0 flex-1 flex-col", short ? "gap-2" : "gap-4")}>
            <ClassStage controller={controller} teacherName={teacherName} camera={null} runCamera={runs ? camera : null} />
            {short ? (
              // Her words are the question above: the room goes to that.
              !asking && (
                <Caption
                  controller={controller}
                  teacherName={teacherName}
                  // Two whole lines.
                  className="h-16 shrink-0 rounded-xl border border-border bg-card px-4 py-1.5 text-subtitle"
                />
              )
            ) : (
              <>
                <Caption
                  controller={controller}
                  teacherName={teacherName}
                  className="h-28 shrink-0 rounded-2xl border border-border bg-card px-5 py-3 text-title"
                />
                {taught && (
                  <div className="flex shrink-0 items-center justify-between gap-4">
                    <ReactionButtons onReact={controller.react} />
                    {!state.staff && <HandButton controller={controller} />}
                  </div>
                )}
              </>
            )}
          </main>
          <aside className={cn("flex w-80 shrink-0 flex-col overflow-y-auto", short ? "gap-3" : "gap-4 xl:w-96")}>
            {short ? (
              <div className="flex shrink-0 items-center gap-3">
                <TeacherSpot controller={controller} teacherName={teacherName} size="tiny" />
                <WhoTeaches controller={controller} teacherName={teacherName} />
              </div>
            ) : (
              <TeacherSpot controller={controller} teacherName={teacherName} size="wide" />
            )}
            {runs ? (
              <AssistantPanel controller={controller} camera={camera} work={work} look={look} />
            ) : (
              ownCamera && <OwnCameraTile camera={camera} seen={controller.seen} quiet={taught} />
            )}
            {taught && (
              <section className="flex flex-col gap-2 rounded-2xl border border-border bg-card p-3 shadow-sm">
                <h2 className="px-2 text-subtitle font-semibold text-foreground">{t("scores.title")}</h2>
                {scores}
              </section>
            )}
            {taught && !runs && <NamesHere controller={controller} />}
            {ask}
          </aside>
        </div>
      </div>
    );
  }

  // On a phone the top row is too small for a person's camera: it gets a corner of the stage,
  // except while a question or a turn to speak needs every bit of it.
  // A shared screen needs the whole stage too, and so do the learners' photos: their camera then stays in the top row.
  const floating =
    speakerName !== null && speakerSeen(controller) && moment !== "question" && moment !== "my_turn" && !screenShared(controller) && !wall;
  const bar = (
    <nav aria-label={t("header.progress")} className="flex shrink-0 items-stretch gap-1 border-t border-border bg-card px-2 pt-1 pb-safe">
      {!state.staff && taught && <HandButton controller={controller} compact />}
      {runs ? (
        <BarButton
          icon={<Faders size={24} />}
          label={t("bar.run")}
          hint={t("assist.title")}
          badge={waiting > 0 ? number(waiting) : null}
          active={controller.assist.floor === "mine"}
          onClick={() => setSheet("run")}
        />
      ) : (
        <BarButton
          icon={<ChatCircleDots size={24} />}
          label={t("bar.ask")}
          hint={t("doubts.title")}
          badge={waiting > 0 ? number(waiting) : null}
          onClick={() => setSheet("ask")}
        />
      )}
      {taught && <BarButton icon={<Ranking size={24} />} label={t("bar.scores")} hint={t("scores.title")} onClick={() => setSheet("scores")} />}
      {onLeave && <BarButton icon={<SignOut size={24} />} label={t("leave.action")} hint={t("leave.confirm")} onClick={onLeave} />}
    </nav>
  );
  if (flat) {
    // The board, or what is asked, has the whole height; everything else is beside it.
    return (
      <div className="flex h-full flex-col bg-canvas">
        <h1 className="sr-only">{details?.title ?? state.info?.title}</h1>
        {strips}
        <div className="flex min-h-0 flex-1">
          <main className="relative flex min-w-0 flex-1 flex-col">
            <ClassStage controller={controller} teacherName={teacherName} camera={null} runCamera={runs ? camera : null} edgeToEdge flat />
          </main>
          <aside className="flex w-56 shrink-0 flex-col border-s border-border bg-card">
            <div className="flex min-h-0 flex-1 items-start gap-2 p-2">
              <TeacherSpot controller={controller} teacherName={teacherName} size="tiny" />
              {asking ? (
                <WhoTeaches controller={controller} teacherName={teacherName} />
              ) : (
                <Caption controller={controller} teacherName={teacherName} className="h-full min-w-0 flex-1 text-caption" />
              )}
            </div>
            {bar}
          </aside>
        </div>
        {sheets}
      </div>
    );
  }
  return (
    <div className="flex h-full flex-col bg-canvas">
      <ClassHeader controller={controller} cameraInUse={camera.on} />
      {strips}
      <div className={cn("flex shrink-0 items-center gap-3 border-b border-border bg-card px-3 sm:px-5", asking ? "py-1" : "py-2")}>
        <TeacherSpot controller={controller} teacherName={teacherName} size={asking ? "tiny" : "small"} picture={!floating} />
        {asking ? (
          // Her words are the question below: the room goes to that.
          <WhoTeaches controller={controller} teacherName={teacherName} />
        ) : (
          <>
            <Caption
              controller={controller}
              teacherName={teacherName}
              // Three whole lines of each size: never the top half of a fourth.
              className="h-20 min-w-0 flex-1 py-1 text-body sm:py-px sm:text-subtitle"
            />
            {ownCamera && <OwnCameraThumb camera={camera} seen={controller.seen} />}
          </>
        )}
      </div>
      <main className="relative flex min-h-0 flex-1 flex-col">
        <ClassStage controller={controller} teacherName={teacherName} camera={ownCamera ? camera : null} runCamera={runs ? camera : null} edgeToEdge />
        {floating && (
          <SpeakerTile
            controller={controller}
            label
            className="absolute bottom-3 end-3 z-20 aspect-video w-40 rounded-xl shadow-md sm:w-56"
          />
        )}
      </main>
      {taught && !short && !asking && moment !== "my_turn" && (
        <ReactionButtons onReact={controller.react} className="shrink-0 justify-center border-t border-border bg-card py-0.5" />
      )}
      {bar}
      {sheets}
    </div>
  );
};
