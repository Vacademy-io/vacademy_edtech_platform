import type { AiClassController } from "@/lib/ai-class/controller";

import type { OwnCamera } from "./use-own-camera";

/** Go live from a tap, seen or not as the preview is. The preview lets the camera go first: the class is sent a picture of its own. */
export function goLive({ assist }: AiClassController, camera: OwnCamera | null): void {
  const seen = camera?.on === true;
  camera?.turnOff();
  void assist.takeFloor(seen);
}

/** Start the class. A person who leads it is live from the start: nobody else is speaking. */
export function startClass(controller: AiClassController, camera: OwnCamera | null): void {
  controller.assist.start();
  // In a meeting they are heard there already.
  if (controller.meeting) return;
  if (controller.state.led && controller.assist.floor === "none") goLive(controller, camera);
}
