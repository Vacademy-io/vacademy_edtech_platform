import { describe, expect, it, vi } from "vitest";
import { completeOAuthCodeHandoff, redeemOAuthCode, takeOAuthCode } from "./oauth-code-handoff";

function fakePage(address: string) {
  const page = {
    location: new URL(address, "https://learner.example") as URL,
    history: {
      state: null,
      replaceState: (_d: unknown, _u: string, url?: string) => {
        page.location = new URL(url ?? "", "https://learner.example");
      },
    },
  };
  return page;
}

const answer = (status: number, body: unknown) =>
  vi.fn(async () => new Response(JSON.stringify(body), { status })) as unknown as typeof fetch;

describe("one-time sign-in code hand-off", () => {
  it("takes the code from the query or the fragment", () => {
    expect(takeOAuthCode({ pathname: "/login/oauth/learner", search: "?oauthCode=C1&x=1", hash: "" }))
      .toEqual({ code: "C1", rest: "/login/oauth/learner?x=1" });
    expect(takeOAuthCode({ pathname: "/a", search: "", hash: "#oauthCode=C2" })).toEqual({ code: "C2", rest: "/a" });
    expect(takeOAuthCode({ pathname: "/a", search: "", hash: "" }).code).toBeNull();
  });

  it("redeems the code, clears it from the address and holds the tokens", async () => {
    const page = fakePage("/login/oauth/learner?oauthCode=C1");
    const hold = vi.fn();
    const fetchImpl = answer(200, { accessToken: "A1", refreshToken: "R1" });

    expect(await completeOAuthCodeHandoff("https://api.example", fetchImpl, page, hold)).toBe(true);

    expect(fetchImpl).toHaveBeenCalledWith(
      "https://api.example/auth-service/public/v1/oauth/redeem",
      expect.objectContaining({ method: "POST", body: JSON.stringify({ code: "C1" }) }),
    );
    expect(page.location.search).toBe("");
    expect(hold).toHaveBeenCalledWith({ accessToken: "A1", refreshToken: "R1" });
  });

  it("a refused or unreachable code yields nothing", async () => {
    expect(await redeemOAuthCode("https://api.example", "used", answer(400, { error: "invalid_code" }))).toBeNull();
    const down = vi.fn(async () => {
      throw new TypeError("network");
    }) as unknown as typeof fetch;
    expect(await redeemOAuthCode("https://api.example", "c", down)).toBeNull();
    const hold = vi.fn();
    const page = fakePage("/login/oauth/learner?oauthCode=used");
    expect(await completeOAuthCodeHandoff("https://api.example", answer(400, {}), page, hold)).toBe(false);
    expect(hold).not.toHaveBeenCalled();
    expect(page.location.search).toBe("");
  });
});
