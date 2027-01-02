/**
 * init (admin_core) → PUT the file straight to storage → complete (admin_core) → public link.
 */
export interface UploadAccess {
  /** Signed token from this moderator's join URL. */
  token: string;
  /** admin_core base URL for the upload endpoints. */
  baseUrl: string;
}

export class UploadError extends Error {
  readonly code: string;
  constructor(code: string) {
    super(code);
    this.code = code;
  }
}

// text/plain keeps these simple requests (no CORS preflight); admin_core accepts any type.
const post = async (url: string, body: object, signal: AbortSignal): Promise<Record<string, string>> => {
  let response: Response;
  try {
    response = await fetch(url, {
      method: "POST",
      headers: { "Content-Type": "text/plain" },
      body: JSON.stringify(body),
      credentials: "omit",
      signal,
    });
  } catch {
    throw new UploadError("network");
  }
  const json = (await response.json().catch(() => null)) as Record<string, string> | null;
  if (!response.ok || !json) throw new UploadError(json?.error ?? "storage_unavailable");
  return json;
};

// XHR rather than fetch: only XHR reports upload progress.
const put = (
  url: string,
  file: File,
  contentType: string,
  onProgress: (fraction: number) => void,
  signal: AbortSignal
): Promise<void> =>
  new Promise((resolve, reject) => {
    const xhr = new XMLHttpRequest();
    const abort = () => xhr.abort();
    const done = (error?: UploadError) => {
      signal.removeEventListener("abort", abort);
      if (error) reject(error);
      else resolve();
    };
    xhr.open("PUT", url);
    xhr.setRequestHeader("Content-Type", contentType);
    xhr.upload.onprogress = (event) => {
      if (event.lengthComputable) onProgress(event.loaded / event.total);
    };
    xhr.onload = () =>
      done(xhr.status >= 200 && xhr.status < 300 ? undefined : new UploadError("storage_unavailable"));
    xhr.onerror = () => done(new UploadError("network"));
    xhr.onabort = () => done(new UploadError("network"));
    signal.addEventListener("abort", abort);
    if (signal.aborted) done(new UploadError("network"));
    else xhr.send(file);
  });

export const uploadMedia = async (
  file: File,
  access: UploadAccess,
  onProgress: (fraction: number) => void,
  signal: AbortSignal
): Promise<string> => {
  const base = access.baseUrl.replace(/\/+$/, "");
  const started = await post(`${base}/init`, { token: access.token, fileName: file.name, size: file.size }, signal);
  const { uploadUrl, contentType, ticket } = started;
  if (!uploadUrl || !contentType || !ticket) throw new UploadError("storage_unavailable");
  await put(uploadUrl, file, contentType, onProgress, signal);
  const finished = await post(`${base}/complete`, { token: access.token, ticket }, signal);
  if (!finished.url) throw new UploadError("storage_unavailable");
  return finished.url;
};
