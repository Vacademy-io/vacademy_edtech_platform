import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { createFileRoute, useNavigate } from "@tanstack/react-router";
import { useQueryClient } from "@tanstack/react-query";
import { cn } from "@/lib/utils";
import { LayoutContainer } from "@/components/common/layout-container/layout-container";
import { useSidebar } from "@/components/ui/sidebar";
import { useAudioPlayer } from "@/hooks/useAudioPlayer";
import { useSpatiusAvatar, type AvatarBoot, type AvatarDiag } from "@/hooks/useSpatiusAvatar";
import { BEGIN_CAP_MS, decideBegin, hasUserActivation } from "@/lib/tutorAudioGate";
import { useVoiceRecorder } from "@/hooks/useVoiceRecorder";
import { useTutorSocket, type TutorBoardOp, type TutorCheckEvent, type TutorPace, type TutorStateEvent } from "@/hooks/useTutorSocket";
import { Whiteboard } from "@/components/tutor/Whiteboard";
import { TutorSidebar, type TutorTopicItem } from "@/components/tutor/TutorSidebar";
import { TeacherAvatar } from "@/components/tutor/TeacherAvatar";
import { Sheet, SheetContent, SheetHeader, SheetTitle } from "@/components/ui/sheet";
import { ArrowLeft, ListBullets, Timer } from "@phosphor-icons/react";
import { MyButton } from "@/components/design-system/button";
import { TeacherPanel, type LessonStats, type TranscriptLine, type TutorPhase } from "@/components/tutor/TeacherPanel";
import { ActivenessCard } from "@/components/tutor/ActivenessCard";
import { AiSessionResultPanel, aiAttemptsLeft } from "@/components/tutor/AiSessionResultPanel";
import { useActiveness } from "@/hooks/useActiveness";
import {
  aiAttemptsExhaustedMessage,
  endTutorSession,
  getTutorAiResult,
  getTutorAvatarToken,
  getTutorChapterSlides,
  getTutorCourseOutline,
  getTutorDemoAvatarToken,
  isTutorLanguage,
  startTutorSession,
  TUTOR_LANGUAGE_NAME,
  type TutorAiResult,
  type TutorAiSession,
  type TutorChapterSlide,
  type TutorLanguage,
  type TutorOutlineChapter,
  type TutorStartResponse,
} from "@/services/tutor-api";
import { markSlideCompletion } from "@/services/study-library/tracking-api/mark-slide-completion";
import { submitTutorQuizActivity } from "@/services/tutor-api";
import { readTutorGuest, writeTutorGuest } from "@/lib/tutorGuest";
import { getTerminology } from "@/components/common/layout-container/sidebar/utils";
import { ContentTerms, SystemTerms } from "@/types/naming-settings";
import { aiUsageLimitMessage, claimAiUsageLimit } from "@/lib/ai-usage-limit-notify";

interface TutorSearch {
  courseId: string;
  packageSessionId: string;
  chapterId?: string;
  slideId?: string;
  subjectId?: string;
  moduleId?: string;
  /** AI session slides: handed back to the slide page when the learner returns. */
  levelId?: string;
  mode?: "text" | "voice";
  /** "1": the public guest lesson — session and token come from sessionStorage, nothing is written back. */
  demo?: string;
  /** The course page's tab (ALL / PROGRESS / COMPLETED), handed back when the lesson ends. */
  selectedTab?: string;
}

/** True for "1", the number 1, or a JSON-quoted "\"1\"" — see validateSearch below. */
export function isDemoFlag(value: unknown): boolean {
  if (value === 1) return true;
  return typeof value === "string" && value.replace(/^"|"$/g, "") === "1";
}

export const Route = createFileRoute("/study-library/courses/course-details/tutor/")({
  component: TutorPage,
  validateSearch: (search: Record<string, unknown>): TutorSearch => ({
    courseId: String(search.courseId ?? ""),
    packageSessionId: String(search.packageSessionId ?? ""),
    chapterId: search.chapterId ? String(search.chapterId) : undefined,
    slideId: search.slideId ? String(search.slideId) : undefined,
    subjectId: search.subjectId ? String(search.subjectId) : undefined,
    moduleId: search.moduleId ? String(search.moduleId) : undefined,
    levelId: search.levelId ? String(search.levelId) : undefined,
    mode: search.mode === "voice" ? "voice" : "text",
    // The router's default search stringifier JSON-encodes any value that is itself
    // valid JSON, so a client-side navigate emits demo="1" (quoted) while a
    // hand-written link carries demo=1, which parses to the number 1. Accept all forms.
    demo: isDemoFlag(search.demo) ? "1" : undefined,
    selectedTab: search.selectedTab ? String(search.selectedTab) : undefined,
  }),
});

type Disconnect = {
  reason: "lost" | "idle" | "limit" | "credits" | "usage" | "ended";
  /** `usage`: the localized AI-usage-limit sentence (replaces the generic text). */
  message?: string;
};

// The teacher "writes" a concept's elements one at a time while speaking,
// instead of dropping the whole board at once.
const REVEAL_MS = 900;
// Voice mode: a concept with no question does not stall on a button — the
// teacher pauses for a beat and carries on, unless the learner taps first.
const AUTO_CONTINUE_MS = 1500;
// AI sessions: the result is read after end_session has reached the server, and
// once more a moment later if the session still reads as active.
const AI_RESULT_DELAY_MS = 400;
const AI_RESULT_RETRY_MS = 1500;

const DISCONNECT_TEXT: Record<Disconnect["reason"], string> = {
  lost: "The connection to your teacher dropped.",
  idle: "The lesson paused because nothing happened for a while.",
  limit: "This lesson reached its time limit.",
  credits: "Your institute's lesson credits have run out for now.",
  usage: "You've reached your AI usage limit for now.",
  ended: "The lesson ended.",
};

/**
 * Learn with your teacher (design §6): a whiteboard the teacher fills in while
 * speaking, a check after each concept, and a sidebar with the boards of this
 * slide and the chapter's other slides. Progression inside a slide is the
 * server's; moving to the next slide is decided here, and completion is
 * written through the same call the slide viewer uses.
 */
function TutorPage() {
  const search = Route.useSearch();
  const navigate = useNavigate();
  const requestedVoice = search.mode === "voice";
  // AI session slides: a text-only one runs in text even when the link asked for voice.
  const [forceText, setForceText] = useState(false);
  const voiceMode = requestedVoice && !forceText;
  const queryClient = useQueryClient();

  const [boot, setBoot] = useState<TutorStartResponse | null>(null);
  const [fatal, setFatal] = useState<string | null>(null);
  // ── AI session slides (the start response carries `ai_session`) ──
  // Never set for a normal lesson or the public demo, so none of this shows there.
  const ai: TutorAiSession | null = isDemoFlag(search.demo) ? null : (boot?.ai_session ?? null);
  const aiRef = useRef<TutorAiSession | null>(null);
  aiRef.current = ai;
  /** Every attempt is used: the start call's message, shown instead of the lesson. */
  const [exhausted, setExhausted] = useState<string | null>(null);
  /** The attempt is over (last question, time limit, idle, or the learner's End). */
  const [aiOver, setAiOver] = useState(false);
  const [aiResult, setAiResult] = useState<TutorAiResult | null>(null);
  const [aiResultState, setAiResultState] = useState<"loading" | "ready" | "error">("loading");
  const aiEndedRef = useRef(false);
  const aiFetchSeq = useRef(0);
  const aiCompletedRef = useRef(false);
  const [notice, setNotice] = useState<string | null>(null);
  const [disconnected, setDisconnected] = useState<Disconnect | null>(null);
  const [phase, setPhase] = useState<TutorPhase>("connecting");
  const [state, setState] = useState<TutorStateEvent | null>(null);
  const [topics, setTopics] = useState<TutorTopicItem[]>([]);
  const [slideTitle, setSlideTitle] = useState("");
  const [boardOps, setBoardOps] = useState<TutorBoardOp[]>([]);
  const [liveOps, setLiveOps] = useState<TutorBoardOp[]>([]);
  const [boardKey, setBoardKey] = useState("b0");
  const [revealKey, setRevealKey] = useState(0);
  const [transcript, setTranscript] = useState<TranscriptLine[]>([]);
  const [check, setCheck] = useState<TutorCheckEvent | null>(null);
  const [awaiting, setAwaiting] = useState<"continue" | "answer" | "done" | null>(null);
  const [chapterSlides, setChapterSlides] = useState<TutorChapterSlide[]>([]);
  // Every chapter of the course: the rail and "Next" cross chapters with it.
  const [courseOutline, setCourseOutline] = useState<TutorOutlineChapter[]>([]);
  // Read by socket callbacks, which must see the latest list, not a stale render's.
  const courseSlidesRef = useRef<TutorChapterSlide[]>([]);
  const [speakOn, setSpeakOn] = useState(true);
  const speakOnRef = useRef(true);
  speakOnRef.current = speakOn;
  const [micOn, setMicOn] = useState(false);
  const [pace, setPace] = useState<TutorPace>("normal");
  const [language, setLanguage] = useState<TutorLanguage>("en");
  // Premium teacher avatar (Spatius): mounted when the course has one and the learner keeps it on.
  // Device reports go to the lesson summary; held until the socket is ready.
  const sendAvatarDiagRef = useRef<((d: AvatarDiag) => void) | null>(null);
  const pendingAvatarDiagRef = useRef<AvatarDiag[]>([]);
  const avatar = useSpatiusAvatar((d) => {
    if (sendAvatarDiagRef.current) sendAvatarDiagRef.current(d);
    else pendingAvatarDiagRef.current.push(d);
  });
  const [avatarOn, setAvatarOn] = useState(true);
  // A hidden face stops drawing; its CPU goes back to the lesson.
  useEffect(() => {
    avatar.setShown(avatarOn);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [avatarOn, avatar.ready]);
  const avatarContainerRef = useRef<HTMLDivElement | null>(null);
  const avatarBootedRef = useRef(false);
  const pendingAvatarRef = useRef<AvatarBoot | null>(null);
  // Wanted: a voice lesson on a course with a face, kept on. Active: painted and
  // unlocked, so narration goes through it; until then the speaker plays.
  const avatarWanted = voiceMode && avatarOn && !!boot?.avatar;
  const avatarShown = avatarWanted && !avatar.failed;
  const avatarActive = avatarShown && avatar.painted && avatar.activated;
  const avatarActiveRef = useRef(false);
  avatarActiveRef.current = avatarActive;
  // Speaker or face is chosen once per teacher turn, never mid-sentence.
  const turnRouteRef = useRef<{ turn?: number; viaAvatar: boolean }>({ viaAvatar: false });
  // Cold load (reload, direct link): the browser wants a tap before any audio.
  // The tap that opened the lesson from the course page already counts.
  const [needsTap, setNeedsTap] = useState(() => !hasUserActivation());
  const [gate, setGate] = useState(false);
  // The server holds the teacher's first words until this device says `begin`.
  const [readyAt, setReadyAt] = useState<number | null>(null);
  const begunRef = useRef(false);
  // Narration sync: the sentence being spoken and the elements written for it.
  const [sentence, setSentence] = useState<number | null>(null);
  const [focusIds, setFocusIds] = useState<string[]>([]);
  const [stats, setStats] = useState<LessonStats>({ asked: 0, correct: 0, streak: 0, best: 0 });
  // Phones: the outline lives in a bottom sheet instead of a left rail.
  const [outlineOpen, setOutlineOpen] = useState(false);
  // Phones: one pane at a time — the board, or the teacher's conversation.
  // A question or a nudge flips to the teacher so nothing is missed.
  // Voice lessons open on the Teacher pane: a display:none pane has no size, so
  // the face could never paint there and the voice always arrived first. The
  // first thing the teacher writes after the greeting flips it to the Board.
  const [phoneView, setPhoneView] = useState<"board" | "teacher">(voiceMode ? "teacher" : "board");
  const arrivalViewRef = useRef(voiceMode);
  // The opening warm-up question is open: phones stay on the Teacher pane until
  // her reply to it (kind 'warmup_ack') has been spoken, then flip to the Board.
  const warmupRef = useRef(false);
  // The warm-up just ended: the next board flips a phone back to the Board pane
  // when no audio turn will do it (text mode, or the speaker off).
  const afterWarmupRef = useRef(false);
  // This session runs natural teaching (the `ready` frame): only then are the
  // guess question and the warm-up question held for the card. Off, the
  // transcript behaves exactly as before.
  const [natural, setNatural] = useState(false);
  const naturalRef = useRef(false);
  // The open question (spoken + shown in the card); appended to the transcript with the answer.
  const pendingAskRef = useRef<TranscriptLine | null>(null);
  const flushAsk = (answer: string) => {
    const ask = pendingAskRef.current;
    pendingAskRef.current = null;
    setTranscript((prev) => [...prev, ...(ask ? [ask] : []), { role: "learner" as const, text: answer }]);
  };
  /** A held question closed with no answer (skipped, continued, silence): it still joins the history, in its place. */
  const closeHeldAsk = () => {
    const ask = pendingAskRef.current;
    pendingAskRef.current = null;
    if (ask) setTranscript((prev) => [...prev, ask]);
  };
  // Desktop: the outline folds to a thin strip so the board and the teacher get the width.
  const [outlineCollapsed, setOutlineCollapsed] = useState<boolean>(() => {
    try {
      return localStorage.getItem("tutor.outlineCollapsed") === "1";
    } catch {
      return false;
    }
  });
  const toggleOutline = () => {
    setOutlineCollapsed((v) => {
      try {
        localStorage.setItem("tutor.outlineCollapsed", v ? "0" : "1");
      } catch {
        /* private mode */
      }
      return !v;
    });
  };
  const currentSlideRef = useRef<string | null>(null);
  const sessionRef = useRef<string | null>(null);
  const boardCounter = useRef(0);
  const noticeTimer = useRef<ReturnType<typeof setTimeout> | null>(null);
  const bootSeq = useRef(0);

  // The app sidebar folds to its icon rail for the lesson and comes back on leave.
  const sidebar = useSidebar();
  useEffect(() => {
    const wasOpen = sidebar.open;
    if (wasOpen) sidebar.setOpen(false);
    return () => {
      if (wasOpen) sidebar.setOpen(true);
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  // ── progressive board reveal ──
  const revealQueueRef = useRef<TutorBoardOp[]>([]);
  const revealTimerRef = useRef<ReturnType<typeof setInterval> | null>(null);
  const stopReveal = useCallback(() => {
    if (revealTimerRef.current) {
      clearInterval(revealTimerRef.current);
      revealTimerRef.current = null;
    }
  }, []);
  const flushReveal = useCallback(() => {
    stopReveal();
    const rest = [...revealQueueRef.current, ...syncQueueRef.current];
    revealQueueRef.current = [];
    syncQueueRef.current = [];
    if (rest.length) setBoardOps((prev) => [...prev, ...rest]);
    setFocusIds([]);
  }, [stopReveal]);
  // Narration-synced reveal: elements carry the sentence (`say_index`) they
  // belong to and appear as that sentence starts playing.
  const syncQueueRef = useRef<TutorBoardOp[]>([]);
  const syncedRef = useRef(false);
  // The server's audio_end arrives when the last chunk is SENT, not played:
  // the board's tail is flushed when playback really ends.
  const flushPendingRef = useRef(false);
  // Questions asked in this slide (a Repeat or a reconnect re-sends the check).
  const askedRef = useRef<Set<string>>(new Set());
  const revealSynced = useCallback((upTo: number) => {
    const now: TutorBoardOp[] = [];
    const rest: TutorBoardOp[] = [];
    for (const op of syncQueueRef.current) {
      if ((typeof op.say_index === "number" ? op.say_index : 0) <= upTo) now.push(op);
      else rest.push(op);
    }
    syncQueueRef.current = rest;
    if (now.length) setBoardOps((prev) => [...prev, ...now]);
    setFocusIds(now.map((o) => String(o.id ?? "")).filter(Boolean));
    setSentence(upTo);
  }, []);
  const queueReveal = useCallback(
    (ops: TutorBoardOp[]) => {
      if (!ops.length) return;
      const synced = voiceMode && speakOn && ops.some((o) => typeof o.say_index === "number");
      syncedRef.current = synced;
      if (synced) {
        syncQueueRef.current.push(...ops);
        revealSynced(0);
        return;
      }
      // The first element lands with the narration; the rest write in one by one.
      const [first, ...rest] = ops;
      setBoardOps((prev) => [...prev, first as TutorBoardOp]);
      revealQueueRef.current.push(...rest);
      if (revealQueueRef.current.length && !revealTimerRef.current) {
        revealTimerRef.current = setInterval(() => {
          const op = revealQueueRef.current.shift();
          if (op) setBoardOps((prev) => [...prev, op]);
          if (!revealQueueRef.current.length) stopReveal();
        }, REVEAL_MS);
      }
    },
    [stopReveal, voiceMode, speakOn, revealSynced],
  );
  useEffect(() => () => stopReveal(), [stopReveal]);

  const showNotice = useCallback((m: string) => {
    setNotice(m);
    if (noticeTimer.current) clearTimeout(noticeTimer.current);
    noticeTimer.current = setTimeout(() => setNotice(null), 7000);
  }, []);

  // ── audio out ──
  const audioPlayer = useAudioPlayer();
  const chunksRef = useRef<Uint8Array[]>([]);
  // Each queued segment carries the sentence(s) it speaks, shown as it starts;
  // a `gap` entry is a beat of silence (before a question).
  const queueRef = useRef<Array<{ buf: ArrayBuffer | null; text: string; sentence?: number; gap?: number; turn?: number; endTurn?: number }>>([]);
  const segmentTextRef = useRef("");
  const segmentSentenceRef = useRef(0);
  // Teacher turns overlap (the next ai_text arrives while the last audio is
  // still playing): every bubble, segment and completion carries its turn.
  const turnSeqRef = useRef(0);
  const turnTextRef = useRef<Map<number, string>>(new Map());
  const teacherTextRef = useRef("");
  const drainingRef = useRef(false);
  // The server's phase for AFTER the current narration; applied when the
  // last queued segment finishes so the label never flips mid-sentence.
  const pendingPhaseRef = useRef<TutorPhase | null>(null);
  const turnEndedRef = useRef(false);
  const takeSegment = useCallback((): ArrayBuffer | null => {
    const chunks = chunksRef.current;
    chunksRef.current = [];
    if (!chunks.length) return null;
    const total = chunks.reduce((s, c) => s + c.length, 0);
    const out = new Uint8Array(total);
    let off = 0;
    for (const c of chunks) {
      out.set(c, off);
      off += c.length;
    }
    return out.buffer as ArrayBuffer;
  }, []);
  const audioBusy = () => voiceMode && speakOn && (drainingRef.current || queueRef.current.length > 0);
  const applyPhase = useCallback(
    (p: TutorPhase) => {
      if (voiceMode && speakOn && (drainingRef.current || queueRef.current.length > 0)) {
        pendingPhaseRef.current = p;
        return;
      }
      setPhase(p);
    },
    [voiceMode, speakOn],
  );
  /** Append spoken text to the bubble of its turn (voice mode). */
  const revealTeacherText = useCallback((text: string, turn?: number) => {
    if (!text) return;
    setTranscript((prev) => {
      let i = prev.length - 1;
      if (typeof turn === "number") {
        while (i >= 0 && !(prev[i]!.role === "teacher" && prev[i]!.turn === turn)) i -= 1;
      }
      const at = i >= 0 && prev[i]!.role === "teacher" ? i : -1;
      if (at < 0) return [...prev, { role: "teacher", text, turn }];
      const line = prev[at]!;
      const merged = line.text ? `${line.text} ${text}` : text;
      return [...prev.slice(0, at), { ...line, text: merged }, ...prev.slice(at + 1)];
    });
  }, []);
  /** The turn's audio is over: its bubble shows the whole line (drops any segment that failed to play). */
  const completeTeacherText = useCallback((turn?: number) => {
    const id = typeof turn === "number" ? turn : turnSeqRef.current;
    const full = turnTextRef.current.get(id) ?? teacherTextRef.current;
    if (!full) return;
    setTranscript((prev) => {
      let i = prev.length - 1;
      while (i >= 0 && !(prev[i]!.role === "teacher" && (prev[i]!.turn === id || prev[i]!.turn === undefined))) i -= 1;
      if (i < 0 || prev[i]!.text === full) return prev;
      return [...prev.slice(0, i), { ...prev[i]!, text: full }, ...prev.slice(i + 1)];
    });
  }, []);
  const drain = useCallback(async () => {
    if (drainingRef.current) return;
    drainingRef.current = true;
    try {
      while (queueRef.current.length) {
        const seg = queueRef.current.shift();
        if (!seg) continue;
        if (seg.gap) {
          await new Promise((r) => setTimeout(r, seg.gap));
          continue;
        }
        if (typeof seg.endTurn === "number") {
          completeTeacherText(seg.endTurn);
          // Phones: she has greeted the learner face to face; now the board.
          if (arrivalViewRef.current && !warmupRef.current) {
            arrivalViewRef.current = false;
            setPhoneView("board");
          }
          continue;
        }
        setPhase("speaking");
        revealTeacherText(seg.text, seg.turn);
        // The board writes the elements of this sentence as it is spoken.
        if (syncedRef.current && typeof seg.sentence === "number") revealSynced(seg.sentence);
        if (!seg.buf) continue;
        // The avatar plays the audio itself, lips in sync; otherwise the speaker
        // does. Decided at the first segment of a turn and held for the turn.
        if (turnRouteRef.current.turn !== seg.turn) turnRouteRef.current = { turn: seg.turn, viaAvatar: avatarActiveRef.current };
        try {
          if (turnRouteRef.current.viaAvatar) {
            try {
              await avatar.speak(seg.buf);
            } catch {
              // The face could not reopen its session: this line on the speaker.
              await audioPlayer.playAudio(seg.buf);
            }
          } else await audioPlayer.playAudio(seg.buf);
        } catch {
          /* autoplay blocked or decode error: keep going */
        }
      }
    } finally {
      drainingRef.current = false;
      if (turnEndedRef.current && !queueRef.current.length) {
        const next = pendingPhaseRef.current;
        pendingPhaseRef.current = null;
        setPhase((p) => (p === "speaking" ? (next ?? "idle") : next ?? p));
        completeTeacherText();
        if (flushPendingRef.current) {
          flushPendingRef.current = false;
          flushReveal();
          setRevealKey((k) => k + 1);
        }
      }
    }
  }, [audioPlayer, revealTeacherText, completeTeacherText, revealSynced, flushReveal, avatar]);
  /** Everything the teacher has not "written" yet lands now (voice mode: once the audio has played). */
  const settleBoard = useCallback(() => {
    if (voiceMode && speakOn) {
      if (drainingRef.current || queueRef.current.length) {
        flushPendingRef.current = true;
        return;
      }
      flushReveal();
      setRevealKey((k) => k + 1);
    }
    // Text mode: the 900 ms cadence and the diagram's own step timers finish by themselves.
  }, [voiceMode, speakOn, flushReveal]);
  const stopAudio = useCallback(() => {
    turnEndedRef.current = false;
    pendingPhaseRef.current = null;
    flushPendingRef.current = false;
    queueRef.current = [];
    chunksRef.current = [];
    audioPlayer.stop();
    avatar.interrupt();
    completeTeacherText();
    // A barge-in: whatever the narration had not written yet lands now.
    flushReveal();
    setRevealKey((k) => k + 1);
  }, [audioPlayer, completeTeacherText, flushReveal, avatar]);

  // ── socket ──
  const socket = useTutorSocket({
    getToken: () => guestRef.current?.token,
    onReady: (ev) => {
      // Controls stay inert until `begin`: the teacher has not started, and
      // a tap now would only race the opening.
      setReadyAt(Date.now());
      sendAvatarDiagRef.current = socket.sendAvatarDiag;
      pendingAvatarDiagRef.current.splice(0).forEach((d) => socket.sendAvatarDiag(d));
      setDisconnected(null);
      if (typeof ev.pace === "string") setPace(ev.pace as TutorPace);
      if (isTutorLanguage(ev.language)) setLanguage(ev.language);
      if (Array.isArray(ev.topics)) setTopics(ev.topics as TutorTopicItem[]);
      if (typeof ev.slide_title === "string") setSlideTitle(ev.slide_title);
      naturalRef.current = ev.natural === true;
      setNatural(ev.natural === true);
    },
    onLesson: (ev) => {
      setTopics(ev.topics);
      setSlideTitle(ev.slide_title || "");
      currentSlideRef.current = ev.slide_id;
    },
    onState: (ev) => {
      setState(ev);
      if (isTutorLanguage(ev.language)) setLanguage(ev.language);
      if (ev.phase === "await_answer" || ev.phase === "remediate" || ev.phase === "revisit" || ev.phase === "predict") applyPhase("question");
      else if (ev.phase === "media_task") applyPhase("media");
      else if (ev.phase === "slide_done") applyPhase("done");
    },
    onBoard: (ops, clear, live, _topicId, replay) => {
      // Muted voice lesson: no audio turn will end, so flip on the first board.
      if (arrivalViewRef.current && begunRef.current && ops.length > 0 && !speakOnRef.current) {
        arrivalViewRef.current = false;
        setPhoneView("board");
      }
      if (live) {
        setLiveOps(ops);
        return;
      }
      // A board means the warm-up (if any) is over. Phones go back to the
      // Board for it; with the speaker on, the end of her reply's audio does that.
      if (ops.length > 0) {
        warmupRef.current = false;
        if (afterWarmupRef.current) {
          afterWarmupRef.current = false;
          if (!(voiceMode && speakOnRef.current)) setPhoneView("board");
        }
      }
      // A new concept's elements retire the previous turn's highlights.
      setLiveOps([]);
      if (clear) {
        stopReveal();
        revealQueueRef.current = [];
        syncQueueRef.current = [];
        syncedRef.current = false;
        setSentence(null);
        setFocusIds([]);
        boardCounter.current += 1;
        setBoardKey(`b${boardCounter.current}`);
        setBoardOps([]);
        return;
      }
      if (replay) setBoardOps((prev) => [...prev, ...ops]);
      else queueReveal(ops);
    },
    onAiText: (text, meta) => {
      // Its audio follows: reopen a parked avatar session meanwhile.
      if (voiceMode && speakOn && avatarActiveRef.current) avatar.wake();
      turnEndedRef.current = false;
      teacherTextRef.current = text;
      const turn = ++turnSeqRef.current;
      turnTextRef.current.set(turn, text);
      if (turnTextRef.current.size > 20) turnTextRef.current.delete(turnTextRef.current.keys().next().value as number);
      const line: TranscriptLine = { role: "teacher", text: voiceMode && speakOn ? "" : text, kind: meta.kind, score: meta.score ?? null, cleared: meta.cleared, turn };
      // The question is shown ONCE: while it is open it lives in the check
      // card (with its options); it joins the transcript when the learner
      // answers, so the history still reads as a conversation.
      // Natural teaching: 'predict' is the teacher's REPLY to a guess, not a
      // question, so the guess question ('predict_ask') and the warm-up
      // question are held instead. Off, the held kinds stay as they always were.
      const held = naturalRef.current
        ? meta.kind === "ask" || meta.kind === "revisit_ask" || meta.kind === "predict_ask" || meta.kind === "warmup_ask"
        : meta.kind === "ask" || meta.kind === "revisit_ask" || meta.kind === "predict";
      if (naturalRef.current) {
        const heldKind = pendingAskRef.current?.kind;
        // Her reply ends the warm-up; a new explanation ends an unanswered guess.
        // An unanswered question joins the history before what follows it.
        if (meta.kind === "warmup_ack") {
          warmupRef.current = false;
          afterWarmupRef.current = true;
          if (heldKind === "warmup_ask") closeHeldAsk();
        } else if (heldKind === "predict_ask" && (meta.kind === "teach" || meta.kind === "media_task")) {
          closeHeldAsk();
        }
      }
      if (held) {
        pendingAskRef.current = { ...line, text };
        return;
      }
      // The bubble fills sentence by sentence as the audio plays (voice mode).
      setTranscript((prev) => [...prev, line]);
      if (!(voiceMode && speakOn)) setPhase("idle");
      // The warm-up is ungraded: its coaching line is not a nudge on a question.
      if (meta.kind === "nudge" && !warmupRef.current) activeness.markNudged();
      // Scoreboard: a verdict on a check, a cleared revisit, a miss.
      const k = meta.kind;
      const score = typeof meta.score === "number" ? meta.score : null;
      if (k === "evaluate" || (k === "revisit_verdict" && meta.cleared)) {
        setStats((s) => ({ ...s, correct: s.correct + 1, streak: s.streak + 1, best: Math.max(s.best, s.streak + 1) }));
      } else if ((k === "remediate" || k === "revisit_verdict") && (score ?? 0) < 0.7) {
        setStats((s) => ({ ...s, streak: 0 }));
      }
    },
    onSegmentText: (text, index, count) => {
      segmentTextRef.current = text;
      segmentSentenceRef.current = index + Math.max(1, count) - 1;
    },
    onBeat: (ms) => {
      if (voiceMode && speakOn) queueRef.current.push({ buf: null, text: "", gap: ms });
    },
    onPace: (p) => setPace(p),
    onAudioChunk: (b64) => {
      if (!speakOn) return;
      const bin = atob(b64);
      const bytes = new Uint8Array(bin.length);
      for (let i = 0; i < bin.length; i++) bytes[i] = bin.charCodeAt(i);
      chunksRef.current.push(bytes);
    },
    onAudioSegmentEnd: () => {
      const seg = takeSegment();
      const text = segmentTextRef.current;
      segmentTextRef.current = "";
      const sentenceIdx = segmentSentenceRef.current;
      if (seg) {
        queueRef.current.push({ buf: seg, text, sentence: sentenceIdx, turn: turnSeqRef.current });
        void drain();
      } else {
        // No audio for this sentence (engine hiccup): still show the words.
        revealTeacherText(text, turnSeqRef.current);
        if (syncedRef.current) revealSynced(sentenceIdx);
      }
    },
    onAudioEnd: () => {
      // Whatever the teacher has not "written" yet lands once the audio has played.
      settleBoard();
      turnEndedRef.current = true;
      const seg = takeSegment();
      if (seg) queueRef.current.push({ buf: seg, text: segmentTextRef.current, sentence: segmentSentenceRef.current, turn: turnSeqRef.current });
      segmentTextRef.current = "";
      // The bubble completes when ITS audio is over, in queue order.
      if (voiceMode && speakOn) queueRef.current.push({ buf: null, text: "", endTurn: turnSeqRef.current });
      if (drainingRef.current || queueRef.current.length) {
        void drain();
      } else {
        completeTeacherText();
        const next = pendingPhaseRef.current;
        pendingPhaseRef.current = null;
        setPhase((p) => (p === "speaking" ? (next ?? "idle") : next ?? p));
      }
    },
    onCheck: (ev) => {
      setPhoneView("teacher");
      settleBoard();
      setCheck(ev);
      setAwaiting("answer");
      applyPhase("question");
      warmupRef.current = !!ev.warmup;
      // Revisits re-ask a concept; predictions and the warm-up are guesses; a
      // Repeat or a reconnect re-sends the same check: none counts as a new question.
      const key = ev.concept_id || "";
      if (!ev.warmup && !ev.predict && !ev.revisit && !ev.remediation && key && !askedRef.current.has(key)) {
        askedRef.current.add(key);
        setStats((s) => ({ ...s, asked: s.asked + 1 }));
      }
    },
    onAwait: (what) => {
      setAwaiting(what);
      if (what === "answer") applyPhase("question");
      else if (what === "done") applyPhase("media");
      else applyPhase("idle");
    },
    onTranscriptFinal: (text) => {
      if (text) flushAsk(text);
      setPhase("thinking");
    },
    onSlideDone: async (ev) => {
      setPhase("done");
      setAwaiting(null);
      setCheck(null);
      // AI session: the attempt ends here with its result. The slide is complete
      // only when the session is unscored or this attempt passed.
      const aiNow = aiRef.current;
      if (aiNow) {
        aiEndedRef.current = true;
        setAiOver(true);
        if (ev.ai_result) {
          aiFetchSeq.current += 1;
          setAiResult(ev.ai_result);
          setAiResultState("ready");
        } else {
          // No result on the frame: close the attempt and ask for it.
          setAiResultState("loading");
          socket.sendEndSession();
          window.setTimeout(() => void loadAiResult(), AI_RESULT_DELAY_MS);
        }
        if (!aiNow.scored || ev.ai_result?.passed === true) await markAiComplete(ev.slide_id);
        return;
      }
      const slideType = currentSlideType();
      const current = courseSlidesRef.current.find((s) => s.slide_id === ev.slide_id);
      // The slide's own chapter first: after moving to another chapter from the
      // rail, the chapter in the URL is the one the lesson STARTED in.
      const ids = {
        chapterId: current?.chapter_id || search.chapterId || undefined,
        moduleId: current?.module_id || search.moduleId || undefined,
        subjectId: current?.subject_id || search.subjectId || undefined,
      };
      try {
        if (slideType === "QUIZ" || (ev.quiz_results?.length ?? 0) > 0) {
          // A quiz is completed through its activity log (the tracking
          // service rejects a manual mark); the server graded each answer.
          if (isDemo) return;
          await submitTutorQuizActivity({
            slideId: ev.slide_id, packageSessionId: search.packageSessionId, ...ids,
            results: ev.quiz_results ?? [],
          });
        } else {
          if (!isDemo) await markSlideCompletion({
            slideId: ev.slide_id,
            slideType,
            ...ids,
            packageSessionId: search.packageSessionId,
            completed: true,
          });
        }
      } catch {
        showNotice("Your progress for this slide could not be saved right now.");
      }
    },
    onSummary: () => {
      setPhase("done");
    },
    onEnded: (reason) => {
      stopAudio();
      const next: Disconnect = { reason: reason === "idle" || reason === "limit" || reason === "credits" ? reason : "ended" };
      // A usage-limit frame already said why; a trailing `ended` must not overwrite it.
      setDisconnected((d) => (d?.reason === "usage" ? d : next));
      setPhase("idle");
      // AI session: the attempt is over, so the result takes the place of "Continue".
      if (aiRef.current) finishAiAttempt(0);
    },
    onUsageLimit: (body) => {
      stopAudio();
      setDisconnected({ reason: "usage", message: aiUsageLimitMessage(body) });
      setPhase("idle");
      // The server closes right after this frame; if it has not within a
      // moment, close our side so nothing keeps running (no reconnect offered).
      const seq = bootSeq.current;
      window.setTimeout(() => {
        if (bootSeq.current === seq) socket.disconnect();
      }, 1500);
    },
    onError: (m, isFatal) => {
      if (isFatal) setFatal(m);
      else {
        showNotice(m);
        setPhase((p) => (p === "thinking" ? "idle" : p));
      }
    },
    onClose: () => {
      setPhase((p) => (p === "done" ? p : "idle"));
      setDisconnected((d) => d ?? { reason: "lost" });
    },
  });

  // ── activeness (opt-in camera, on-device) ──
  // Stepping away pauses the teacher: what she was saying stops here, and the
  // server says she will wait. Back in front of the camera, she picks up again.
  const activeness = useActiveness({
    active: readyAt !== null && !disconnected && phase !== "connecting" && phase !== "done",
    speaking: phase === "speaking",
    // The ungraded warm-up is not a question for the activeness meter.
    questionOpen: awaiting === "answer" && !check?.warmup,
    onPresence: (present) => {
      // Cut off mid-speech: the server is told, so she repeats what was missed.
      const cut = !present && phase === "speaking";
      if (cut) stopAudio();
      socket.sendPresence(present, cut);
    },
    onReport: (report) => socket.sendActiveness({ ...report }),
  });

  const currentSlideType = () =>
    courseSlidesRef.current.find((s) => s.slide_id === currentSlideRef.current)?.source_type || "DOCUMENT";

  // ── AI session: result and completion ──
  /** Written once per page visit, through the same call the slide viewer uses. */
  const markAiComplete = async (slideId: string) => {
    if (aiCompletedRef.current || !slideId) return;
    aiCompletedRef.current = true;
    const current = courseSlidesRef.current.find((s) => s.slide_id === slideId);
    const chapterId = current?.chapter_id || search.chapterId || undefined;
    try {
      await markSlideCompletion({
        slideId,
        slideType: currentSlideType(),
        chapterId,
        moduleId: current?.module_id || search.moduleId || undefined,
        subjectId: current?.subject_id || search.subjectId || undefined,
        packageSessionId: search.packageSessionId,
        completed: true,
      });
      // The slide page the learner returns to reads its ticks from this list.
      if (chapterId) void queryClient.invalidateQueries({ queryKey: ["slides", chapterId] });
    } catch {
      aiCompletedRef.current = false;
      showNotice("Your progress for this slide could not be saved right now.");
    }
  };
  /** The result of an attempt that ended without `slide_done`; the session must already be ended. */
  const loadAiResult = async () => {
    const id = sessionRef.current;
    if (!id) return;
    const seq = ++aiFetchSeq.current;
    setAiResultState("loading");
    try {
      let r = await getTutorAiResult(id);
      if (String(r.status).toUpperCase() === "ACTIVE") {
        // The socket's end_session has not landed yet: ask once more.
        await new Promise((resolve) => window.setTimeout(resolve, AI_RESULT_RETRY_MS));
        if (seq !== aiFetchSeq.current) return;
        r = await getTutorAiResult(id);
      }
      if (seq !== aiFetchSeq.current) return;
      setAiResult(r.result ?? null);
      setAiResultState("ready");
      // An early ending completes the slide only on a pass; an unscored one
      // completes when it is finished (slide_done), not when it is cut short.
      if (r.result?.scored && r.result.passed === true) void markAiComplete(currentSlideRef.current || search.slideId || "");
    } catch {
      if (seq === aiFetchSeq.current) setAiResultState("error");
    }
  };
  /** The attempt ended without `slide_done`: show the result panel and fetch what it shows. */
  const finishAiAttempt = (delayMs: number) => {
    if (aiEndedRef.current) return;
    aiEndedRef.current = true;
    setAiOver(true);
    setPhase("done");
    setAwaiting(null);
    setCheck(null);
    setAiResultState("loading");
    window.setTimeout(() => void loadAiResult(), delayMs);
  };

  // ── mic ──
  const recorder = useVoiceRecorder({
    onAudioChunk: (b64) => socket.sendAudioChunk(b64),
    onSilenceStop: () => {
      finishRecording();
    },
    onNoSpeech: () => {
      recorder.stopRecording();
      setMicOn(false);
      socket.sendAudioDiscard();
      setPhase("idle");
    },
    // How long a pause ends the answer. Two seconds cut students off mid-thought;
    // open questions (explain it, tell your story, give your introduction) get
    // the longest allowance, quick picks a shorter one. Tapping Done always
    // sends at once.
    silenceTimeout: check?.check_type === "open" ? 5000 : 3500,
    maxWaitForSpeechMs: 15000,
  });
  // MediaRecorder flushes its last chunk AFTER stop() returns; sending
  // audio_end at once would leave that tail in the server buffer, where it
  // corrupts the next recording's header (every second recording failed).
  const AUDIO_END_DELAY_MS = 400;
  const finishRecording = () => {
    const mime = recorder.mimeType;
    recorder.stopRecording();
    setMicOn(false);
    if (!recorder.hadSpeech()) {
      // A stray press or a quiet room: nothing to transcribe.
      socket.sendAudioDiscard();
      setPhase("idle");
      showNotice("I didn't catch anything. Tap the button and speak when you're ready.");
      return;
    }
    setPhase("thinking");
    window.setTimeout(() => socket.sendAudioEnd(mime), AUDIO_END_DELAY_MS);
  };
  const toggleMic = async () => {
    if (disconnected) return;
    if (micOn) {
      finishRecording();
      return;
    }
    // Barge-in: nothing queued may keep talking into the open microphone,
    // and nothing stale may sit in the server's audio buffer.
    stopAudio();
    socket.sendInterrupt();
    socket.sendAudioDiscard();
    const ok = await recorder.startRecording();
    if (ok) {
      setMicOn(true);
      setPhase("listening");
    } else {
      showNotice("The microphone could not be started. Check the browser's microphone permission.");
    }
  };

  // The server meters the avatar only while the learner's device shows it.
  useEffect(() => {
    if (!boot?.avatar) return;
    socket.sendConfig({ avatar: avatarActive });
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [avatarActive]);
  // Unlock the face's audio and connect its motion session as soon as the view
  // exists — in parallel with the first paint, not after it (that serialised
  // 2-3 s of a silent face). No second tap when the document already has user
  // activation; otherwise the gate asks for one.
  useEffect(() => {
    if (!avatarShown || !avatar.ready || avatar.activated || needsTap) return;
    void avatar.activate().then((ok) => {
      if (!ok) setNeedsTap(true);
    });
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [avatarShown, avatar.ready, avatar.activated, needsTap]);
  // Opening: the server keeps the teacher quiet until this device can show and
  // play her — or until the cap, so a slow face never holds the lesson.
  useEffect(() => {
    if (readyAt === null || begunRef.current) return;
    const decide = () => {
      if (begunRef.current) return;
      const d = decideBegin({
        avatarWanted, painted: avatar.painted, activated: avatar.activated, failed: !!avatar.failed, needsTap,
        sinceReadyMs: Date.now() - readyAt,
      });
      if (d === "gate") {
        setGate(true);
        return;
      }
      if (d === "now") {
        begunRef.current = true;
        setGate(false);
        setPhase("idle");
        socket.sendBegin();
        // The demo clock counts from the first words, not from the download.
        if (guestRef.current) setDemoLeft((v) => (v === null ? (guestRef.current?.minutes ?? 10) * 60 : v));
        // AI session: the attempt's clock, counted the same way (a reconnect keeps it running).
        const aiMinutes = aiRef.current?.max_minutes ?? 0;
        if (aiMinutes > 0) setAiLeft((v) => (v === null ? aiMinutes * 60 : v));
      }
    };
    decide();
    const t = window.setTimeout(decide, Math.max(0, BEGIN_CAP_MS - (Date.now() - readyAt)) + 20);
    return () => window.clearTimeout(t);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [readyAt, avatarWanted, avatar.painted, avatar.activated, avatar.failed, needsTap]);
  // The one tap a cold load needs: unlock inside the gesture, then begin.
  const onGateTap = async () => {
    if (avatarShown && avatar.ready) await avatar.activate();
    setNeedsTap(false);
    setGate(false);
  };
  // Mount the face as soon as its container exists; the token request is
  // already in flight and SDK init overlaps it.
  useEffect(() => {
    const pending = pendingAvatarRef.current;
    const container = avatarContainerRef.current;
    if (!pending || !container || avatarBootedRef.current) return;
    avatarBootedRef.current = true;
    void avatar.mount(pending, container);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [boot?.avatar, voiceMode]);

  // Voice mode: after the audio of a no-question concept (or a topic summary)
  // has finished, continue by itself. Any tap — the mic, Doubt, typing — changes
  // `awaiting`/`micOn`/`phase` and cancels the timer. Never while the camera
  // says the learner stepped away: the teacher is waiting for them to return.
  useEffect(() => {
    if (!voiceMode || awaiting !== "continue" || phase !== "idle" || micOn || !!disconnected || activeness.away) return;
    const t = window.setTimeout(() => {
      setAwaiting(null);
      socket.sendContinue();
    }, AUTO_CONTINUE_MS);
    return () => window.clearTimeout(t);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [voiceMode, awaiting, phase, micOn, disconnected, activeness.away]);

  // ── boot (also used by Reconnect: the server resumes from the saved pointer) ──
  const isDemo = search.demo === "1";
  const guestRef = useRef(isDemo ? readTutorGuest() : null);
  // Public demo: a visible clock, counted from the moment the lesson opens.
  const [demoLeft, setDemoLeft] = useState<number | null>(null);
  useEffect(() => {
    if (demoLeft === null || demoLeft <= 0) return;
    const t = setInterval(() => setDemoLeft((v) => (v === null ? v : Math.max(0, v - 1))), 1000);
    return () => clearInterval(t);
  }, [demoLeft !== null && demoLeft > 0]);
  const demoClock = demoLeft === null ? undefined : `${Math.floor(demoLeft / 60)}:${String(demoLeft % 60).padStart(2, "0")}`;
  // AI session: time left in this attempt. Display only — the server ends the attempt at the limit.
  const [aiLeft, setAiLeft] = useState<number | null>(null);
  const aiTicking = aiLeft !== null && aiLeft > 0 && !aiOver;
  useEffect(() => {
    if (!aiTicking) return;
    const t = setInterval(() => setAiLeft((v) => (v === null ? v : Math.max(0, v - 1))), 1000);
    return () => clearInterval(t);
  }, [aiTicking]);
  const aiClock = aiLeft === null ? undefined : `${Math.floor(aiLeft / 60)}:${String(aiLeft % 60).padStart(2, "0")}`;

  const bootSession = useCallback(async () => {
    const seq = ++bootSeq.current;
    setFatal(null);
    setExhausted(null);
    setDisconnected(null);
    setPhase("connecting");
    begunRef.current = false;
    setReadyAt(null);
    setGate(false);
    try {
      const [b, slides, outlineRes] = await Promise.all([
        isDemo
          ? (guestRef.current ? Promise.resolve(guestRef.current.boot) : Promise.reject(new Error("Your free lesson has expired. Start again from tutezy.ai.")))
          : startTutorSession({ packageSessionId: search.packageSessionId, slideId: search.slideId, mode: requestedVoice ? "VOICE" : "TEXT" }),
        search.chapterId && !isDemo ? getTutorChapterSlides(search.chapterId, search.packageSessionId) : Promise.resolve([]),
        // Optional: without it the rail falls back to this chapter's slides.
        !isDemo && search.packageSessionId
          ? getTutorCourseOutline(search.packageSessionId).catch(() => [] as TutorOutlineChapter[])
          : Promise.resolve([] as TutorOutlineChapter[]),
      ]);
      if (seq !== bootSeq.current) {
        // The page moved on while the request was in flight: close what we opened.
        void endTutorSession(b.tutor_session_id);
        return;
      }
      // AI session on a text-only slide: the server answers TEXT whatever the link asked.
      const textForced = !isDemo && requestedVoice && !!b.ai_session && b.mode === "TEXT";
      if (textForced) {
        setForceText(true);
        arrivalViewRef.current = false;
        setPhoneView("board");
      }
      setBoot(b);
      setTopics(b.topics ?? []);
      setSlideTitle(b.slide_title || "");
      setChapterSlides(slides);
      setCourseOutline(outlineRes);
      currentSlideRef.current = b.slide_id;
      sessionRef.current = b.tutor_session_id;
      socket.connect(b.socket_path);
      // Premium avatar: the session token is requested now, in parallel with
      // the socket; the face mounts once its card is in the DOM. The lesson
      // carries on with plain audio if any step fails.
      if (b.avatar && requestedVoice && !textForced && !avatarBootedRef.current && !pendingAvatarRef.current) {
        const tok = guestRef.current
          ? getTutorDemoAvatarToken(b.tutor_session_id, guestRef.current.token)
          : getTutorAvatarToken(b.tutor_session_id);
        tok.catch(() => undefined);
        pendingAvatarRef.current = {
          provider: "spatius",
          app_id: b.avatar.app_id,
          avatar_id: b.avatar.avatar_id,
          session_token: tok.then((t) => t.session_token),
        };
      }
    } catch (e: unknown) {
      if (seq !== bootSeq.current) return;
      const usageLimit = claimAiUsageLimit(e);
      if (usageLimit) {
        setFatal(aiUsageLimitMessage(usageLimit));
        return;
      }
      // AI session with every attempt used (409): its own screen, not the generic error.
      const used = isDemo ? null : aiAttemptsExhaustedMessage(e);
      if (used) {
        setExhausted(used);
        return;
      }
      // `detail` is a string for every other error (an object only for the case above).
      const detail = (e as { response?: { data?: { detail?: unknown } } })?.response?.data?.detail;
      const msg = typeof detail === "string" ? detail : "";
      setFatal(msg || (e instanceof Error ? e.message : "Could not start the tutor"));
    }
    // `requestedVoice`, not `voiceMode`: a forced-text session must not boot twice.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [search.packageSessionId, search.slideId, search.chapterId, requestedVoice]);

  useEffect(() => {
    void bootSession();
    return () => {
      bootSeq.current += 1;
      socket.disconnect();
      if (sessionRef.current) void endTutorSession(sessionRef.current);
      sessionRef.current = null;
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [bootSession]);

  const reconnect = () => {
    stopAudio();
    syncedRef.current = false;
    setSentence(null);
    setTranscript([]);
    setCheck(null);
    warmupRef.current = false;
    afterWarmupRef.current = false;
    setAwaiting(null);
    setLiveOps([]);
    void bootSession();
  };

  const nextSlides = useMemo(
    () => chapterSlides.map((s) => ({ ...s, current: s.slide_id === (state?.slide_id ?? boot?.slide_id) })),
    [chapterSlides, state?.slide_id, boot?.slide_id],
  );
  // The whole course in order, each slide carrying its chapter lineage; falls
  // back to this chapter's slides when the outline is unavailable.
  const courseSlides = useMemo<TutorChapterSlide[]>(
    () =>
      courseOutline.length > 0
        ? courseOutline.flatMap((ch) =>
            ch.slides.map((sl) => ({ ...sl, plan_id: null, chapter_id: ch.chapter_id, module_id: ch.module_id, subject_id: ch.subject_id })),
          )
        : chapterSlides,
    [courseOutline, chapterSlides],
  );
  courseSlidesRef.current = courseSlides;
  // "Next" continues into the next chapter instead of stopping at the chapter's end.
  const nextTeachable = useMemo(() => {
    const idx = courseSlides.findIndex((s) => s.slide_id === (state?.slide_id ?? boot?.slide_id));
    return courseSlides.slice(idx + 1).find((s) => s.teachable) || null;
  }, [courseSlides, state?.slide_id, boot?.slide_id]);

  const goToSlide = (slideId: string) => {
    // An AI session is one slide, one attempt: it never moves on to another slide.
    if (aiRef.current) return;
    stopAudio();
    stopReveal();
    revealQueueRef.current = [];
    syncQueueRef.current = [];
    syncedRef.current = false;
    setSentence(null);
    askedRef.current = new Set();
    setStats({ asked: 0, correct: 0, streak: 0, best: 0 });
    currentSlideRef.current = slideId;
    setTranscript([]);
    setCheck(null);
    warmupRef.current = false;
    afterWarmupRef.current = false;
    setAwaiting(null);
    setLiveOps([]);
    socket.sendNextSlide(slideId);
  };

  /** Where "Back to course" lands: the course page, or — for an AI session — the slide it was opened from. */
  const backToCourse = () => {
    const fromAiSlide = !isDemo && (!!aiRef.current || !!exhausted);
    if (fromAiSlide && search.slideId && search.chapterId && search.moduleId && search.subjectId) {
      navigate({
        to: "/study-library/courses/course-details/subjects/modules/chapters/slides",
        search: {
          courseId: search.courseId, levelId: search.levelId, subjectId: search.subjectId, moduleId: search.moduleId,
          chapterId: search.chapterId, slideId: search.slideId, sessionId: search.packageSessionId,
        } as never,
      });
      return;
    }
    navigate({
      to: "/study-library/courses/course-details",
      search: { courseId: search.courseId, packageSessionId: search.packageSessionId, selectedTab: search.selectedTab } as never,
    });
  };

  const endAndLeave = () => {
    stopAudio();
    activeness.flush();
    socket.sendEndSession();
    setTimeout(() => {
      if (isDemo) {
        const g = guestRef.current;
        writeTutorGuest(null);
        if (g?.returnTo) {
          // Studio lesson: back to the stall screen's closing page for this lesson.
          navigate({ to: g.returnTo, search: { done: g.topicKey, t: g.title, s: g.builtInSeconds ? String(g.builtInSeconds) : undefined } as never });
          return;
        }
        navigate({ to: "/try", search: { done: "1" } as never });
        return;
      }
      backToCourse();
    }, 400);
  };

  // ── AI session: End, Try again ──
  /** The learner's End: the attempt closes and its result is shown; leaving is a second step. */
  const endAiAttempt = () => {
    stopAudio();
    activeness.flush();
    socket.sendEndSession();
    finishAiAttempt(AI_RESULT_DELAY_MS);
  };
  /** A fresh attempt on the same slide: the old session is closed first so the server does not resume it. */
  const retryAiSession = async () => {
    const old = sessionRef.current;
    sessionRef.current = null;
    bootSeq.current += 1;
    aiFetchSeq.current += 1;
    stopAudio();
    stopReveal();
    socket.disconnect();
    revealQueueRef.current = [];
    syncQueueRef.current = [];
    syncedRef.current = false;
    pendingAskRef.current = null;
    warmupRef.current = false;
    afterWarmupRef.current = false;
    askedRef.current = new Set();
    aiEndedRef.current = false;
    setAiOver(false);
    setAiLeft(null);
    setAiResult(null);
    setAiResultState("loading");
    setState(null);
    setStats({ asked: 0, correct: 0, streak: 0, best: 0 });
    setSentence(null);
    setFocusIds([]);
    setTranscript([]);
    setCheck(null);
    setAwaiting(null);
    setLiveOps([]);
    boardCounter.current += 1;
    setBoardKey(`b${boardCounter.current}`);
    setBoardOps([]);
    arrivalViewRef.current = voiceMode;
    setPhoneView(voiceMode ? "teacher" : "board");
    setPhase("connecting");
    if (old) await endTutorSession(old);
    void bootSession();
  };

  const title = slideTitle || courseSlides.find((s) => s.slide_id === (state?.slide_id ?? boot?.slide_id))?.title || "Lesson";
  // Studio (stall kiosk): nobody is there to press Done. When the lesson is
  // over — finished, timed out or ended — the screen moves on by itself.
  const studioReturn = isDemo && !!guestRef.current?.returnTo;
  const studioOver = studioReturn && (phase === "done" || (!!disconnected && disconnected.reason !== "lost"));
  useEffect(() => {
    if (!studioOver) return;
    // Let the teacher finish her last line: leave after four quiet seconds.
    let quiet = 0;
    const t = window.setInterval(() => {
      if (drainingRef.current || queueRef.current.length) {
        quiet = 0;
        return;
      }
      quiet += 1;
      if (quiet >= 4) {
        window.clearInterval(t);
        endAndLeave();
      }
    }, 1000);
    return () => window.clearInterval(t);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [studioOver]);
  const progress = state?.progress ?? boot?.progress ?? { done: 0, total: 1, percent: 0 };
  const lessonOver = phase === "done" && !audioBusy();
  const courseWord = getTerminology(ContentTerms.Course, SystemTerms.Course).toLocaleLowerCase();
  // AI session: the result waits for the teacher's closing words, then takes the board's place.
  const aiPanel = !!ai && aiOver && !audioBusy();
  // Phones show one pane at a time: the result must be the one on screen.
  useEffect(() => {
    if (aiPanel) setPhoneView("board");
  }, [aiPanel]);
  // Interview and oral quiz are conversations: the teacher gets the wide column.
  // Role-play too, but its board carries the phrases to use, so it keeps more room there.
  const talkFirst = ai?.mode === "interview" || ai?.mode === "quiz" || ai?.mode === "roleplay";
  const boardWidth = ai?.mode === "roleplay" ? "lg:w-5/12 lg:flex-none" : "lg:w-80 lg:flex-none xl:w-96";
  // "Step N of M" for the AI-session header, from the progress the rail used to show.
  const aiStepTotal = Math.max(1, progress.total);
  const aiStep = Math.min(progress.done + 1, aiStepTotal);
  /** AI session: leaving mid-attempt closes the attempt and shows its result first; after that it leaves. */
  const aiBack = ai && !aiOver ? endAiAttempt : endAndLeave;

  // Kept below every hook: an early return above one would change the hook order.
  if (exhausted) {
    return (
      <LayoutContainer>
        <div className="mx-auto max-w-lg rounded-2xl border border-warning-200 bg-warning-50 p-6 text-center">
          <p className="text-sm text-warning-700">{exhausted}</p>
          <div className="mt-4 flex justify-center">
            <button type="button" className="rounded-full bg-primary-500 px-4 py-2 text-sm text-white" onClick={backToCourse}>
              Back to {courseWord}
            </button>
          </div>
        </div>
      </LayoutContainer>
    );
  }
  if (fatal) {
    return (
      <LayoutContainer>
        <div className="mx-auto max-w-lg rounded-2xl border border-danger-200 bg-danger-50 p-6 text-center">
          <p className="text-sm text-danger-700">{fatal}</p>
          <div className="mt-4 flex justify-center gap-2">
            <button type="button" className="rounded-full border border-neutral-300 bg-white px-4 py-2 text-sm text-neutral-700" onClick={() => window.history.back()}>
              Go back
            </button>
            <button type="button" className="rounded-full bg-primary-500 px-4 py-2 text-sm text-white" onClick={reconnect}>
              Try again
            </button>
          </div>
        </div>
      </LayoutContainer>
    );
  }


  const outline = (
    <TutorSidebar
      slideTitle={title}
      topics={topics}
      activeTopicId={state?.topic_id ?? null}
      progressPercent={progress.percent}
      done={progress.done}
      total={progress.total}
      nextSlides={ai ? [] : nextSlides}
              outline={ai ? [] : courseOutline}
              currentSlideId={state?.slide_id ?? boot?.slide_id ?? null}
      onPickSlide={(id) => {
        setOutlineOpen(false);
        goToSlide(id);
      }}
      onBack={endAndLeave}
    />
  );

  return (
    <LayoutContainer immersive enableChatbotPanel={false}>
      {/* Phones: a slim strip (teacher, status, outline) and a Board / Teacher switch. */}
      <div className="mb-2 flex items-center gap-2 lg:hidden">
        <TeacherAvatar fileId={boot?.teacher_avatar_file_id} name={boot?.teacher_name} speaking={phase === "speaking"} className="size-8" />
        <div className="min-w-0 flex-1">
          <p className="truncate text-xs font-semibold text-neutral-900">{boot?.teacher_name || "Teacher"}<span className="ms-1 font-normal text-neutral-500" title={`${progress.done} of ${progress.total} steps done`}>· {progress.done}/{progress.total}</span></p>
        </div>
        {demoClock && <span className="rounded-full bg-warning-50 px-2 py-0.5 text-xs font-semibold tabular-nums text-warning-700">{demoClock}</span>}
        <div className="flex rounded-full bg-neutral-100 p-0.5" role="tablist" aria-label="View">
          {(["board", "teacher"] as const).map((v) => (
            <button
              key={v}
              type="button"
              role="tab"
              aria-selected={phoneView === v}
              onClick={() => setPhoneView(v)}
              className={`relative rounded-full px-3 py-1 text-xs font-semibold ${phoneView === v ? "bg-white text-primary-500 shadow-sm" : "text-neutral-600"}`}
            >
              {v === "board" ? "Board" : "Teacher"}
              {v === "teacher" && phoneView === "board" && awaiting === "answer" && (
                <span className="absolute -end-0.5 -top-0.5 size-2 rounded-full bg-danger-500" aria-label="Your turn" />
              )}
            </button>
          ))}
        </div>
        {!ai && (
          <button
            type="button"
            onClick={() => setOutlineOpen(true)}
            className="rounded-full border border-neutral-200 p-1.5 text-neutral-700"
            aria-label="Outline"
          >
            <ListBullets className="size-4" />
          </button>
        )}
      </div>
      <Sheet open={outlineOpen} onOpenChange={setOutlineOpen}>
        <SheetContent side="bottom" className="max-h-svh overflow-y-auto rounded-t-2xl">
          <SheetHeader>
            <SheetTitle className="text-start">This lesson</SheetTitle>
          </SheetHeader>
          <div className="mt-3">{outline}</div>
        </SheetContent>
      </Sheet>

      {isDemo && (
        <div className="mb-2 flex items-center gap-x-3 gap-y-1 rounded-xl border border-neutral-200 bg-white px-3 py-1.5 text-sm sm:px-4 sm:py-2">
          <span className="font-semibold text-neutral-900">Tutezy demo</span>
          <span className="hidden text-neutral-600 md:inline">
            {/* Length comes from the server (tutor.demo.minutes) via the guest session, never a literal. */}
            {guestRef.current?.minutes ? `A ${guestRef.current.minutes}-minute taste.` : "A short taste."} Your students would get the whole chapter, in your teacher&apos;s voice.
          </span>
          {demoClock && <span className="hidden rounded-full bg-warning-50 px-2 py-0.5 text-xs font-semibold tabular-nums text-warning-700 lg:inline">{demoClock} left</span>}
          {studioReturn ? (
            <button type="button" onClick={endAndLeave} className="ms-auto shrink-0 rounded-full bg-primary-500 px-3 py-1 text-xs font-semibold text-white">Finish</button>
          ) : (
            <a href="https://tutezy.ai/#demo" className="ms-auto shrink-0 rounded-full bg-primary-500 px-3 py-1 text-xs font-semibold text-white">Book a demo</a>
          )}
        </div>
      )}
      {ai && (
        // Phones: the two halves wrap onto separate rows (the left half has a minimum width).
        <div className="mb-2 flex flex-wrap items-center gap-x-3 gap-y-1.5 rounded-xl border border-neutral-200 bg-white px-3 py-1.5 text-sm sm:px-4 sm:py-2">
          <div className="flex min-w-0 flex-1 basis-40 items-center gap-2">
            <MyButton
              type="button"
              buttonType="text"
              scale="small"
              onClick={aiBack}
              aria-label={`Back to ${courseWord}`}
              className="min-w-0 shrink-0 gap-1 px-1.5 text-neutral-600 hover:bg-neutral-100 hover:text-neutral-900"
            >
              <ArrowLeft className="size-3.5" />
              <span className="hidden sm:inline">Back to {courseWord}</span>
            </MyButton>
            <span className="shrink-0 rounded-full bg-primary-50 px-2 py-0.5 text-xs font-semibold text-primary-500">{ai.mode_label}</span>
            <span className="min-w-0 truncate text-neutral-600" title={title}>{title}</span>
          </div>
          <div className="ms-auto flex flex-wrap items-center justify-end gap-x-2 gap-y-1">
            {!aiOver && (
              <span className="shrink-0 text-xs font-medium tabular-nums text-neutral-600">
                Step {aiStep} of {aiStepTotal}
              </span>
            )}
            {aiClock && !aiOver && (
              <span
                className={cn(
                  "inline-flex shrink-0 items-center gap-1 rounded-full px-2 py-0.5 text-xs font-semibold tabular-nums",
                  aiLeft !== null && aiLeft <= 60 ? "bg-warning-50 text-warning-700" : "bg-neutral-100 text-neutral-700",
                )}
                role="timer"
                aria-label={`${aiClock} left`}
              >
                <Timer className="size-3.5" /> {aiClock}
              </span>
            )}
            {ai.max_attempts > 0 && (
              <span className="shrink-0 rounded-full bg-neutral-100 px-2 py-0.5 text-xs font-semibold tabular-nums text-neutral-700">
                Attempt {ai.attempt_no} of {ai.max_attempts}
              </span>
            )}
            {!aiOver && (
              <MyButton type="button" buttonType="secondary" scale="small" onClick={endAiAttempt} className="min-w-0 shrink-0 px-3">
                End
              </MyButton>
            )}
          </div>
        </div>
      )}
      <div className="flex h-full min-h-0 flex-col gap-2 lg:flex-row lg:gap-3">
        {/* AI session: one slide, one attempt — no outline rail; its width goes to the lesson. */}
        {!ai && (
        <div className={`hidden min-h-0 shrink-0 overflow-y-auto rounded-2xl border border-neutral-200 bg-white transition-[width] lg:block ${outlineCollapsed ? "w-12 p-1" : "w-60 p-3"}`}>
          {outlineCollapsed ? (
            <TutorSidebar
              slideTitle={title}
              topics={topics}
              activeTopicId={state?.topic_id ?? null}
              progressPercent={progress.percent}
              done={progress.done}
              total={progress.total}
              nextSlides={ai ? [] : nextSlides}
              outline={ai ? [] : courseOutline}
              currentSlideId={state?.slide_id ?? boot?.slide_id ?? null}
              onPickSlide={goToSlide}
              onBack={endAndLeave}
              collapsed
              onToggleCollapse={toggleOutline}
            />
          ) : (
            <TutorSidebar
              slideTitle={title}
              topics={topics}
              activeTopicId={state?.topic_id ?? null}
              progressPercent={progress.percent}
              done={progress.done}
              total={progress.total}
              nextSlides={ai ? [] : nextSlides}
              outline={ai ? [] : courseOutline}
              currentSlideId={state?.slide_id ?? boot?.slide_id ?? null}
              onPickSlide={goToSlide}
              onBack={endAndLeave}
              onToggleCollapse={toggleOutline}
            />
          )}
        </div>
        )}
        <div className={cn("min-h-0 min-w-0 flex-1 flex-col lg:flex lg:min-h-0", talkFirst && boardWidth, phoneView === "board" ? "flex" : "hidden")}>
          {disconnected && isDemo && (
            <div className="mb-3 flex flex-wrap items-center gap-3 rounded-xl border border-primary-200 bg-primary-50 px-4 py-3 text-sm text-neutral-800">
              <span className="font-semibold">{disconnected.reason === "limit" ? "That was your free lesson." : "The lesson ended."}</span>
              <span>Every student of yours could learn like this, on your own content.</span>
              {!studioReturn && <a href="https://tutezy.ai/#demo" className="rounded-full bg-primary-500 px-3 py-1 text-xs font-medium text-white">Book a demo</a>}
              <button type="button" onClick={endAndLeave} className="rounded-full border border-neutral-300 bg-white px-3 py-1 text-xs text-neutral-700">Done</button>
            </div>
          )}
          {disconnected && !isDemo && !(ai && aiOver) && (
            <div className="mb-3 flex flex-wrap items-center gap-2 rounded-xl border border-warning-200 bg-warning-50 px-4 py-3 text-sm text-warning-700">
              <span>{disconnected.message || DISCONNECT_TEXT[disconnected.reason]} Your place is saved.</span>
              {disconnected.reason !== "credits" && disconnected.reason !== "usage" && (
                <button type="button" onClick={reconnect} className="rounded-full bg-primary-500 px-3 py-1 text-xs font-medium text-white">
                  {disconnected.reason === "lost" ? "Reconnect" : "Continue the lesson"}
                </button>
              )}
              <button type="button" onClick={endAndLeave} className="rounded-full border border-neutral-300 bg-white px-3 py-1 text-xs text-neutral-700">
                Back to {getTerminology(ContentTerms.Course, SystemTerms.Course).toLocaleLowerCase()}
              </button>
            </div>
          )}
          <div className="min-h-0 flex-1">
            {ai && aiPanel ? (
              <AiSessionResultPanel
                ai={ai}
                state={aiResultState}
                result={aiResult}
                reason={disconnected && disconnected.reason !== "ended" && disconnected.reason !== "lost" ? disconnected.message || DISCONNECT_TEXT[disconnected.reason] : undefined}
                onReload={() => void loadAiResult()}
                onTryAgain={aiAttemptsLeft(ai) === 0 || disconnected?.reason === "credits" || disconnected?.reason === "usage" ? undefined : () => void retryAiSession()}
                onBack={endAndLeave}
                backLabel={`Back to ${courseWord}`}
              />
            ) : (
              <Whiteboard
                ops={boardOps}
                liveOps={liveOps}
                boardKey={boardKey}
                teacherName={boot?.teacher_name}
                revealKey={revealKey}
                sentence={syncedRef.current ? sentence : null}
                focusIds={focusIds}
              />
            )}
          </div>
          {lessonOver && !disconnected && !ai && (
            <div className="mt-3 flex flex-wrap items-center gap-2 rounded-xl border border-success-200 bg-success-50 px-4 py-3 text-sm text-success-700">
              <span>
                Slide complete.
                {stats.asked > 0 ? ` You got ${stats.correct} of ${stats.asked} right` : ""}
                {stats.best >= 3 ? ` · best streak ${stats.best}` : ""}
                {stats.asked > 0 ? "." : ""}
              </span>
              {nextTeachable ? (
                <button type="button" onClick={() => goToSlide(nextTeachable.slide_id)} className="rounded-full bg-primary-500 px-3 py-1 text-xs font-medium text-white">
                  Next: {nextTeachable.title || "next slide"}
                </button>
              ) : (
                <button type="button" onClick={endAndLeave} className="rounded-full bg-primary-500 px-3 py-1 text-xs font-medium text-white">
                  Back to {getTerminology(ContentTerms.Course, SystemTerms.Course).toLocaleLowerCase()}
                </button>
              )}
            </div>
          )}
        </div>
        <div className={cn("min-h-0 flex-1 flex-col overflow-hidden rounded-2xl border border-neutral-200 bg-white p-3 lg:flex", !talkFirst && "lg:w-80 lg:flex-none xl:w-96", phoneView === "teacher" ? "flex" : "hidden")}>
          <TeacherPanel
            compact
            teacherName={boot?.teacher_name || "Teacher"}
            teacherAvatarFileId={boot?.teacher_avatar_file_id}
            phase={phase}
            transcript={transcript}
            natural={natural}
            check={check ? { prompt: check.prompt, options: check.options, check_type: check.check_type, revisit: !!check.revisit, predict: !!check.predict, warmup: !!check.warmup } : null}
            locked={isDemo}
            countdown={demoClock}
            pace={pace}
            onPace={(p) => {
              setPace(p);
              socket.sendConfig({ pace: p });
            }}
            avatarContainerRef={boot?.avatar && voiceMode ? avatarContainerRef : undefined}
            avatarState={boot?.avatar && voiceMode ? (avatar.failed ? "failed" : !avatarOn ? "off" : avatar.painted ? "on" : "loading") : undefined}
            avatarPainted={avatar.painted}
            avatarProgress={avatar.progress}
            avatarSupersample={avatar.supersample}
            avatarErrorSoft={avatar.softFailed}
            gate={gate}
            onGateTap={() => void onGateTap()}
            avatarError={avatar.failed ?? avatar.warning ?? undefined}
            onToggleAvatar={() => setAvatarOn((v) => !v)}
            onRetryAvatar={async () => {
              if (!sessionRef.current) return;
              try {
                const tok = guestRef.current
                  ? await getTutorDemoAvatarToken(sessionRef.current, guestRef.current.token)
                  : await getTutorAvatarToken(sessionRef.current);
                await avatar.retry({ provider: "spatius", app_id: tok.app_id, avatar_id: tok.avatar_id, session_token: tok.session_token });
                setAvatarOn(true);
              } catch {
                /* stays off */
              }
            }}
            language={language}
            languages={boot?.languages ?? ["en"]}
            onLanguage={(l) => {
              if (l === language) return;
              setLanguage(l);
              socket.sendConfig({ language: l });
              showNotice(`The teacher will continue in ${TUTOR_LANGUAGE_NAME[l]} from the next line.`);
            }}
            // AI session: the score comes at the end, End lives in the header bar.
            stats={ai ? undefined : stats}
            hideEnd={!!ai}
            checkLabel={ai ? (ai.mode === "roleplay" ? "Your turn" : ai.mode === "explain" ? "Explain" : "Question") : undefined}
            prominent={!!ai && talkFirst}
            // Stall screen: no camera ask in front of a queue of visitors.
            // AI session: the camera card only when the teacher asked for it.
            activeness={studioReturn || (ai && !ai.camera) ? undefined :
              <ActivenessCard
                status={activeness.status}
                score={activeness.score}
                parts={activeness.parts}
                away={activeness.away}
                attachVideo={activeness.attachVideo}
                onEnable={activeness.enable}
                onDisable={activeness.disable}
                compact={!!ai}
              />
            }
            awaiting={awaiting}
            voiceMode={voiceMode}
            micOn={micOn}
            speakOn={speakOn}
            notice={notice}
            disabled={!!disconnected || phase === "connecting" || (!!ai && aiOver)}
            onSendText={(t) => {
              flushAsk(t);
              setPhase("thinking");
              setAwaiting(null);
              socket.sendAnswer(t);
            }}
            onAsk={(t) => {
              // During the warm-up a "doubt" is taken as the answer: show the question with it.
              if (check?.warmup && awaiting === "answer") flushAsk(t);
              else setTranscript((prev) => [...prev, { role: "learner", text: t }]);
              setPhase("thinking");
              socket.sendAsk(t);
            }}
            onContinue={() => {
              setAwaiting(null);
              socket.sendContinue();
            }}
            onControl={(intent) => {
              // Passing on the ungraded warm-up is not skipping a concept.
              if (intent === "skip" && !(check?.warmup && awaiting === "answer")) activeness.markSkipped();
              setAwaiting(null);
              socket.sendControl(intent);
            }}
            onToggleMic={() => void toggleMic()}
            onToggleSpeak={() => {
              setSpeakOn((v) => {
                socket.sendConfig({ speak: !v });
                if (v) stopAudio();
                return !v;
              });
            }}
            onInterrupt={() => {
              stopAudio();
              socket.sendInterrupt();
              setPhase("idle");
            }}
            onEnd={ai && !aiOver ? endAiAttempt : endAndLeave}
          />
        </div>
      </div>
    </LayoutContainer>
  );
}
