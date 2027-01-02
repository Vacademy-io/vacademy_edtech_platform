import { useState } from "react";

/** What the learner is writing. Held above the panel, so a question that interrupts does not lose it. */
export interface DoubtDraft {
  text: string;
  spoken: boolean;
}

export const NO_DRAFT: DoubtDraft = { text: "", spoken: false };

export function useDoubtDraft() {
  return useState<DoubtDraft>(NO_DRAFT);
}
