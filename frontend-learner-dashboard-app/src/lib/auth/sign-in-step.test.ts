import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

vi.mock("@/config/baseUrl", () => ({ BACKEND_BASE_URL: "https://api.test" }));

import {
  challengeFromAddress,
  getDeviceTrust,
  isSecondStepChallenge,
  parseSignInAnswer,
  sendSignInCode,
  signInDeviceHeaders,
  SignInStepError,
  SIGN_IN_STEP_OAUTH_STATE,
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

  it("maps the server's refusal codes", async () => {
    const run = () =>
      verifySignInStep({ challenge: "c", method: "TOTP", code: "1", rememberDevice: false }).catch(
        (e: SignInStepError) => e.kind,
      );
    fetchMock.mockResolvedValueOnce(reply(401, { code: "SIGN_IN_STEP_WRONG_CODE" }));
    expect(await run()).toBe("WRONG_CODE");
    fetchMock.mockResolvedValueOnce(reply(401, { code: "SIGN_IN_STEP_INVALID_CHALLENGE" }));
    expect(await run()).toBe("EXPIRED");
    fetchMock.mockResolvedValueOnce(reply(429, { code: "SIGN_IN_STEP_HELD" }));
    expect(await run()).toBe("HELD");
    fetchMock.mockResolvedValueOnce(reply(400, { code: "SIGN_IN_STEP_METHOD_UNAVAILABLE" }));
    expect(await run()).toBe("METHOD_UNAVAILABLE");
    fetchMock.mockResolvedValueOnce(reply(401, {}));
    expect(await run()).toBe("FAILED");
  });

  it("reports a session limit instead of tokens", async () => {
    fetchMock.mockResolvedValue(
      reply(200, { session_limit_exceeded: true, active_sessions: [{ session_id: "s" }] }),
    );
    const failure = (await verifySignInStep({
      challenge: "c",
      method: "TOTP",
      code: "1",
      rememberDevice: false,
    }).catch((e) => e)) as SignInStepError;
    expect(failure.kind).toBe("SESSION_LIMIT");
    expect(failure.activeSessions).toEqual([{ session_id: "s" }]);
  });

  it("reads the send answer", async () => {
    fetchMock.mockResolvedValue(
      reply(200, { sent: true, channel: "EMAIL", resend_after: 30, email_hint: "s***@x.com" }),
    );
    expect(await sendSignInCode("c", "EMAIL")).toEqual({
      channel: "EMAIL",
      resendAfter: 30,
      emailHint: "s***@x.com",
      phoneHint: null,
    });
  });

  it("says too soon when codes are asked for too often", async () => {
    fetchMock.mockResolvedValue(
      reply(429, { code: "SIGN_IN_STEP_TOO_MANY_SENDS" }, { "Retry-After": "20" }),
    );
    const failure = (await sendSignInCode("c", "EMAIL").catch((e) => e)) as SignInStepError;
    expect(failure.kind).toBe("TOO_SOON");
    expect(failure.retryAfter).toBe(20);
  });

  it("puts only the device mark on other auth requests", () => {
    expect(signInDeviceHeaders()).toEqual({});
  });
});

describe("social sign-in return", () => {
  it("reads the challenge from the fragment", () => {
    expect(
      challengeFromAddress({
        search: "",
        hash: "#second_step_required=true&challenge=c1&methods=EMAIL%2CWHATSAPP&expires_in=600&phone_hint=******1234",
      }),
    ).toEqual({
      second_step_required: true,
      challenge: "c1",
      methods: ["EMAIL", "WHATSAPP"],
      email_hint: null,
      phone_hint: "******1234",
      expires_in: 600,
    });
    expect(challengeFromAddress({ search: "?accessToken=a", hash: "" })).toBeNull();
  });

  it("opts in through the OAuth state", () => {
    expect(SIGN_IN_STEP_OAUTH_STATE).toEqual({ sign_in_step: 1 });
  });
});
