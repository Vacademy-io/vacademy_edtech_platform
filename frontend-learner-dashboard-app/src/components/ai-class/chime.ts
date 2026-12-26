import { deviceChoice } from "@/lib/ai-class/devices";

/** Where the notes go: the speaker this person chose, by way of a sound element (only those can choose one everywhere). */
async function output(context: AudioContext): Promise<{ into: AudioNode; stop(): void }> {
  const { speakerId } = deviceChoice();
  const el = new Audio() as HTMLAudioElement & { setSinkId?(id: string): Promise<void> };
  if (!speakerId || !el.setSinkId) return { into: context.destination, stop: () => undefined };
  try {
    await el.setSinkId(speakerId);
    const into = context.createMediaStreamDestination();
    el.srcObject = into.stream;
    await el.play();
    return { into, stop: () => el.pause() };
  } catch {
    return { into: context.destination, stop: () => undefined }; // it is not there any more: the usual one
  }
}

/** Two soft notes, to try the sound before the class. Call it from a tap. Resolves to false when the device cannot play. */
export async function playChime(): Promise<boolean> {
  let audio: AudioContext | null = null;
  try {
    const context = new AudioContext();
    audio = context;
    await context.resume();
    const { into, stop } = await output(context);
    [523.25, 783.99].forEach((pitch, i) => {
      const at = context.currentTime + i * 0.28;
      const note = context.createOscillator();
      const volume = context.createGain();
      note.type = "sine";
      note.frequency.value = pitch;
      volume.gain.setValueAtTime(0.0001, at);
      volume.gain.exponentialRampToValueAtTime(0.35, at + 0.03);
      volume.gain.exponentialRampToValueAtTime(0.0001, at + 0.5);
      note.connect(volume).connect(into);
      note.start(at);
      note.stop(at + 0.55);
    });
    await new Promise((resolve) => window.setTimeout(resolve, 1_000));
    stop();
    return true;
  } catch {
    return false;
  } finally {
    void audio?.close().catch(() => undefined);
  }
}
