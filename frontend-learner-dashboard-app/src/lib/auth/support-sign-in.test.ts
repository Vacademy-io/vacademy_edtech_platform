// @vitest-environment jsdom
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

vi.mock("@/config/baseUrl", () => ({ BACKEND_BASE_URL: "https://api.test" }));

import {
    challengeFromAddress,
    clearSupportPass,
    continueWithSupportPass,
    forgetSupport,
    getDeviceTrust,
    getSupportRecord,
    kindOfRefusal,
    parseSignInAnswer,
    reasonIsValid,
    sendSupportCode,
    signInTokensSchema,
    SUPPORT_SIGN_IN_PREFIX,
    verifySupportCode,
} from "./sign-in-step";
import { removeTokensAndLogout } from "./sessionUtility";

const STEP = "https://api.test/auth-service/v1/sign-in-step/support";
const KEY = `${SUPPORT_SIGN_IN_PREFIX}${window.location.host}`;
const NOW = new Date("2026-12-24T10:00:00Z").getTime();
const HOUR = 60 * 60 * 1000;

const json = (status: number, body: unknown) => new Response(JSON.stringify(body), { status });
const newPass = { value: "pass-1", expires_in: 18000, accounts_left: 4, accounts: 5 };
const verifyRequest = {
    challenge: "c",
    email: "dev@example.com",
    code: "12345678",
    reason: "Report shows a wrong total",
};
const held = {
    email: "dev@example.com",
    value: "pass-1",
    endsAt: NOW + HOUR,
    accountsLeft: 4,
    accounts: 5,
};

const fetchMock = vi.fn();
const sentBody = () => JSON.parse(fetchMock.mock.calls[0]![1].body);

beforeEach(() => {
    localStorage.clear();
    fetchMock.mockReset();
    vi.stubGlobal("fetch", fetchMock);
    vi.useFakeTimers({ toFake: ["Date"] });
    vi.setSystemTime(NOW);
});
afterEach(() => {
    vi.unstubAllGlobals();
    vi.useRealTimers();
});

describe("support sign-in answers", () => {
    it("reads the offer in a challenge, and never from a return address", () => {
        const body = { second_step_required: true, challenge: "c", support_sign_in: true };
        expect(parseSignInAnswer(body)).toMatchObject({ support_sign_in: true });
        const address = "#second_step_required=true&challenge=c&methods=EMAIL&support_sign_in=true";
        const challenge = challengeFromAddress({ search: "", hash: address });
        expect(challenge?.challenge).toBe("c");
        expect(challenge).not.toHaveProperty("support_sign_in");
    });

    it("takes the tokens whatever support_pass holds", () => {
        const parsed = signInTokensSchema.parse({
            accessToken: "a",
            refreshToken: "r",
            support_pass: { accounts: "many" },
        });
        expect(parsed).toMatchObject({ accessToken: "a", support_pass: null });
    });

    it.each([
        ["SIGN_IN_STEP_SUPPORT_DETAILS", 400, "SUPPORT_DETAILS"],
        ["SIGN_IN_STEP_SUPPORT_REFUSED", 403, "SUPPORT_REFUSED"],
        ["SIGN_IN_STEP_SUPPORT_PASS_ENDED", 401, "SUPPORT_PASS_ENDED"],
        ["SIGN_IN_STEP_SUPPORT_PASS_FULL", 409, "SUPPORT_PASS_FULL"],
    ])("maps %s", (code, status, kind) => {
        expect(kindOfRefusal(code, status)).toBe(kind);
    });

    it("needs a reason of 5 to 500 characters", () => {
        expect(reasonIsValid("  ab  ")).toBe(false);
        expect(reasonIsValid("wrong total")).toBe(true);
        expect(reasonIsValid("x".repeat(501))).toBe(false);
    });
});

describe("support sign-in requests", () => {
    it("asks for a code and keeps nothing yet", async () => {
        fetchMock.mockResolvedValue(json(200, { resend_after: 45, expires_in: 540, code_length: 8 }));
        expect(await sendSupportCode("c", "dev@example.com")).toEqual({ resendAfter: 45 });
        expect(fetchMock.mock.calls[0]![0]).toBe(`${STEP}/send`);
        expect(sentBody()).toEqual({ challenge: "c", email: "dev@example.com" });
        expect(getSupportRecord()).toBeNull();
    });

    it("verifies, keeps the pass, and hands on tokens without it or a remembered device", async () => {
        fetchMock.mockResolvedValue(
            json(200, {
                accessToken: "a",
                refreshToken: "r",
                device_trust: "dt",
                support_pass: newPass,
            })
        );
        const tokens = await verifySupportCode(verifyRequest);
        expect(fetchMock.mock.calls[0]![0]).toBe(`${STEP}/verify`);
        expect(sentBody()).toEqual({
            challenge: "c",
            code: "12345678",
            reason: "Report shows a wrong total",
        });
        expect(tokens).toMatchObject({ accessToken: "a", refreshToken: "r" });
        expect(JSON.stringify(tokens)).not.toContain("pass-1");
        expect(getSupportRecord()).toEqual({ ...held, endsAt: NOW + 5 * HOUR });
        expect(getDeviceTrust()).toBeNull();
    });

    it("keeps the pass when the device limit holds the tokens back", async () => {
        fetchMock.mockResolvedValue(
            json(200, {
                session_limit_exceeded: true,
                active_sessions: [{ session_id: "s" }],
                support_pass: newPass,
            })
        );
        await expect(verifySupportCode(verifyRequest)).rejects.toMatchObject({
            kind: "SESSION_LIMIT",
            activeSessions: [{ session_id: "s" }],
        });
        expect(getSupportRecord()?.value).toBe("pass-1");
    });

    it("continues with the held pass in the body only, and updates the count", async () => {
        localStorage.setItem(KEY, JSON.stringify(held));
        fetchMock.mockResolvedValue(
            json(200, {
                accessToken: "a",
                refreshToken: "r",
                support_pass: { expires_in: 1800, accounts_left: 3, accounts: 5 },
            })
        );
        await continueWithSupportPass({ challenge: "c2", reason: "Same report" });
        const [url, init] = fetchMock.mock.calls[0]!;
        expect(url).toBe(`${STEP}/continue`);
        expect(JSON.stringify(init.headers)).not.toContain("pass-1");
        expect(sentBody()).toEqual({
            challenge: "c2",
            support_pass: "pass-1",
            reason: "Same report",
        });
        expect(getSupportRecord()).toEqual({
            ...held,
            endsAt: NOW + HOUR / 2,
            accountsLeft: 3,
        });
    });

    it("does not ask the server without a pass", async () => {
        await expect(
            continueWithSupportPass({ challenge: "c", reason: "Same report" })
        ).rejects.toMatchObject({ kind: "SUPPORT_PASS_ENDED" });
        expect(fetchMock).not.toHaveBeenCalled();
    });
});

describe("what the browser keeps", () => {
    it("drops the pass and keeps the e-mail, or forgets everything", () => {
        localStorage.setItem(KEY, JSON.stringify(held));
        clearSupportPass();
        expect(getSupportRecord()).toMatchObject({ email: "dev@example.com", value: null });
        expect(localStorage.getItem(KEY)).not.toContain("pass-1");
        forgetSupport();
        expect(localStorage.getItem(KEY)).toBeNull();
    });

    it("reads a damaged record as none", () => {
        localStorage.setItem(KEY, '{"email":1');
        expect(getSupportRecord()).toBeNull();
        localStorage.setItem(KEY, '{"email":"dev@example.com"}');
        expect(getSupportRecord()).toBeNull();
    });

    it("survives signing out", async () => {
        localStorage.setItem(KEY, JSON.stringify(held));
        localStorage.setItem("someone-elses-data", "x");
        await removeTokensAndLogout();
        expect(localStorage.getItem("someone-elses-data")).toBeNull();
        expect(getSupportRecord()).toEqual(held);
    });
});
