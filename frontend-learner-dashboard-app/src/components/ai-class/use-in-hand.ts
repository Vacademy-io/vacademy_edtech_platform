import { useMemo, useRef, useState } from "react";

import type { AiClassController } from "@/lib/ai-class/controller";

import type { PrivateDraft } from "./OwnQuestions";
import type { Typed, TypedAnswers } from "./typed-answers";
import { useDeskWork, type DeskWork } from "./use-desk-work";
import { useDoubtDraft, type DoubtDraft } from "./use-doubt-draft";

/** What this person has begun to write in the class. */
export interface InHand {
  /** Their question. */
  draft: DoubtDraft;
  setDraft: React.Dispatch<React.SetStateAction<DoubtDraft>>;
  /** What goes with a private message. */
  write: PrivateDraft;
  /** For whoever runs the class: their replies to learners. */
  work: DeskWork;
  /** Their answer to what the class is asked now, while it is not sent. */
  typed: TypedAnswers;
}

/**
 * Held above the screen it is written on: in a meeting the class goes from the middle of it to the side and back,
 * another screen each time, and half a question must not go with the one before.
 */
export function useInHand(controller: AiClassController): InHand {
  const [draft, setDraft] = useDoubtDraft();
  const [text, setText] = useState("");
  const work = useDeskWork(controller);
  // One at a time: the class is asked one thing at a time. Only read as its field appears, so nothing is drawn again for it.
  const answer = useRef<(Typed & { question: string }) | null>(null);
  const typed = useMemo<TypedAnswers>(
    () => ({
      of: (question) => (answer.current?.question === question ? answer.current : undefined),
      keep: (question, now) => void (answer.current = now && { ...now, question }),
    }),
    [],
  );
  return { draft, setDraft, write: { text, setText }, work, typed };
}
