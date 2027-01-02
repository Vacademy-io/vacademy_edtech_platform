// @vitest-environment jsdom
import { act } from "react";
import { createRoot, type Root } from "react-dom/client";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

vi.mock("@/config/baseUrl", () => ({ BACKEND_BASE_URL: "https://api.test" }));

import { SignInStepError, type SecondStepChallenge } from "@/lib/auth/sign-in-step";
import { RESEND_WAIT_SECONDS, SecondStepForm, SECOND_STEP_TEXT } from "./SecondStepForm";

(globalThis as Record<string, unknown>).IS_REACT_ACT_ENVIRONMENT = true;

const challenge: SecondStepChallenge = {
  second_step_required: true,
  challenge: "ch",
  methods: ["EMAIL", "TOTP"],
  email_hint: "s•••@x.com",
  phone_hint: null,
  expires_in: 300,
};

const typeInto = (input: HTMLInputElement, value: string) => {
  const setter = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, "value")!.set!;
  setter.call(input, value);
  input.dispatchEvent(new Event("input", { bubbles: true }));
};

const button = (host: HTMLElement, text: string) =>
  Array.from(host.querySelectorAll("button")).find((b) => b.textContent === text) as
    | HTMLButtonElement
    | undefined;

describe("SecondStepForm (learner app)", () => {
  let host: HTMLDivElement;
  let root: Root;
  const api = {
    send: vi.fn(async (..._args: unknown[]) => ({
      channel: "EMAIL" as const,
      resendAfter: 30,
      emailHint: "s•••@x.com",
      phoneHint: null,
    })),
    verify: vi.fn(async (..._args: unknown[]) => ({ accessToken: "a", refreshToken: "r" })),
  };
  const onSignedIn = vi.fn();
  const onSessionLimit = vi.fn();

  const open = async (over: Partial<SecondStepChallenge> = {}) => {
    await act(async () =>
      root.render(
        <SecondStepForm
          challenge={{ ...challenge, ...over }}
          api={api}
          onSignedIn={onSignedIn}
          onBack={() => {}}
          onSessionLimit={onSessionLimit}
        />,
      ),
    );
  };
  const input = () => host.querySelector('input[name="second-step-code"]') as HTMLInputElement;

  beforeEach(() => {
    vi.useFakeTimers();
    host = document.body.appendChild(document.createElement("div"));
    root = createRoot(host);
    api.send.mockClear();
    api.verify.mockReset();
    api.verify.mockResolvedValue({ accessToken: "a", refreshToken: "r" });
    onSignedIn.mockClear();
    onSessionLimit.mockClear();
  });

  it("says when no code can reach the address", async () => {
    api.send.mockRejectedValueOnce(new SignInStepError("CANNOT_DELIVER"));
    await open({ methods: ["EMAIL"] });
    expect(host.querySelector('[role="alert"]')?.textContent).toBe(
      "We cannot send email to s•••@x.com. Please ask your institute's administrator to put a working email address on your account.",
    );
    expect(host.textContent).toContain(SECOND_STEP_TEXT.noCodeYet);
    expect(host.textContent).not.toContain("Sending a code");
  });

  it("lets a failed send be tried again", async () => {
    api.send.mockRejectedValueOnce(new SignInStepError("NOT_SENT"));
    await open();
    expect(host.querySelector('[role="alert"]')?.textContent).toBe(SECOND_STEP_TEXT.notSent);
    await act(async () => button(host, SECOND_STEP_TEXT.send)!.click());
    expect(host.querySelector('[role="alert"]')).toBeNull();
    expect(host.textContent).toContain("We sent a code to s•••@x.com");
  });

  afterEach(async () => {
    await act(async () => root.unmount());
    host.remove();
    vi.useRealTimers();
  });

  it("asks for the email code once, then takes it on the sixth digit with the remember choice", async () => {
    await open();
    expect(api.send).toHaveBeenCalledTimes(1);
    expect(api.send).toHaveBeenCalledWith("ch", "EMAIL", undefined);
    expect(host.textContent).toContain("We sent a code to s•••@x.com");
    const remember = host.querySelector('input[type="checkbox"]') as HTMLInputElement;
    await act(async () => remember.click());
    await act(async () => typeInto(input(), "12 34 56"));
    expect(api.verify).toHaveBeenCalledWith(
      { challenge: "ch", method: "EMAIL", code: "123456", rememberDevice: true },
      undefined,
    );
    expect(onSignedIn).toHaveBeenCalledWith({ accessToken: "a", refreshToken: "r" });
  });

  it("sends nothing when the authenticator app comes first", async () => {
    await open({ methods: ["TOTP", "EMAIL"] });
    expect(api.send).not.toHaveBeenCalled();
    expect(host.textContent).toContain(SECOND_STEP_TEXT.totp);
  });

  it("counts down before a new code", async () => {
    await open();
    expect(button(host, SECOND_STEP_TEXT.resendIn(RESEND_WAIT_SECONDS))?.disabled).toBe(true);
    await act(async () => {
      vi.advanceTimersByTime(RESEND_WAIT_SECONDS * 1000);
    });
    const resend = button(host, SECOND_STEP_TEXT.resend)!;
    expect(resend.disabled).toBe(false);
    await act(async () => resend.click());
    expect(api.send).toHaveBeenCalledTimes(2);
  });

  it("shows a wrong code", async () => {
    api.verify.mockRejectedValueOnce(new SignInStepError("WRONG_CODE"));
    await open();
    await act(async () => typeInto(input(), "000000"));
    expect(host.querySelector('[role="alert"]')?.textContent).toBe(SECOND_STEP_TEXT.wrongCode);
    expect(onSignedIn).not.toHaveBeenCalled();
  });

  it("hands a session limit to the page", async () => {
    api.verify.mockRejectedValueOnce(new SignInStepError("SESSION_LIMIT", null, [{ session_id: "s" }]));
    await open({ methods: ["TOTP"] });
    await act(async () => typeInto(input(), "000000"));
    expect(onSessionLimit).toHaveBeenCalledWith([{ session_id: "s" }]);
    expect(onSignedIn).not.toHaveBeenCalled();
  });
});
