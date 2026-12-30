import { useMediaQuery } from "@/hooks/use-media-query";

import { useFlat } from "./use-flat";

/**
 * How a learner's class is laid out in a meeting: the teacher's picture and the questions beside the whiteboard; beside
 * it on a phone held sideways (flat); or everything below each other (tall).
 */
export type MeetForm = "beside" | "flat" | "tall";

export function useMeetForm(): MeetForm {
  const flat = useFlat();
  const beside = useMediaQuery("(min-width: 800px) and (min-aspect-ratio: 1/1)");
  return flat ? "flat" : beside ? "beside" : "tall";
}
