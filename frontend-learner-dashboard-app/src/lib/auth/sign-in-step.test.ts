import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

vi.mock("@/config/baseUrl", () => ({ BACKEND_BASE_URL: "https://api.test" }));

import {
  getDeviceTrust,
  isSecondStepChallenge,
  parseSignInAnswer,
  sendSignInCode,
  SignInStepError,
  verifySignInStep,
} from "./sign-in-step";

/** In-memory localStorage: the test runner has none. */
const memoryStorage = (): Storage => {
  const items = new Map<string, string>();
  return {
    get length() {
      return items.size;
    },
    clear: () => items.clear(),
    getItem: (key: string) => items.get(key) ?? null,
    key: (index: number) => Array.from(items.keys())[index] ?? null,
    removeItem: (key: string) => void items.delete(key),
    setItem: (key: string, value: string) => void items.set(key, String(value)),
  };
};

const reply = (status: number, body?: unknown, headers: Record<string, string> = {}) =>
  new Response(body === undefined ? "" : JSON.stringify(body), { status, headers });

const fetchMock = vi.fn();
beforeEach(() => {
  fetchMock.mockReset();
  vi.stubGlobal("fetch", fetchMock);
  vi.stubGlobal("localStorage", memoryStorage());
  vi.stubGlobal("window", { location: { host: "learn.test" } });
});
afterEach(() => {
  vi.unstubAllGlobals();
});

describe("sign-in answer", () => {
  it("reads a challenge and keeps known methods only", () => {
    const answer = parseSignInAnswer({
      second_step_required: true,
      challenge: "c",
      methods: ["TOTP", "PIGEON"],
    });
    expect(isSecondStepChallenge(answer)).toBe(true);
    expect(answer).toMatchObject({ challenge: "c", methods: ["TOTP"] });
  });

  it("passes tokens through unchanged", () => {
    const tokens = { accessToken: "a", refreshToken: "r", instituteId: "i" };
    expect(parseSignInAnswer(tokens)).toBe(tokens);
  });
});

describe("sign-in step requests", () => {
  it("verifies with the header and keeps the device mark", async () => {
    fetchMock.mockResolvedValue(
      reply(200, { accessToken: "a", refreshToken: "r", device_trust: "dt" }),
    );
    await verifySignInStep({
      challenge: "c",
      method: "EMAIL",
      code: "123456",
      rememberDevice: true,
    });
    const [url, init] = fetchMock.mock.calls[0];
    expect(url).toBe("https://api.test/auth-service/v1/sign-in-step/verify");
    expect(init.headers["X-Client-Sign-In-Step"]).toBe("1");
    expect(JSON.parse(init.body).remember_device).toBe(true);
    expect(getDeviceTrust()).toBe("dt");
  });

  it("maps a wrong code, an expired challenge and a hold", async () => {
    const run = () =>
      verifySignInStep({ challenge: "c", method: "TOTP", code: "1", rememberDevice: false }).catch(
        (e: SignInStepError) => e.kind,
      );
    fetchMock.mockResolvedValueOnce(reply(401, { attempts_left: 1 }));
    expect(await run()).toBe("WRONG_CODE");
    fetchMock.mockResolvedValueOnce(reply(410));
    expect(await run()).toBe("EXPIRED");
    fetchMock.mockResolvedValueOnce(reply(429, { retry_after: 30 }));
    expect(await run()).toBe("HELD");
  });

  it("says too soon on a 429 resend", async () => {
    fetchMock.mockResolvedValue(reply(429, undefined, { "Retry-After": "20" }));
    const failure = (await sendSignInCode("c", "EMAIL").catch((e) => e)) as SignInStepError;
    expect(failure.kind).toBe("TOO_SOON");
    expect(failure.retryAfter).toBe(20);
  });
});
