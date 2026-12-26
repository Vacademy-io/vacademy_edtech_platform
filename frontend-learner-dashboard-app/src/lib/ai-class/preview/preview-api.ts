/** Development only: the class server called directly, as a test user. No sign-in headers, no cookies. */
import { classErrorFrom, recordingForm, type AiClassApi } from "../api";

export function createPreviewApi(base: string, user: string): AiClassApi {
  async function ask<T>(scheduleId: string, call: string, init: RequestInit = {}): Promise<T> {
    let response: Response;
    try {
      response = await fetch(`${base}/tutor-class/v1/classes/${encodeURIComponent(scheduleId)}/${call}`, {
        ...init, credentials: "omit", headers: { "X-Test-User": user },
      });
    } catch {
      throw classErrorFrom(null, null);
    }
    const body: unknown = await response.json().catch(() => null);
    if (!response.ok) throw classErrorFrom(response.status, body);
    return body as T;
  }
  return {
    status: (id) => ask(id, "status"),
    join: (id) => ask(id, "join", { method: "POST" }),
    speechToText: (id, recording) => ask(id, "speech-to-text", { method: "POST", body: recordingForm(recording) }),
    myReport: (id) => ask(id, "my-report"),
    classSummary: (id) => ask(id, "report"),
  };
}
