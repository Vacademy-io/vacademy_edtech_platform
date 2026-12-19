import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

const stored = vi.hoisted(() => new Map<string, string>());
vi.mock("@capacitor/storage", () => ({
  Storage: {
    set: vi.fn(
      async ({ key, value }: { key: string; value: string }) => void stored.set(key, value),
    ),
  },
}));
vi.mock("@/constants/urls", () => ({
  LOGIN_URL: "https://api.test/auth-service/learner/v1/login",
}));
vi.mock("@/config/baseUrl", () => ({ BACKEND_BASE_URL: "https://api.test" }));

import {
  completeSecondStep,
  loginUser,
  SecondStepRequiredError,
  SignInUpdateNeededError,
} from "./login-button";
import { setDeviceTrust } from "@/lib/auth/sign-in-step";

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

const reply = (status: number, body: unknown) => new Response(JSON.stringify(body), { status });
const fetchMock = vi.fn();

beforeEach(() => {
  stored.clear();
  fetchMock.mockReset();
  vi.stubGlobal("fetch", fetchMock);
  vi.stubGlobal("localStorage", memoryStorage());
  vi.stubGlobal("window", { location: { host: "learn.test" } });
});
afterEach(() => {
  vi.unstubAllGlobals();
});

describe("learner password sign-in", () => {
  it("sends the header and keeps tokens as before", async () => {
    fetchMock.mockResolvedValue(
      reply(200, { accessToken: "a", refreshToken: "r", instituteId: "i" }),
    );
    const tokens = await loginUser("u", "p");
    const init = fetchMock.mock.calls[0][1];
    expect(init.headers["X-Client-Sign-In-Step"]).toBe("1");
    expect(JSON.parse(init.body)).not.toHaveProperty("device_trust");
    expect(tokens.accessToken).toBe("a");
    expect(stored.get("instituteId")).toBe("i");
  });

  it("sends the remembered-device mark", async () => {
    setDeviceTrust("dt");
    fetchMock.mockResolvedValue(
      reply(200, { accessToken: "a", refreshToken: "r", instituteId: "i" }),
    );
    await loginUser("u", "p");
    expect(fetchMock.mock.calls[0][1].headers["X-Sign-In-Device"]).toBe("dt");
    expect(JSON.parse(fetchMock.mock.calls[0][1].body)).not.toHaveProperty("device_trust");
  });

  it("stops at a challenge without storing anything, even with the lowercase retry", async () => {
    fetchMock.mockResolvedValue(
      reply(200, { second_step_required: true, challenge: "c", methods: ["EMAIL"] }),
    );
    const failure = await loginUser("U", "P", true).catch((e) => e);
    expect(failure).toBeInstanceOf(SecondStepRequiredError);
    expect(failure.challenge.challenge).toBe("c");
    expect(fetchMock).toHaveBeenCalledTimes(1);
    expect(stored.size).toBe(0);
  });

  it("explains the old-client refusal", async () => {
    fetchMock.mockResolvedValue(reply(401, { code: "SIGN_IN_STEP_UNSUPPORTED_CLIENT" }));
    await expect(loginUser("u", "p")).rejects.toBeInstanceOf(SignInUpdateNeededError);
  });

  it("keeps the tokens after the second step", async () => {
    await completeSecondStep({ accessToken: "a2", refreshToken: "r2", instituteId: "i2" });
    expect(stored.get("instituteId")).toBe("i2");
  });
});
