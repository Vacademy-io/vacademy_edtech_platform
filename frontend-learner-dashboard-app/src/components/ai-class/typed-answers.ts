import { createContext } from "react";

/** An answer that is typed and not sent. */
export interface Typed {
  text: string;
  /** Some of it was spoken. */
  spoken: boolean;
}

/**
 * Answers that are typed and not sent, by their question. Held above the screen the question is on: in a meeting the
 * class goes from the middle to the side and back, another screen each time, while the seconds to answer run on.
 */
export interface TypedAnswers {
  of(question: string): Typed | undefined;
  /** `null`: it was sent, or wiped out. */
  keep(question: string, typed: Typed | null): void;
}

/** Null where a question stays on the screen it came on. */
export const TypedAnswersContext = createContext<TypedAnswers | null>(null);
