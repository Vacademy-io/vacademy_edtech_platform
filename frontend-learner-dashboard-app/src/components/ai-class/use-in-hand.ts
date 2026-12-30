import { useState } from "react";

import type { AiClassController } from "@/lib/ai-class/controller";

import type { PrivateDraft } from "./OwnQuestions";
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
}

/**
 * Held above the screen it is written on: in a meeting the class goes from the middle of it to the side and back,
 * another screen each time, and half a question must not go with the one before.
 */
export function useInHand(controller: AiClassController): InHand {
  const [draft, setDraft] = useDoubtDraft();
  const [text, setText] = useState("");
  const work = useDeskWork(controller);
  return { draft, setDraft, write: { text, setText }, work };
}
