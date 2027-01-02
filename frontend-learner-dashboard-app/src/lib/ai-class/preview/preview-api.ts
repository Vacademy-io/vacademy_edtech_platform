/** Development only: the class server called directly, as a test user. No sign-in headers, no cookies. */
import { classErrorFrom, recordingForm, type AiClassApi } from "../api";

export function createPreviewApi(base: string, user: string): AiClassApi {
  let joined = "";
  async function send<T>(path: string, init: RequestInit = {}): Promise<T> {
    let response: Response;
    try {
      response = await fetch(`${base}/tutor-class/v1/${path}`, {
        ...init, credentials: "omit", headers: { "X-Test-User": user },
      });
    } catch {
      throw classErrorFrom(null, null);
    }
    const body: unknown = await response.json().catch(() => null);
    if (!response.ok) throw classErrorFrom(response.status, body);
    return body as T;
  }
  const ask = <T>(id: string, call: string, init?: RequestInit) => send<T>(`classes/${encodeURIComponent(id)}/${call}`, init);
  return {
    status: (id) => ask(id, "status"),
    join: (id) => {
      joined = id;
      return ask(id, "join", { method: "POST" });
    },
    speechToText: (id, recording) => ask(id, "speech-to-text", { method: "POST", body: recordingForm(recording) }),
    myReport: (id) => ask(id, "my-report"),
    classSummary: (id) => ask(id, "report"),
    replay: (id) => ask(id, "replay"),
    // As the assistant's own page does it: with a ticket for this one class.
    listen: async (recording) => {
      const { ticket } = await ask<{ ticket: string }>(joined, "assist-ticket", { method: "POST" });
      const form = recordingForm(recording);
      form.append("ticket", ticket);
      return (await send<{ transcript: string }>("assist/listen", { method: "POST", body: form })).transcript;
    },
  };
}
