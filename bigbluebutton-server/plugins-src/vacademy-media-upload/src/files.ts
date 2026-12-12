/** Which files may be uploaded, and the words shown for each failure. Limits mirror admin_core. */
export const MAX_MP3_BYTES = 50 * 1024 * 1024;
export const MAX_MP4_BYTES = 200 * 1024 * 1024;

export const HELP_TEXT =
  "You can upload an MP3 (up to 50 MB) or MP4 (up to 200 MB), or paste a YouTube, Vimeo " +
  "or direct .mp3 / .mp4 link. Google Drive links don't work. Anyone who has the link can " +
  "open an uploaded file.";

export type ErrorCode =
  | "unsupported_type"
  | "too_large"
  | "empty"
  | "invalid_token"
  | "too_many_uploads"
  | "disabled"
  | "network"
  | "storage_unavailable";

const MESSAGES: Record<ErrorCode, string> = {
  unsupported_type: "Only MP3 and MP4 files can be uploaded.",
  too_large: "This file is too big. MP3 can be up to 50 MB and MP4 up to 200 MB.",
  empty: "This file is empty.",
  invalid_token: "Your class link has expired. Leave the class, join again and retry.",
  too_many_uploads: "Too many uploads in this class. Please try again later.",
  disabled: "Uploading is switched off. You can still paste a link.",
  network: "Upload failed. Check your internet and try again.",
  storage_unavailable: "Upload failed on our side. Please try again.",
};

export const errorMessage = (code: string): string =>
  MESSAGES[code as ErrorCode] ?? MESSAGES.storage_unavailable;

/** Null when the file may be uploaded. */
export const checkFile = (name: string, size: number): ErrorCode | null => {
  const lower = name.trim().toLowerCase();
  const isMp3 = lower.endsWith(".mp3");
  if (!isMp3 && !lower.endsWith(".mp4")) return "unsupported_type";
  if (size <= 0) return "empty";
  return size > (isMp3 ? MAX_MP3_BYTES : MAX_MP4_BYTES) ? "too_large" : null;
};
