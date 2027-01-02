/**
 * The HTTP calls of an AI class. The screen is given an `AiClassApi` and never
 * sees axios, so a preview or a test can hand it another implementation.
 *
 * What goes wrong comes out as one of two errors:
 * - `ClassRefusedError`: the server said no and said why (`detail.reason`, and
 *   `detail.message`, a plain sentence for the learner, also as `sentence`);
 * - `ClassRequestError`: anything else (no network, a server fault). `sentence`
 *   is set when the server sent a plain sentence meant for the learner, which
 *   the speech-to-text call does ("No speech was heard. Please try again.").
 */
import type { AxiosInstance } from "axios";

import { AI_SERVICE_BASE_URL } from "@/constants/urls";
import authenticatedAxiosInstance from "@/lib/auth/axiosInstance";

import type { ClassJoin, ClassRefusalDetail, ClassStatus, ClassSummary, ClassTranscript, MyClassReport } from "./protocol";
import type { ClassRecording } from "./replay/plan";

export interface AiClassApi {
  /** Where the class stands: not open yet, open, live, over. */
  status(scheduleId: string): Promise<ClassStatus>;
  /** Come in: a pass to the class room. */
  join(scheduleId: string): Promise<ClassJoin>;
  /** A short recording (at most 30 seconds and 2 MB) as text. Nothing is sent to the class. */
  speechToText(scheduleId: string, recording: Blob): Promise<ClassTranscript>;
  /** This person's own result. */
  myReport(scheduleId: string): Promise<MyClassReport>;
  /** What an assistant just said to the class, as text ("" = no words in it). Only for staff who run the class. */
  listen?(recording: Blob): Promise<string>;
  /** A class that is over, to be watched again. */
  replay?(scheduleId: string): Promise<ClassRecording>;
  /** The whole class as it went. Staff only. */
  classSummary?(scheduleId: string): Promise<ClassSummary>;
}

/** The server refused, and said why. */
export class ClassRefusedError extends Error {
  readonly detail: ClassRefusalDetail;
  readonly status: number;

  constructor(detail: ClassRefusalDetail, status: number) {
    super(detail.message ?? detail.reason);
    this.name = "ClassRefusedError";
    this.detail = detail;
    this.status = status;
  }

  /** The class is over or was called off: stop trying to come in. */
  get isOver(): boolean {
    return this.status === 410;
  }

  /** The server's own plain sentence for the learner, when it sent one (as on `ClassRequestError`). */
  get sentence(): string | null {
    return this.detail.message?.trim() || null;
  }
}

/** The call did not get a usable answer. */
export class ClassRequestError extends Error {
  /** null = the request never got an answer (offline, blocked, timed out). */
  readonly status: number | null;
  /** The server's own plain sentence for the learner, when it sent one. */
  readonly sentence: string | null;

  constructor(status: number | null, sentence: string | null = null) {
    super(sentence ?? (status === null ? "The class could not be reached" : `The class answered with status ${status}`));
    this.name = "ClassRequestError";
    this.status = status;
    this.sentence = sentence;
  }
}

const isObject = (v: unknown): v is Record<string, unknown> => typeof v === "object" && v !== null && !Array.isArray(v);

/**
 * An HTTP answer that was not a success, as one of the two errors. Shared with
 * other implementations of `AiClassApi` (a plain `fetch` one, for example).
 */
export function classErrorFrom(status: number | null, body: unknown): ClassRefusedError | ClassRequestError {
  const detail = isObject(body) ? body.detail : undefined;
  if (status !== null && isObject(detail) && typeof detail.reason === "string") {
    return new ClassRefusedError(detail as unknown as ClassRefusalDetail, status);
  }
  // A gateway's error page or a validation list is not a sentence for a learner.
  return new ClassRequestError(status, typeof detail === "string" && detail.trim() ? detail.trim() : null);
}

/** The recording of a class, from an api that may not have the call (a preview). */
export const replayOf = (api: AiClassApi, scheduleId: string): Promise<ClassRecording> =>
  api.replay ? api.replay(scheduleId) : Promise.reject(new ClassRequestError(404));

/** File name endings by recording type; the server goes by the type itself. */
function recordingName(type: string): string {
  const subtype = type.split(";")[0]?.split("/")[1]?.trim();
  return `recording.${subtype && /^[a-z0-9]+$/i.test(subtype) ? subtype : "webm"}`;
}

/** The recording as the server's speech-to-text call expects it. */
export function recordingForm(recording: Blob): FormData {
  const form = new FormData();
  form.append("file", recording, recordingName(recording.type));
  return form;
}

/**
 * The same calls for a member of staff who runs a class with the AI teacher.
 * They come from the admin app with a ticket for this one class (the class
 * screen itself is not signed in), so every call carries the ticket and
 * nothing else. An assistant has no voice answers and no report of their own.
 */
export function createAssistApi(ticket: string, client: Pick<AxiosInstance, "post">): AiClassApi {
  const url = (call: string) => `${AI_SERVICE_BASE_URL}/tutor-class/v1/assist/${call}`;
  const ask = async <T>(call: string, body: object = { ticket }): Promise<T> => {
    try {
      return (await client.post<T>(url(call), body)).data;
    } catch (e: unknown) {
      const response = (e as { response?: { status?: number; data?: unknown } } | null)?.response;
      throw classErrorFrom(response?.status ?? null, response?.data);
    }
  };
  return {
    status: () => ask<ClassStatus>("status"),
    join: () => ask<ClassJoin>("join"),
    speechToText: () => Promise.reject(new ClassRequestError(404)),
    listen: async (recording) => {
      const form = recordingForm(recording);
      form.append("ticket", ticket);
      return (await ask<ClassTranscript>("listen", form)).transcript.trim();
    },
    myReport: () => Promise.reject(new ClassRefusedError({ reason: "not_found" }, 404)),
    replay: () => ask<ClassRecording>("replay"),
    classSummary: () => ask<ClassSummary>("report"),
  };
}

/**
 * The same calls from inside a meeting (Vacademy Meet), for everyone in it:
 * the meeting gave each person a ticket for its class. `device` is this
 * browser's own name (`browserName`). What only staff may do goes by the
 * assistant's calls, which take the ticket of a member of staff.
 */
export function createHostedApi(ticket: string, client: Pick<AxiosInstance, "post">, device: string): AiClassApi {
  const ask = async <T>(call: string, body: object = { ticket, device }): Promise<T> => {
    try {
      return (await client.post<T>(`${AI_SERVICE_BASE_URL}/tutor-class/v1/hosted/${call}`, body)).data;
    } catch (e: unknown) {
      const response = (e as { response?: { status?: number; data?: unknown } } | null)?.response;
      throw classErrorFrom(response?.status ?? null, response?.data);
    }
  };
  const { listen, classSummary } = createAssistApi(ticket, client);
  return {
    status: () => ask<ClassStatus>("status"),
    join: () => ask<ClassJoin>("join"),
    speechToText: (_, recording) => {
      const form = recordingForm(recording);
      form.append("ticket", ticket);
      form.append("device", device);
      return ask<ClassTranscript>("speech-to-text", form);
    },
    myReport: () => ask<MyClassReport>("my-report"),
    replay: () => ask<ClassRecording>("replay"),
    listen,
    classSummary,
  };
}

export function createAiClassApi(client: AxiosInstance = authenticatedAxiosInstance): AiClassApi {
  const url = (scheduleId: string, call: string) =>
    `${AI_SERVICE_BASE_URL}/tutor-class/v1/classes/${encodeURIComponent(scheduleId)}/${call}`;

  async function ask<T>(request: () => Promise<{ data: T }>): Promise<T> {
    try {
      return (await request()).data;
    } catch (e: unknown) {
      const response = (e as { response?: { status?: number; data?: unknown } } | null)?.response;
      throw classErrorFrom(response?.status ?? null, response?.data);
    }
  }

  return {
    status: (scheduleId) => ask(() => client.get<ClassStatus>(url(scheduleId, "status"))),
    join: (scheduleId) => ask(() => client.post<ClassJoin>(url(scheduleId, "join"))),
    speechToText: (scheduleId, recording) =>
      ask(() => client.post<ClassTranscript>(url(scheduleId, "speech-to-text"), recordingForm(recording))),
    myReport: (scheduleId) => ask(() => client.get<MyClassReport>(url(scheduleId, "my-report"))),
    replay: (scheduleId) => ask(() => client.get<ClassRecording>(url(scheduleId, "replay"))),
    classSummary: (scheduleId) => ask(() => client.get<ClassSummary>(url(scheduleId, "report"))),
  };
}
