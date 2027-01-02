import { describe, expect, it, vi } from "vitest";
import type { AxiosInstance } from "axios";

import recording from "./__fixtures__/class-events.json";
import { ClassRefusedError, ClassRequestError, createAiClassApi } from "./api";

vi.mock("@/lib/auth/axiosInstance", () => ({ default: {} }));
vi.mock("@/constants/urls", () => ({ AI_SERVICE_BASE_URL: "https://x.test/ai-service" }));

const { http } = recording;
const setup = () => {
  const client = { get: vi.fn(), post: vi.fn() };
  return { client, api: createAiClassApi(client as unknown as AxiosInstance) };
};
const failing = (answer: { status: number; body: unknown }) => ({ response: { status: answer.status, data: answer.body } });
const caught = (p: Promise<unknown>) => p.then(() => null, (e: unknown) => e);

describe("createAiClassApi", () => {
  it("calls the class endpoints and returns their answers", async () => {
    const { client, api } = setup();
    client.get.mockResolvedValue({ data: http.status_doors_open.body });
    client.post.mockResolvedValue({ data: http.join.body });
    expect(await api.status("a/b")).toMatchObject({ state: "open", can_join: true });
    expect(client.get).toHaveBeenLastCalledWith("https://x.test/ai-service/tutor-class/v1/classes/a%2Fb/status");
    expect(await api.join("s1")).toMatchObject({ role: "learner" });
    expect(client.post).toHaveBeenLastCalledWith("https://x.test/ai-service/tutor-class/v1/classes/s1/join");
    await api.myReport("s1");
    expect(client.get).toHaveBeenLastCalledWith("https://x.test/ai-service/tutor-class/v1/classes/s1/my-report");
  });

  it("sends a recording as a file", async () => {
    const { client, api } = setup();
    client.post.mockResolvedValue({ data: { transcript: "hi", language: "en" } });
    await api.speechToText("s1", new Blob(["x"], { type: "audio/webm;codecs=opus" }));
    const [url, form] = client.post.mock.calls[0] as [string, FormData];
    expect(url).toMatch(/\/s1\/speech-to-text$/);
    expect((form.get("file") as File).name).toBe("recording.webm");
  });

  it("turns a refusal into its reason and the server's sentence", async () => {
    const { client, api } = setup();
    client.post.mockRejectedValueOnce(failing(http.join_before_the_doors_open));
    const early = (await caught(api.join("s1"))) as ClassRefusedError;
    expect(early).toBeInstanceOf(ClassRefusedError);
    expect(early.detail).toMatchObject({ reason: "not_open", message: "This class has not opened yet.", opens_at_ms: 1798180614000 });
    expect(early.isOver).toBe(false);
    client.post.mockRejectedValueOnce(failing({ status: 410, body: { detail: { reason: "ended" } } }));
    expect(((await caught(api.join("s1"))) as ClassRefusedError).isOver).toBe(true);
  });

  it("keeps the plain sentence of speech to text, and nothing else that is not one", async () => {
    const { client, api } = setup();
    const send = (error: unknown) => {
      client.post.mockRejectedValueOnce(error);
      return caught(api.speechToText("s1", new Blob(["x"]))) as Promise<ClassRequestError>;
    };
    const quiet = await send(failing({ status: 422, body: { detail: "No speech was heard. Please try again." } }));
    expect(quiet).toBeInstanceOf(ClassRequestError);
    expect(quiet).toMatchObject({ status: 422, sentence: "No speech was heard. Please try again." });
    expect(await send(failing({ status: 422, body: { detail: [{ loc: ["file"] }] } }))).toMatchObject({ status: 422, sentence: null });
    expect(await send(failing({ status: 502, body: "<html>" }))).toMatchObject({ status: 502, sentence: null });
    expect(await send(new Error("Network Error"))).toMatchObject({ status: null, sentence: null });
  });
});
