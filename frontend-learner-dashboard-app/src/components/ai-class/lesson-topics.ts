import type { AiClassController } from "@/lib/ai-class/controller";
import type { OutlineEvent } from "@/lib/ai-class/protocol";

type Topic = OutlineEvent["topics"][number];

/** The lesson as the server sent it; from an older server only its topics. */
export const lessonTopics = ({ state }: AiClassController): Topic[] =>
  state.outline?.topics ?? (state.desk?.outline ?? []).map(({ title }) => ({ title, steps: [] }));

/** The title of the step the lesson stands at, or was sent to. Null when it is not known. */
export function placeTitle(controller: AiClassController): string | null {
  const { desk } = controller.state;
  const place = desk?.going_to_step ?? desk?.at ?? null;
  if (!place) return null;
  const topic = lessonTopics(controller)[place[0]];
  return topic?.steps.find((s) => s.i === place[1])?.title || topic?.title || null;
}
