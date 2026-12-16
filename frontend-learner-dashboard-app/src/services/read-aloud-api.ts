import authenticatedAxiosInstance from "@/lib/auth/axiosInstance";
import { AI_SERVICE_URL } from "@/constants/urls";

/**
 * Stored audio for a few sentences, in order; null where one could not be
 * made. The institute's chosen voice is applied by the server.
 */
export async function fetchReadAloudAudio(segments: string[], slideId?: string): Promise<(string | null)[]> {
  const { data } = await authenticatedAxiosInstance.post<{ urls?: (string | null)[] }>(
    `${AI_SERVICE_URL}/read-aloud/v1/speak`,
    { segments, slide_id: slideId ?? null },
    { timeout: 60_000 },
  );
  return segments.map((_, i) => data?.urls?.[i] ?? null);
}

/** Free server voice, for a device that has no voice of its own (the Android app). */
export const freeVoiceUrl = (text: string, language: string) =>
  `${AI_SERVICE_URL}/tts/v1/speak?text=${encodeURIComponent(text)}&language=${encodeURIComponent(language)}`;
