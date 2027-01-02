/** Sizes and lookups behind the board's YouTube player (BoardYouTubePlayer). */

export const WIDE = 16 / 9;

/** Extra frame height above and below the picture, where YouTube draws its title and logo. */
export const CHROME_PAD = 200;

/** The largest box of shape `ratio` (width / height) that fits inside `box`. */
export function fitInside(box: { width: number; height: number }, ratio: number): { width: number; height: number } {
  const width = Math.min(box.width, box.height * ratio);
  return { width, height: width / ratio };
}

/** YouTube rounds its sizes to whole pixels: read a near-16:9 answer as 16:9. */
export function ratioOf(width: unknown, height: unknown): number | null {
  const w = Number(width);
  const h = Number(height);
  if (!(w > 0) || !(h > 0)) return null;
  const ratio = w / h;
  return Math.abs(ratio - WIDE) / WIDE < 0.01 ? WIDE : ratio;
}

/**
 * The video's real shape from YouTube's public lookup; null when it will not say.
 * Asked by the /shorts/ address, which works for every video: by /watch, YouTube
 * calls a portrait video 16:9 and the player would cut its top and bottom off.
 */
export async function fetchVideoRatio(videoId: string): Promise<number | null> {
  try {
    const address = encodeURIComponent(`https://www.youtube.com/shorts/${videoId}`);
    const res = await fetch(`https://www.youtube.com/oembed?format=json&url=${address}`, {
      credentials: "omit",
      signal: AbortSignal.timeout(8000),
    });
    if (!res.ok) return null;
    const data = (await res.json()) as { width?: unknown; height?: unknown };
    return ratioOf(data.width, data.height);
  } catch {
    return null;
  }
}

/** Seconds as m:ss, or h:mm:ss from one hour. */
export function formatClock(seconds: number): string {
  const s = Math.max(0, Math.floor(seconds || 0));
  const h = Math.floor(s / 3600);
  const m = Math.floor((s % 3600) / 60);
  const ss = String(s % 60).padStart(2, "0");
  return h ? `${h}:${String(m).padStart(2, "0")}:${ss}` : `${m}:${ss}`;
}
