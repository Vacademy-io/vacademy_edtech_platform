import { useEffect, useRef } from "react";
import { useTranslation } from "react-i18next";

import type { AiClassController } from "@/lib/ai-class/controller";
import { cn } from "@/lib/utils";

import { useSpeakerName } from "./SpeakerTile";

/** About how fast she speaks: a long line moves up at this pace, so that what is heard stays in sight. */
const CHARS_A_SECOND = 15;

function useFollowSpeech(text: string) {
  const box = useRef<HTMLDivElement>(null);
  useEffect(() => {
    const el = box.current;
    if (!el) return;
    el.scrollTop = 0;
    const hidden = el.scrollHeight - el.clientHeight;
    if (hidden <= 0) return;
    const began = Date.now();
    let at = 0;
    const line = parseFloat(window.getComputedStyle(el).lineHeight) || 1;
    const takes = (text.length / CHARS_A_SECOND) * 1000;
    const timer = window.setInterval(() => {
      const heard = Math.min(1, (Date.now() - began) / takes);
      // What is being said sits in the middle of the box, so nothing moves at the start or the end.
      const top = Math.floor(Math.max(0, heard * el.scrollHeight - el.clientHeight / 2) / line) * line;
      if (top !== at) el.scrollTo({ top, behavior: "smooth" });
      at = top;
      if (heard >= 1) window.clearInterval(timer);
    }, 1_000);
    return () => window.clearInterval(timer);
  }, [text]);
  return box;
}

/** The sentence being said. It keeps its height, so the board above does not jump with every line. */
export const Caption: React.FC<{ controller: AiClassController; teacherName: string; className?: string }> = ({ controller, teacherName, className }) => {
  const { t } = useTranslation("aiClass");
  const { state } = controller;
  const speakerName = useSpeakerName(controller);
  // While one of the staff speaks to the class, her last sentence is not what is being said.
  const text = speakerName !== null
    ? t("speaker.speaking", { name: speakerName })
    : state.phase === "lobby" && state.snapshotSeen
      ? t(state.waiting || state.led ? "lobby.captionWaiting" : "lobby.caption", { name: teacherName })
      : state.led && !state.call?.on && !state.question
        ? t(state.assistant ? "speaker.leadingYou" : "speaker.leading") // between two people speaking: not her last words
        : (state.caption?.text ?? "");
  const box = useFollowSpeech(text);
  return (
    <div ref={box} aria-label={t("caption")} role="region" tabIndex={0} className={cn("overflow-y-auto text-foreground", className)}>
      {text}
    </div>
  );
};
