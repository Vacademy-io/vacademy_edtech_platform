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
    send: vi.fn(async (..._args: unknown[]) => {}),
    verify: vi.fn(async (..._args: unknown[]) => ({ accessToken: "a", refreshToken: "r" })),
  };
  const onSignedIn = vi.fn();

  const open = async () => {
    await act(async () =>
      root.render(
        <SecondStepForm
          challenge={challenge}
          api={api}
          onSignedIn={onSignedIn}
          onBack={() => {}}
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
  });

  afterEach(async () => {
    await act(async () => root.unmount());
    host.remove();
    vi.useRealTimers();
  });

  it("sends the code on the sixth digit with the remember choice", async () => {
    await open();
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

  it("counts down before a new code", async () => {
    await open();
    expect(button(host, SECOND_STEP_TEXT.resendIn(RESEND_WAIT_SECONDS))?.disabled).toBe(true);
    await act(async () => {
      vi.advanceTimersByTime(RESEND_WAIT_SECONDS * 1000);
    });
    const resend = button(host, SECOND_STEP_TEXT.resend)!;
    expect(resend.disabled).toBe(false);
    await act(async () => resend.click());
    expect(api.send).toHaveBeenCalledWith("ch", "EMAIL", undefined);
  });

  it("shows a wrong code", async () => {
    api.verify.mockRejectedValueOnce(new SignInStepError("WRONG_CODE", null, 4));
    await open();
    await act(async () => typeInto(input(), "000000"));
    expect(host.querySelector('[role="alert"]')?.textContent).toBe(
      "That code didn't work. 4 tries left.",
    );
    expect(onSignedIn).not.toHaveBeenCalled();
  });
});
